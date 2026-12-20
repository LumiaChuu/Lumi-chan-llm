package dev.lumia.lumichan.avatar

import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Resource limits for importing an untrusted model archive.
 *
 * Limits are enforced while streaming; ZIP metadata is never trusted for sizes.
 */
data class LumiAvatarImportLimits(
    val maxEntries: Int = 2_048,
    val maxEntryBytes: Long = 128L * 1024L * 1024L,
    val maxTotalBytes: Long = 512L * 1024L * 1024L,
) {
    init {
        require(maxEntries > 0)
        require(maxEntryBytes > 0L)
        require(maxTotalBytes > 0L)
        require(maxEntryBytes <= maxTotalBytes)
    }
}

enum class LumiAvatarImportFailure {
    INVALID_PACKAGE_ID,
    DESTINATION_EXISTS,
    INVALID_ARCHIVE_PATH,
    TOO_MANY_ENTRIES,
    ENTRY_TOO_LARGE,
    PACKAGE_TOO_LARGE,
    EMPTY_ARCHIVE,
    INVALID_MANIFEST_COUNT,
    IO_FAILURE,
}

sealed interface LumiAvatarImportResult {
    data class Success(
        val packageId: String,
        val packageDirectory: File,
        val modelManifestPath: String,
        val extractedEntries: Int,
        val totalBytes: Long,
    ) : LumiAvatarImportResult

    data class Failure(val reason: LumiAvatarImportFailure) : LumiAvatarImportResult
}

/**
 * Safely extracts a user-selected ZIP into an app-private package directory.
 *
 * The caller must pass an app-private destination, not a shared-storage path.
 * This importer owns and closes [archive]. It does not parse Cubism JSON or
 * claim that extracted assets form a valid/renderable model.
 */
object LumiAvatarPackageImporter {
    private const val BUFFER_SIZE = 16 * 1024
    private val packageIdPattern = Regex("^[A-Za-z0-9_-]{1,64}$")

