package dev.lumia.lumichan.avatar

import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipException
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
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive" }
        require(maxTotalBytes > 0L) { "maxTotalBytes must be positive" }
        require(maxEntryBytes <= maxTotalBytes) { "maxEntryBytes must not exceed maxTotalBytes" }
    }
}

/**
 * Why an import was refused. Reasons are deliberately coarse: they never carry
 * file-system paths, entry names, or exception messages.
 */
enum class LumiAvatarImportFailure {
    INVALID_PACKAGE_ID,
    DESTINATION_EXISTS,
    INVALID_ARCHIVE_PATH,
    TOO_MANY_ENTRIES,
    ENTRY_TOO_LARGE,
    PACKAGE_TOO_LARGE,
    EMPTY_ARCHIVE,
    INVALID_MANIFEST_COUNT,

    /** The package directory, staging area, or the archive stream failed at the I/O level. */
    IO_FAILURE,

    /** Two entries resolve to the same path (exactly, or after case/Unicode folding). */
    DUPLICATE_ENTRY,

    /** The bytes are not a readable ZIP (garbage, truncated, bad CRC, malformed entry header). */
    CORRUPT_ARCHIVE,
}

sealed interface LumiAvatarImportResult {
    /**
     * The archive was fully extracted, passed the structural checks below, and was
     * committed atomically. This does **not** mean the package is a valid or
     * renderable Cubism model; manifest parsing, reference validation, and SDK
     * loading are separate stages.
     */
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
 * Contract:
 * - The caller must pass an app-private destination, never shared storage.
 * - This importer owns and closes [archive] on every outcome.
 * - It does not parse Cubism JSON or claim the extracted assets are a valid model.
 * - A package directory becomes visible only after full extraction and verification,
 *   via a single atomic rename from a private staging directory. On any failure the
 *   staging directory is removed and no package directory exists.
 *
 * Hardening (see docs/avatar/PHASE4E_SAFE_PACKAGE_IMPORT.md for the full model):
 * - Entry names are validated lexically (no absolute, drive, backslash, control
 *   characters, `.`/`..`/empty segments, bounded depth and length), then every
 *   directory is created one segment at a time and checked with
 *   [LinkOption.NOFOLLOW_LINKS]; files are opened with `CREATE_NEW` +
 *   `NOFOLLOW_LINKS`. Confinement is never decided by string-prefix or canonical
 *   path comparison alone.
 * - Only regular files and directories are ever created. ZIP symlink entries are
 *   written as plain files; they can never become links.
 * - Entry count, per-entry bytes, and total bytes are enforced while streaming.
 * - Duplicate entries, file/directory conflicts, and names that collide after
 *   case or Unicode folding are rejected rather than overwritten.
 *
 * Residual risk: staging lives inside [packagesDirectory]. An attacker who can
 * write into that directory concurrently (same UID or a shared directory) is outside
 * the threat model; the post-extraction tree verification is defense in depth, not a
 * substitute for an app-private directory.
 */
object LumiAvatarPackageImporter {
    private const val BUFFER_SIZE = 16 * 1024
    private const val MAX_PATH_CHARS = 512
    private const val MAX_SEGMENT_BYTES = 255
    private const val MAX_DEPTH = 16
    private const val STAGING_PREFIX = "."
    private const val STAGING_SUFFIX = ".importing"

    private val packageIdPattern = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val stagingNamePattern = Regex("^\\.[A-Za-z0-9_-]{1,64}\\.importing$")

    /** Package IDs are caller-supplied identifiers, never paths. */
    internal fun isValidPackageId(packageId: String): Boolean = packageIdPattern.matches(packageId)

