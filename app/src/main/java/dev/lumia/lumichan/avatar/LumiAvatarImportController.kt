package dev.lumia.lumichan.avatar

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Supplies the user-selected archive. Implemented over `ContentResolver.openInputStream`. */
fun interface LumiAvatarArchiveOpener {
    /** Returns the stream, or null when the provider cannot open it. May throw. */
    @Throws(IOException::class)
    fun open(): InputStream?
}

enum class LumiAvatarImportPhase { IDLE, PICKING, IMPORTING, VALIDATING, SUCCESS, ERROR }

/**
 * Coarse, user-presentable failure categories. Messages never contain URIs, file names,
 * paths, or exception text.
 */
enum class LumiAvatarImportError(val userMessage: String) {
    UNREADABLE_SOURCE("Berkas tidak bisa dibuka. Pilih ulang berkas ZIP, atau coba dari lokasi lain."),
    ARCHIVE_CORRUPT("Berkas ini bukan arsip ZIP yang utuh. Coba unduh atau ekspor ulang."),
    ARCHIVE_EMPTY("Arsip ZIP ini kosong."),
    ARCHIVE_UNSAFE("Arsip ditolak karena berisi jalur berkas yang tidak aman atau ganda."),
    ARCHIVE_TOO_LARGE("Arsip terlalu besar atau memuat terlalu banyak berkas."),
    MANIFEST_COUNT("Arsip harus berisi tepat satu berkas .model3.json."),
    STORAGE_FAILURE("Penyimpanan aplikasi bermasalah. Pastikan ruang kosong cukup, lalu coba lagi."),
    PACKAGE_INVALID("Arsip berhasil dibuka, tetapi isinya bukan paket model yang lengkap."),
    UNEXPECTED("Terjadi kesalahan tak terduga saat mengimpor."),
}

/**
 * A package that was extracted and passed the structural checks.
 *
 * This is **not** a loaded or renderable model: the Cubism SDK has not seen it.
 */
data class LumiAvatarValidatedPackage(
    val packageId: String,
    val descriptor: LumiAvatarModelPackageDescriptor,
)

data class LumiAvatarImportUiState(
    val phase: LumiAvatarImportPhase = LumiAvatarImportPhase.IDLE,
    val error: LumiAvatarImportError? = null,
    /** Present only in SUCCESS. */
    val validatedPackage: LumiAvatarValidatedPackage? = null,
    /** Validator issue codes when [error] is PACKAGE_INVALID; never paths. */
    val issueCodes: List<LumiAvatarModelPackageIssueCode> = emptyList(),
    val manifestFailure: LumiAvatarManifestFailure? = null,
) {
    val isBusy: Boolean
        get() = phase == LumiAvatarImportPhase.PICKING ||
            phase == LumiAvatarImportPhase.IMPORTING ||
            phase == LumiAvatarImportPhase.VALIDATING
}

/**
 * Drives one avatar package import at a time through
 * IDLE → PICKING → IMPORTING → VALIDATING → SUCCESS | ERROR.
 *
 * - Pure JVM: no Android types. The Android layer supplies the archive as an
 *   [LumiAvatarArchiveOpener] and owns the picker UI.
 * - All file-system work runs on [ioDispatcher]; state is published through [state].
 * - Single-flight: while busy, picks and results are ignored, so no accidental
 *   double import. A stale or duplicate picker callback is dropped.
 * - Cancellation (explicit, or [scope] ending) stops reading the archive; the importer
 *   then removes its staging area, and a package that was already committed is deleted.
 * - It never touches the avatar runtime state. A SUCCESS means "structurally valid",
 *   never "loaded".
 *
 * [awaitRecovery] is awaited before any import starts, so startup cleanup of interrupted
 * imports can never race a live one.
 */
