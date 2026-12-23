package dev.lumia.lumichan.avatar

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.io.File

/**
 * Outcome of the structural check that runs after a successful import.
 *
 * [Valid] means: one manifest parsed, every file it references exists inside the package
 * as a non-empty regular file with the expected extension. It does **not** mean the
 * `.moc3` is a real Cubism model, that the textures are decodable, or that the Cubism
 * SDK can load it. Only a later, successful SDK load may move the runtime to READY.
 */
sealed interface LumiAvatarPackageVerification {
    data class Valid(val descriptor: LumiAvatarModelPackageDescriptor) : LumiAvatarPackageVerification

    /** The package is intact on disk but is not a usable Cubism package. */
    data class Invalid(
        val manifestFailure: LumiAvatarManifestFailure?,
        val issues: List<LumiAvatarModelPackageIssue>,
    ) : LumiAvatarPackageVerification

    /** The package could not be inspected because of a file-system failure. */
    data object Unreadable : LumiAvatarPackageVerification
}

/**
 * Reads the manifest of a freshly imported package, resolves it, and runs
 * [LumiAvatarModelPackageValidator] through a file-access seam that cannot leave the
 * package root. All reads refuse symbolic links at every path component.
 */
object LumiAvatarPackageVerifier {
    fun verify(
        packagesDirectory: File,
        packageId: String,
        manifestPath: String,
    ): LumiAvatarPackageVerification {
        return try {
            if (!LumiAvatarPackageImporter.isValidPackageId(packageId)) {
                return LumiAvatarPackageVerification.Unreadable
            }
            val packageRoot = packagesDirectory.toPath().toRealPath().resolve(packageId)
            val rootAttrs = attributes(packageRoot)
            if (rootAttrs == null || !rootAttrs.isDirectory) {
                return LumiAvatarPackageVerification.Unreadable
            }
            verifyIn(packageRoot, manifestPath)
        } catch (_: IOException) {
            LumiAvatarPackageVerification.Unreadable
        } catch (_: RuntimeException) {
            LumiAvatarPackageVerification.Unreadable
        }
    }

    internal fun verifyIn(packageRoot: Path, manifestPath: String): LumiAvatarPackageVerification {
        val access = ConfinedFileAccess(packageRoot)

        val size = access.sizeBytes(manifestPath)
            ?: return LumiAvatarPackageVerification.Unreadable
        if (size > LumiAvatarManifestResolver.MAX_MANIFEST_BYTES) {
            return LumiAvatarPackageVerification.Invalid(
                LumiAvatarManifestFailure.MANIFEST_TOO_LARGE,
                emptyList(),
            )
        }

        val bytes = access.readBytes(manifestPath, LumiAvatarManifestResolver.MAX_MANIFEST_BYTES)
            ?: return LumiAvatarPackageVerification.Unreadable
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return LumiAvatarPackageVerification.Invalid(
                LumiAvatarManifestFailure.NOT_A_JSON_OBJECT,
                emptyList(),
            )
        }

        return when (val resolution = LumiAvatarManifestResolver.resolve(manifestPath, text)) {
            is LumiAvatarManifestResolution.Rejected ->
                LumiAvatarPackageVerification.Invalid(resolution.reason, emptyList())

            is LumiAvatarManifestResolution.Resolved -> {
                val validation = LumiAvatarModelPackageValidator.validate(resolution.descriptor, access)
                if (validation.isValid) {
                    LumiAvatarPackageVerification.Valid(resolution.descriptor)
                } else {
                    LumiAvatarPackageVerification.Invalid(null, validation.issues)
                }
            }
        }
    }

    private fun attributes(path: Path): BasicFileAttributes? =
        try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) {
            null
        }

    /**
     * File access that is structurally unable to leave [root]: paths are resolved one
     * segment at a time, every component must be a real directory (the last one a
     * regular file), and symbolic links are never followed.
     */
    private class ConfinedFileAccess(private val root: Path) : LumiAvatarModelFileAccess {
        override fun sizeBytes(relativePath: String): Long? =
            resolveRegularFile(relativePath)?.second?.size()

        fun readBytes(relativePath: String, maxBytes: Long): ByteArray? {
            val (path, attrs) = resolveRegularFile(relativePath) ?: return null
            if (attrs.size() > maxBytes) return null
            return try {
                Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
                    // Read at most maxBytes + 1 so a file that grew after the size check is caught.
                    val data = input.readNBytes((maxBytes + 1).toInt())
                    if (data.size.toLong() > maxBytes) null else data
                }
            } catch (_: IOException) {
                null
            }
        }

        private fun resolveRegularFile(relativePath: String): Pair<Path, BasicFileAttributes>? {
            if (relativePath.isBlank() || relativePath.startsWith('/') || '\\' in relativePath) return null
            val segments = relativePath.split('/')
            if (segments.any { it.isBlank() || it == "." || it == ".." }) return null

            var current = root
            for ((index, segment) in segments.withIndex()) {
                current = current.resolve(segment)
                if (current.parent == null || !current.startsWith(root)) return null
                val attrs = attributes(current) ?: return null
                if (attrs.isSymbolicLink) return null
                val isLast = index == segments.lastIndex
                if (isLast) {
                    return if (attrs.isRegularFile) current to attrs else null
                }
                if (!attrs.isDirectory) return null
            }
            return null
        }
    }
}