    fun importZip(
        archive: InputStream,
        packagesDirectory: File,
        packageId: String = UUID.randomUUID().toString(),
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult {
        try {
            return importOwned(archive, packagesDirectory, packageId, limits)
        } finally {
            closeQuietly(archive)
        }
    }

    /**
     * Removes staging directories left behind by an import that was killed mid-flight
     * (process death cannot run cleanup). Call once at startup, before any import is
     * started; it must not race a live import. Never follows symbolic links and only
     * touches entries whose names match the importer's own staging pattern.
     *
     * @return the number of staging directories removed.
     */
    fun purgeInterruptedImports(packagesDirectory: File): Int {
        return try {
            val root = packagesDirectory.toPath().toRealPath()
            if (!Files.isDirectory(root)) return 0
            var removed = 0
            Files.newDirectoryStream(root).use { children ->
                for (child in children) {
                    val name = child.fileName.toString()
                    if (!stagingNamePattern.matches(name)) continue
                    val attrs = readAttributesNoFollow(child) ?: continue
                    if (!attrs.isDirectory) continue
                    deleteTreeQuietly(child)
                    if (!Files.exists(child, LinkOption.NOFOLLOW_LINKS)) removed++
                }
            }
            removed
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Deletes one committed package by ID. Used to discard a package that was extracted
     * successfully but then failed validation (or whose import was cancelled after the
     * commit). Never follows symbolic links, never accepts a path (only an ID matching
     * the importer's own pattern), and never touches staging directories.
     *
     * @return true when the package no longer exists afterwards.
     */
    fun deletePackage(packagesDirectory: File, packageId: String): Boolean {
        if (!isValidPackageId(packageId)) return false
        return try {
            val root = packagesDirectory.toPath().toRealPath()
            val target = root.resolve(packageId)
            val attrs = readAttributesNoFollow(target) ?: return true // already gone
            if (!attrs.isDirectory) return false // a symlink or file: refuse to touch it
            deleteTreeQuietly(target)
            !exists(target)
        } catch (_: Exception) {
            false
        }
    }

    private fun importOwned(
        archive: InputStream,
        packagesDirectory: File,
        packageId: String,
        limits: LumiAvatarImportLimits,
    ): LumiAvatarImportResult {
        if (!isValidPackageId(packageId)) {
            return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.INVALID_PACKAGE_ID)
        }

        val packagesRoot: Path
        try {
            packagesDirectory.mkdirs()
            // The caller-provided root is trusted (app-private) and may itself be a
            // link on Android (e.g. /data/user/0 -> /data/data); resolve it once.
            packagesRoot = packagesDirectory.toPath().toRealPath()
            if (!Files.isDirectory(packagesRoot)) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
            }
        } catch (_: Exception) {
            return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
        }

        val destination = packagesRoot.resolve(packageId)
        val staging = packagesRoot.resolve("$STAGING_PREFIX$packageId$STAGING_SUFFIX")

        try {
            if (exists(destination) || exists(staging)) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.DESTINATION_EXISTS)
            }
            // createDirectory is atomic: it doubles as the lock that keeps two
            // concurrent imports of the same ID from sharing a staging area.
            try {
                Files.createDirectory(staging)
            } catch (_: FileAlreadyExistsException) {
                return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.DESTINATION_EXISTS)
            }
        } catch (_: Exception) {
            return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
        }

        // From here on we own `staging` and must remove it unless it was committed.
        var committed = false
        try {
            val extraction = extract(archive, staging, limits)
            verifyStagedTree(staging, extraction)

            if (exists(destination)) {
                throw ImportAbort(LumiAvatarImportFailure.DESTINATION_EXISTS)
            }
            commit(staging, destination)
            committed = true

            return LumiAvatarImportResult.Success(
                packageId = packageId,
                packageDirectory = destination.toFile(),
                modelManifestPath = extraction.manifests.single(),
                extractedEntries = extraction.entries,
                totalBytes = extraction.bytes,
            )
        } catch (abort: ImportAbort) {
            return LumiAvatarImportResult.Failure(abort.reason)
        } catch (_: Exception) {
            return LumiAvatarImportResult.Failure(LumiAvatarImportFailure.IO_FAILURE)
        } finally {
            if (!committed) deleteTreeQuietly(staging)
        }
    }

    private class Extraction(
        val entries: Int,
        val files: Int,
        val manifests: List<String>,
        val bytes: Long,
    )