class LumiAvatarImportController(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val packagesDirectory: File,
    private val awaitRecovery: suspend () -> Unit = {},
    private val limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    private val newPackageId: () -> String = { UUID.randomUUID().toString() },
    private val importer: (InputStream, File, String, LumiAvatarImportLimits) -> LumiAvatarImportResult =
        { stream, directory, id, importLimits ->
            LumiAvatarPackageImporter.importZip(stream, directory, id, importLimits)
        },
    private val verifier: (File, String, String) -> LumiAvatarPackageVerification =
        { directory, id, manifest -> LumiAvatarPackageVerifier.verify(directory, id, manifest) },
    private val deletePackage: (File, String) -> Boolean =
        { directory, id -> LumiAvatarPackageImporter.deletePackage(directory, id) },
    private val onDiagnostic: (String) -> Unit = {},
) {
    private val lock = Any()
    private val mutableState = MutableStateFlow(LumiAvatarImportUiState())
    val state: StateFlow<LumiAvatarImportUiState> = mutableState.asStateFlow()

    private var generation = 0L
    private var activeJob: Job? = null

    /**
     * Moves to PICKING. Returns false (and changes nothing) while an import is busy, so the
     * UI must not launch the picker in that case.
     */
    fun requestPick(): Boolean = synchronized(lock) {
        if (mutableState.value.isBusy) return false
        mutableState.value = LumiAvatarImportUiState(phase = LumiAvatarImportPhase.PICKING)
        true
    }

    /**
     * Delivers the picker result. `null` means the user backed out; that is not an error.
     * Ignored unless the controller is waiting in PICKING.
     */
    fun onPicked(opener: LumiAvatarArchiveOpener?) {
        synchronized(lock) {
            if (mutableState.value.phase != LumiAvatarImportPhase.PICKING) return
            if (opener == null) {
                mutableState.value = LumiAvatarImportUiState()
                return
            }
            val myGeneration = ++generation
            mutableState.value = LumiAvatarImportUiState(phase = LumiAvatarImportPhase.IMPORTING)
            activeJob = scope.launch(ioDispatcher) { runImport(myGeneration, opener) }
        }
    }

    /** Cancels a pending pick or a running import and returns to IDLE. */
    fun cancel() {
        val job = synchronized(lock) {
            if (!mutableState.value.isBusy) return
            generation++ // orphan the running job: it may no longer publish state
            mutableState.value = LumiAvatarImportUiState()
            activeJob.also { activeJob = null }
        }
        job?.cancel()
    }

    /** Dismisses a SUCCESS or ERROR result. */
    fun acknowledgeResult() {
        synchronized(lock) {
            val phase = mutableState.value.phase
            if (phase == LumiAvatarImportPhase.SUCCESS || phase == LumiAvatarImportPhase.ERROR) {
                mutableState.value = LumiAvatarImportUiState()
            }
        }
    }

    private suspend fun runImport(myGeneration: Long, opener: LumiAvatarArchiveOpener) {
        var committedId: String? = null
        try {
            awaitRecovery()
            currentCoroutineContext().ensureActiveOrThrow()

            val packageId = newPackageId()
            val stream = try {
                opener.open()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (stream == null) {
                fail(myGeneration, LumiAvatarImportError.UNREADABLE_SOURCE)
                return
            }

            val job = currentCoroutineContext()[Job]
            val guarded = CancellationAwareInputStream(stream) { job?.isActive != false }
            val result = try {
                importer(guarded, packagesDirectory, packageId, limits)
            } finally {
                runCatching { guarded.close() } // the importer closes it too; this covers custom importers
            }
            // The importer may have committed a package before returning. Record it before any
            // cancellation check so a cancel() racing this boundary still deletes the package.
            if (result is LumiAvatarImportResult.Success) {
                committedId = result.packageId
            }
            currentCoroutineContext().ensureActiveOrThrow()

            when (result) {
                is LumiAvatarImportResult.Failure -> {
                    // The importer reports every I/O problem as IO_FAILURE. If the failure came from
                    // reading the user's file (revoked grant, provider died), say so: it is not a
                    // problem with Lumi's own storage.
                    val error = if (result.reason == LumiAvatarImportFailure.IO_FAILURE && guarded.sourceFailed) {
                        LumiAvatarImportError.UNREADABLE_SOURCE
                    } else {
                        mapFailure(result.reason)
                    }
                    fail(myGeneration, error)
                }
                is LumiAvatarImportResult.Success -> {
                    publish(myGeneration, LumiAvatarImportUiState(phase = LumiAvatarImportPhase.VALIDATING))
                    val verification = verifier(packagesDirectory, result.packageId, result.modelManifestPath)
                    currentCoroutineContext().ensureActiveOrThrow()
                    when (verification) {
                        is LumiAvatarPackageVerification.Valid -> {
                            val published = publish(
                                myGeneration,
                                LumiAvatarImportUiState(
                                    phase = LumiAvatarImportPhase.SUCCESS,
                                    validatedPackage = LumiAvatarValidatedPackage(
                                        packageId = result.packageId,
                                        descriptor = verification.descriptor,
                                    ),
                                ),
                            )
                            // cancel() may land between the activity check above and this publish. The
                            // user already sees IDLE, so nobody will ever reference this package:
                            // discard it instead of leaving an orphan on disk.
                            if (!published) discard(result.packageId)
                            committedId = null
                        }

                        is LumiAvatarPackageVerification.Invalid -> {
                            discard(result.packageId)
                            committedId = null
                            fail(
                                myGeneration,
                                LumiAvatarImportError.PACKAGE_INVALID,
                                issueCodes = verification.issues.map { it.code }.distinct(),
                                manifestFailure = verification.manifestFailure,
                            )
                        }

                        LumiAvatarPackageVerification.Unreadable -> {
                            discard(result.packageId)
                            committedId = null
                            fail(myGeneration, LumiAvatarImportError.STORAGE_FAILURE)
                        }
                    }
                }
            }
        } catch (cancel: CancellationException) {
            // Cancellation after the commit must not leave an orphaned package behind.
            committedId?.let { id -> withContext(NonCancellable) { discard(id) } }
            throw cancel
        } catch (_: Throwable) {
            committedId?.let { id -> discard(id) }
            fail(myGeneration, LumiAvatarImportError.UNEXPECTED)
        } finally {
            synchronized(lock) {
                if (generation == myGeneration) activeJob = null
            }
        }
    }

    private fun discard(packageId: String) {
        val removed = runCatching { deletePackage(packagesDirectory, packageId) }.getOrDefault(false)
        if (!removed) onDiagnostic("avatar_import_discard_failed")
    }

    private fun fail(
        myGeneration: Long,
        error: LumiAvatarImportError,
        issueCodes: List<LumiAvatarModelPackageIssueCode> = emptyList(),
        manifestFailure: LumiAvatarManifestFailure? = null,
    ) {
        val published = publish(
            myGeneration,
            LumiAvatarImportUiState(
                phase = LumiAvatarImportPhase.ERROR,
                error = error,
                issueCodes = issueCodes,
                manifestFailure = manifestFailure,
            ),
        )
        // Only the enum name is logged: no URI, name, path, or exception text.
        if (published) onDiagnostic("avatar_import_failed:${error.name}")
    }

    /** Publishes only if this job still owns the controller (not cancelled or superseded). */
    private fun publish(myGeneration: Long, next: LumiAvatarImportUiState): Boolean =
        synchronized(lock) {
            if (generation != myGeneration) return false
            mutableState.value = next
            true
        }

    private fun mapFailure(reason: LumiAvatarImportFailure): LumiAvatarImportError = when (reason) {
        LumiAvatarImportFailure.CORRUPT_ARCHIVE -> LumiAvatarImportError.ARCHIVE_CORRUPT
        LumiAvatarImportFailure.EMPTY_ARCHIVE -> LumiAvatarImportError.ARCHIVE_EMPTY
        LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
        LumiAvatarImportFailure.DUPLICATE_ENTRY,
        -> LumiAvatarImportError.ARCHIVE_UNSAFE

        LumiAvatarImportFailure.TOO_MANY_ENTRIES,
        LumiAvatarImportFailure.ENTRY_TOO_LARGE,
        LumiAvatarImportFailure.PACKAGE_TOO_LARGE,
        -> LumiAvatarImportError.ARCHIVE_TOO_LARGE

        LumiAvatarImportFailure.INVALID_MANIFEST_COUNT -> LumiAvatarImportError.MANIFEST_COUNT
        LumiAvatarImportFailure.IO_FAILURE,
        LumiAvatarImportFailure.DESTINATION_EXISTS,
        LumiAvatarImportFailure.INVALID_PACKAGE_ID,
        -> LumiAvatarImportError.STORAGE_FAILURE
    }

    private fun kotlin.coroutines.CoroutineContext.ensureActiveOrThrow() {
        if (!isActive) throw CancellationException("avatar import cancelled")
    }

    /**
     * Makes a blocking archive read stop soon after cancellation: the importer is plain
     * blocking code, so this is the only place where cancellation can interrupt it.
     */
    private class CancellationAwareInputStream(
        input: InputStream,
        private val isActive: () -> Boolean,
    ) : FilterInputStream(input) {
        /** True once the underlying stream itself threw (not when cancellation stopped the read). */
        @Volatile
        var sourceFailed = false
            private set

        override fun read(): Int {
            checkActive()
            return try {
                super.read()
            } catch (error: IOException) {
                sourceFailed = true
                throw error
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            checkActive()
            return try {
                super.read(buffer, offset, length)
            } catch (error: IOException) {
                sourceFailed = true
                throw error
            }
        }

        private fun checkActive() {
            if (!isActive()) throw InterruptedIOException("cancelled")
        }
    }
}