    fun importZip(
        archive: InputStream,
        packagesDirectory: File,
        packageId: String = UUID.randomUUID().toString(),
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult {
        if (!packageIdPattern.matches(packageId)) {
            archive.close()
            return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.INVALID_PACKAGE_ID)
        }

        return try {
            packagesDirectory.mkdirs()
            val packagesRoot = packagesDirectory.canonicalFile
            if (!packagesRoot.isDirectory) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
            }

            val destination = File(packagesRoot, packageId)
            val staging = File(packagesRoot, ".$packageId.importing")
            if (destination.exists() || staging.exists()) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.DESTINATION_EXISTS)
            }
            if (!staging.mkdir()) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
            }

            try {
                val extracted = extract(archive, staging, limits)
                if (extracted.failure != null) {
                    deleteRecursively(staging)
                    return LumiAvatarImportResult.Failure(extracted.failure)
                }

                val manifestPaths = extracted.manifests
                if (manifestPaths.size != 1) {
                    deleteRecursively(staging)
                    return LumiAvatarImportResult.Failure(
                        LumiAvatarImportFailure.INVALID_MANIFEST_COUNT,
                    )
                }

                if (!staging.renameTo(destination)) {
                    deleteRecursively(staging)
                    return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
                }

                LumiAvatarImportResult.Success(
                    packageId = packageId,
                    packageDirectory = destination,
                    modelManifestPath = manifestPaths.single(),
                    extractedEntries = extracted.entries,
                    totalBytes = extracted.bytes,
                )
            } catch (_: Exception) {
                deleteRecursively(staging)
                LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
            }
        } catch (_: Exception) {
            LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
        } finally {
            runCatching { archive.close() }
        }
    }

    private data class ExtractionResult(
        val failure: LumiAvatarImportFailure?,
        val entries: Int,
        val manifests: List<String>,
        val bytes: Long,
    )

    private fun extract(
        archive: InputStream,
        staging: File,
        limits: LumiAvatarImportLimits,
    ): ExtractionResult {
        var entryCount = 0
        var totalBytes = 0L
        val manifests = mutableListOf<String>()
        val rootPath = staging.canonicalPath + File.separator
        val buffer = ByteArray(BUFFER_SIZE)

        ZipInputStream(archive).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > limits.maxEntries) {
                    return ExtractionResult(
                        LumiAvatarImportFailure.TOO_MANY_ENTRIES,
                        entryCount,
                        manifests,
                        totalBytes,
                    )
                }

                val relativePath = safeEntryPath(entry.name, entry.isDirectory)
                    ?: return ExtractionResult(
                        LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
                        entryCount,
                        manifests,
                        totalBytes,
                    )

                val target = File(staging, relativePath)
                val canonicalTarget = target.canonicalFile
                if (!canonicalTarget.path.startsWith(rootPath)) {
                    return ExtractionResult(
                        LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
                        entryCount,
                        manifests,
                        totalBytes,
                    )
                }

                if (entry.isDirectory) {
                    if (!canonicalTarget.exists() && !canonicalTarget.mkdirs()) {
                        return ExtractionResult(
                            LumiAvatarImportFailure.IO_FAILURE,
                            entryCount,
                            manifests,
                            totalBytes,
                        )
                    }
                    if (!canonicalTarget.isDirectory) {
                        return ExtractionResult(
                            LumiAvatarImportFailure.IO_FAILURE,
                            entryCount,
                            manifests,
                            totalBytes,
                        )
                    }
                } else {
                    val parent = canonicalTarget.parentFile
                        ?: return ExtractionResult(
                            LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
                            entryCount,
                            manifests,
                            totalBytes,
                        )
                    if (!parent.exists() && !parent.mkdirs()) {
                        return ExtractionResult(
                            LumiAvatarImportFailure.IO_FAILURE,
                            entryCount,
                            manifests,
                            totalBytes,
                        )
                    }
                    if (!parent.canonicalPath.startsWith(rootPath) ||
                        !canonicalTarget.path.startsWith(rootPath) ||
                        canonicalTarget.exists()
                    ) {
                        return ExtractionResult(
                            LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
                            entryCount,
                            manifests,
                            totalBytes,
                        )
                    }

                    var entryBytes = 0L
                    canonicalTarget.outputStream().use { output ->
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            val chunk = read.toLong()
                            if (entryBytes > limits.maxEntryBytes - chunk) {
                                return ExtractionResult(
                                    LumiAvatarImportFailure.ENTRY_TOO_LARGE,
                                    entryCount,
                                    manifests,
                                    totalBytes,
                                )
                            }
                            if (totalBytes > limits.maxTotalBytes - chunk) {
                                return ExtractionResult(
                                    LumiAvatarImportFailure.PACKAGE_TOO_LARGE,
                                    entryCount,
                                    manifests,
                                    totalBytes,
                                )
                            }
                            output.write(buffer, 0, read)
                            entryBytes += chunk
                            totalBytes += chunk
                        }
                    }

                    if (relativePath.endsWith(".model3.json", ignoreCase = true)) {
                        manifests += relativePath
                    }
                }
                zip.closeEntry()
            }
        }

        if (entryCount == 0) {
            return ExtractionResult(
                LumiAvatarImportFailure.EMPTY_ARCHIVE,
                0,
                manifests,
                totalBytes,
            )
        }
        return ExtractionResult(null, entryCount, manifests, totalBytes)
    }

    private fun safeEntryPath(name: String, isDirectory: Boolean): String? {
        if (name.isBlank() || name.startsWith('/') || '\\' in name || '\u0000' in name) {
            return null
        }
        if (Regex("^[A-Za-z]:").containsMatchIn(name)) return null

        val normalized = if (isDirectory) name.removeSuffix("/") else name
        if (normalized.isBlank()) return null
        val segments = normalized.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
        return normalized
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }
}