    private fun extract(
        archive: InputStream,
        staging: Path,
        limits: LumiAvatarImportLimits,
    ): Extraction {
        val source = ArchiveSource(archive)
        val zip = ZipInputStream(source)
        try {
            val registry = EntryRegistry()
            val manifests = mutableListOf<String>()
            val buffer = ByteArray(BUFFER_SIZE)
            var entryCount = 0
            var totalFileBytes = 0L
            var totalStreamBytes = 0L

            while (true) {
                val entry = readingArchive(source) { zip.nextEntry } ?: break
                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw ImportAbort(LumiAvatarImportFailure.TOO_MANY_ENTRIES)
                }

                val isDirectory = entry.isDirectory
                val relativePath = validatedRelativePath(entry.name, isDirectory)
                    ?: throw ImportAbort(LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
                registry.register(relativePath, isDirectory)

                val segments = relativePath.split('/')
                if (isDirectory) {
                    createDirectoriesNoFollow(staging, segments)
                    // Directory entries carry no files, but a crafted ZIP can still put
                    // bytes in them. Drain under the same streaming limits so closeEntry()
                    // cannot inflate unbounded data unnoticed.
                    totalStreamBytes += drainEntry(
                        zip = zip,
                        source = source,
                        limits = limits,
                        totalBytesSoFar = totalStreamBytes,
                        buffer = buffer,
                    )
                } else {
                    val parent = createDirectoriesNoFollow(staging, segments.dropLast(1))
                    val written = writeEntry(
                        zip = zip,
                        source = source,
                        target = parent.resolve(segments.last()),
                        limits = limits,
                        totalBytesSoFar = totalStreamBytes,
                        buffer = buffer,
                    )
                    totalFileBytes += written
                    totalStreamBytes += written
                    if (relativePath.endsWith(".model3.json", ignoreCase = true)) {
                        manifests += relativePath
                    }
                }
                readingArchive(source) { zip.closeEntry() }
            }

            if (entryCount == 0) {
                // ZipInputStream reports "no entries" both for a genuine empty archive
                // and for bytes that are not a ZIP at all. Only the former starts with
                // the end-of-central-directory signature.
                throw ImportAbort(
                    if (source.startsWithEmptyArchiveMarker()) {
                        LumiAvatarImportFailure.EMPTY_ARCHIVE
                    } else {
                        LumiAvatarImportFailure.CORRUPT_ARCHIVE
                    },
                )
            }
            if (manifests.size != 1) {
                throw ImportAbort(LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)
            }
            return Extraction(entryCount, registry.fileCount, manifests.toList(), totalFileBytes)
        } finally {
            closeQuietly(zip)
        }
    }

    /** Streams one entry to [target]; returns the number of bytes written. */
    private fun writeEntry(
        zip: ZipInputStream,
        source: ArchiveSource,
        target: Path,
        limits: LumiAvatarImportLimits,
        totalBytesSoFar: Long,
        buffer: ByteArray,
    ): Long {
        val output = try {
            Files.newOutputStream(
                target,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS,
            )
        } catch (_: FileAlreadyExistsException) {
            // The registry already rejects duplicates; reaching this means the file
            // appeared behind our back.
            throw ImportAbort(LumiAvatarImportFailure.DUPLICATE_ENTRY)
        }

        var entryBytes = 0L
        output.use { out ->
            while (true) {
                val read = readingArchive(source) { zip.read(buffer) }
                if (read < 0) break
                if (read == 0) continue
                val chunk = read.toLong()
                // Compare via subtraction so the check itself can never overflow.
                if (entryBytes > limits.maxEntryBytes - chunk) {
                    throw ImportAbort(LumiAvatarImportFailure.ENTRY_TOO_LARGE)
                }
                if (totalBytesSoFar + entryBytes > limits.maxTotalBytes - chunk) {
                    throw ImportAbort(LumiAvatarImportFailure.PACKAGE_TOO_LARGE)
                }
                out.write(buffer, 0, read)
                entryBytes += chunk
            }
        }
        return entryBytes
    }

    /** Drains an entry that is not written to disk (currently directory entries) under the byte limits. */
    private fun drainEntry(
        zip: ZipInputStream,
        source: ArchiveSource,
        limits: LumiAvatarImportLimits,
        totalBytesSoFar: Long,
        buffer: ByteArray,
    ): Long {
        var entryBytes = 0L
        while (true) {
            val read = readingArchive(source) { zip.read(buffer) }
            if (read < 0) break
            if (read == 0) continue
            val chunk = read.toLong()
            if (entryBytes > limits.maxEntryBytes - chunk) {
                throw ImportAbort(LumiAvatarImportFailure.ENTRY_TOO_LARGE)
            }
            if (totalBytesSoFar + entryBytes > limits.maxTotalBytes - chunk) {
                throw ImportAbort(LumiAvatarImportFailure.PACKAGE_TOO_LARGE)
            }
            entryBytes += chunk
        }
        return entryBytes
    }

    /**
     * Creates `staging/seg0/seg1/...` one segment at a time and proves each level is a
     * real directory (not a symlink, not a file) without following links.
     */
    private fun createDirectoriesNoFollow(staging: Path, segments: List<String>): Path {
        var current = staging
        for (segment in segments) {
            val next = current.resolve(segment)
            if (next.parent != current || !next.startsWith(staging)) {
                throw ImportAbort(LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
            }
            try {
                Files.createDirectory(next)
            } catch (_: FileAlreadyExistsException) {
                // Fine only if it is already a real directory; verified below.
            }
            val attrs = readAttributesNoFollow(next)
            if (attrs == null || !attrs.isDirectory) {
                // Symlink, regular file, or vanished: the staging area was tampered with.
                throw ImportAbort(LumiAvatarImportFailure.IO_FAILURE)
            }
            current = next
        }
        return current
    }

    /**
     * Cross-checks what is actually on disk against what extraction reported, and
     * rejects anything that is not a plain file or directory.
     */
    private fun verifyStagedTree(staging: Path, extraction: Extraction) {
        var files = 0
        var bytes = 0L
        Files.walkFileTree(
            staging,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || !attrs.isDirectory) {
                        throw ImportAbort(LumiAvatarImportFailure.IO_FAILURE)
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!attrs.isRegularFile) throw ImportAbort(LumiAvatarImportFailure.IO_FAILURE)
                    files++
                    bytes += attrs.size()
                    return FileVisitResult.CONTINUE
                }
            },
        )
        if (files != extraction.files || bytes != extraction.bytes) {
            throw ImportAbort(LumiAvatarImportFailure.IO_FAILURE)
        }
        val manifest = staging.resolve(extraction.manifests.single())
        val manifestAttrs = readAttributesNoFollow(manifest)
        if (manifestAttrs == null || !manifestAttrs.isRegularFile) {
            throw ImportAbort(LumiAvatarImportFailure.IO_FAILURE)
        }
    }

    /**
     * Publishes the package with one atomic rename. REPLACE_EXISTING is never used, so
     * an existing non-empty package can never be overwritten.
     */
    private fun commit(staging: Path, destination: Path) {
        try {
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: FileAlreadyExistsException) {
            throw ImportAbort(LumiAvatarImportFailure.DESTINATION_EXISTS)
        } catch (_: DirectoryNotEmptyException) {
            throw ImportAbort(LumiAvatarImportFailure.DESTINATION_EXISTS)
        }
    }

    /**
     * Maps failures raised while *reading the archive* to a reason. Failures of the
     * underlying stream (e.g. a revoked SAF grant) are I/O errors; everything the ZIP
     * decoder itself rejects is a corrupt archive.
     */
    private inline fun <T> readingArchive(source: ArchiveSource, block: () -> T): T {
        try {
            return block()
        } catch (_: ZipException) {
            throw ImportAbort(LumiAvatarImportFailure.CORRUPT_ARCHIVE)
        } catch (_: EOFException) {
            throw ImportAbort(LumiAvatarImportFailure.CORRUPT_ARCHIVE)
        } catch (_: IllegalArgumentException) {
            // ZipInputStream surfaces malformed entry-name encodings this way.
            throw ImportAbort(LumiAvatarImportFailure.CORRUPT_ARCHIVE)
        } catch (_: IOException) {
            throw ImportAbort(
                if (source.sourceFailed) {
                    LumiAvatarImportFailure.IO_FAILURE
                } else {
                    LumiAvatarImportFailure.CORRUPT_ARCHIVE
                },
            )
        }
    }

    /**
     * Returns a normalized package-relative path (no trailing slash), or null when the
     * entry name is not acceptable.
     */
    private fun validatedRelativePath(name: String, isDirectory: Boolean): String? {
        if (name.isBlank() || name.length > MAX_PATH_CHARS) return null
        if (name.startsWith('/') || '\\' in name) return null
        if (name.any { it.isISOControl() }) return null // includes NUL
        if (name.length >= 2 && name[1] == ':' && (name[0] in 'A'..'Z' || name[0] in 'a'..'z')) {
            return null // Windows drive path such as "C:/x" or "c:x"
        }

        val normalized = if (isDirectory) name.removeSuffix("/") else name
        if (normalized.isEmpty()) return null

        val segments = normalized.split('/')
        if (segments.size > MAX_DEPTH) return null
        for (segment in segments) {
            if (segment.isBlank() || segment == "." || segment == "..") return null
            if (segment.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES) return null
        }
        return normalized
    }

    /**
     * Tracks every path seen so far so that no entry can replace another. Keys are
     * Unicode- and case-folded: two names that differ only by case would silently
     * overwrite each other on a case-insensitive file system.
     */
    private class EntryRegistry {
        private enum class Kind { FILE, DIRECTORY, IMPLICIT_DIRECTORY }

        private val kinds = HashMap<String, Kind>()
        var fileCount = 0
            private set

        fun register(relativePath: String, isDirectory: Boolean) {
            val segments = relativePath.split('/')

            var prefix = ""
            for (index in 0 until segments.size - 1) {
                prefix = if (index == 0) segments[0] else "$prefix/${segments[index]}"
                val key = foldedKey(prefix)
                when (kinds[key]) {
                    Kind.FILE -> throw ImportAbort(LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
                    null -> kinds[key] = Kind.IMPLICIT_DIRECTORY
                    else -> Unit
                }
            }

            val key = foldedKey(relativePath)
            val existing = kinds[key]
            when {
                existing == null -> {
                    kinds[key] = if (isDirectory) Kind.DIRECTORY else Kind.FILE
                    if (!isDirectory) fileCount++
                }
                // A directory entry may legitimately follow files created inside it.
                isDirectory && existing == Kind.IMPLICIT_DIRECTORY -> kinds[key] = Kind.DIRECTORY
                (existing == Kind.FILE) == !isDirectory ->
                    throw ImportAbort(LumiAvatarImportFailure.DUPLICATE_ENTRY)
                else -> throw ImportAbort(LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
            }
        }

        private fun foldedKey(path: String): String =
            Normalizer.normalize(path, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    /**
     * Records whether a failure came from the wrapped stream itself and keeps the first
     * bytes so an empty archive can be told apart from non-ZIP input.
     */
    private class ArchiveSource(input: InputStream) : FilterInputStream(input) {
        private val head = ByteArray(HEAD_SIZE)
        private var headSize = 0

        var sourceFailed = false
            private set

        override fun read(): Int {
            val value = try {
                super.read()
            } catch (error: IOException) {
                sourceFailed = true
                throw error
            }
            if (value >= 0) remember(value.toByte())
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = try {
                `in`.read(buffer, offset, length)
            } catch (error: IOException) {
                sourceFailed = true
                throw error
            }
            for (index in 0 until count.coerceAtLeast(0)) {
                if (headSize >= HEAD_SIZE) break
                remember(buffer[offset + index])
            }
            return count
        }

        override fun skip(n: Long): Long {
            return try {
                super.skip(n)
            } catch (error: IOException) {
                sourceFailed = true
                throw error
            }
        }

        fun startsWithEmptyArchiveMarker(): Boolean =
            headSize == HEAD_SIZE &&
                head[0] == 'P'.code.toByte() &&
                head[1] == 'K'.code.toByte() &&
                head[2] == 5.toByte() &&
                head[3] == 6.toByte()

        private fun remember(value: Byte) {
            if (headSize < HEAD_SIZE) head[headSize++] = value
        }

        private companion object {
            const val HEAD_SIZE = 4
        }
    }

    /** Control-flow carrier: no message and no stack trace, so nothing can leak. */
    private class ImportAbort(val reason: LumiAvatarImportFailure) :
        RuntimeException(null, null, false, false)

    private fun exists(path: Path): Boolean = Files.exists(path, LinkOption.NOFOLLOW_LINKS)

    private fun readAttributesNoFollow(path: Path): BasicFileAttributes? =
        try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) {
            null
        }

    /** Best-effort recursive delete that never follows symbolic links. */
    private fun deleteTreeQuietly(root: Path) {
        try {
            if (!exists(root)) return
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        runCatching { Files.deleteIfExists(file) }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                        runCatching { Files.deleteIfExists(file) }
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        runCatching { Files.deleteIfExists(dir) }
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        } catch (_: Exception) {
            // Cleanup is best effort; the original failure is what gets reported.
        }
    }

    private fun closeQuietly(stream: InputStream) {
        try {
            stream.close()
        } catch (_: Exception) {
            // Nothing useful to do: the import outcome is already decided.
        }
    }
}
