package dev.lumia.lumichan.avatar

/**
 * Paths resolved from a Cubism `.model3.json` manifest.
 *
 * The descriptor must be created only after the manifest has been parsed and
 * its model, texture, and optional physics references have been resolved.
 * Paths are relative to one private model-package root.
 */
data class LumiAvatarModelPackageDescriptor(
    val model3JsonPath: String,
    val moc3Path: String,
    val texturePaths: List<String>,
    val physics3JsonPath: String? = null,
)

/** Minimal file-system seam; implementations must stay scoped to the package root. */
fun interface LumiAvatarModelFileAccess {
    /** Returns the file size in bytes, or null when the file does not exist or cannot be read. */
    fun sizeBytes(relativePath: String): Long?
}

enum class LumiAvatarModelPackageIssueCode {
    INVALID_PATH,
    UNEXPECTED_EXTENSION,
    NO_TEXTURES,
    MISSING_FILE,
    EMPTY_FILE,
}

data class LumiAvatarModelPackageIssue(
    val code: LumiAvatarModelPackageIssueCode,
    /** Safe package-relative path only; untrusted paths are never echoed. */
    val relativePath: String? = null,
)

/** Result of validating every required file in a resolved Cubism model package. */
data class LumiAvatarModelPackageValidation(
    val isValid: Boolean,
    val issues: List<LumiAvatarModelPackageIssue>,
)

/**
 * Validates package completeness before it can be reported as modelAvailable.
 *
 * This does not implement the Cubism JSON parser or renderer. The caller must
 * resolve paths from the actual model3 manifest first, then validate those
 * files through a package-root-confined [LumiAvatarModelFileAccess].
 */
object LumiAvatarModelPackageValidator {
    fun validate(
        descriptor: LumiAvatarModelPackageDescriptor,
        files: LumiAvatarModelFileAccess,
    ): LumiAvatarModelPackageValidation {
        val issues = mutableListOf<LumiAvatarModelPackageIssue>()
        val requiredFiles = buildList {
            add(descriptor.model3JsonPath to ".model3.json")
            add(descriptor.moc3Path to ".moc3")
            descriptor.texturePaths.forEach { add(it to ".png") }
            descriptor.physics3JsonPath?.let { add(it to ".physics3.json") }
        }

        if (descriptor.texturePaths.isEmpty()) {
            issues += LumiAvatarModelPackageIssue(
                LumiAvatarModelPackageIssueCode.NO_TEXTURES,
            )
        }

        requiredFiles.forEach { (path, expectedExtension) ->
            if (!isSafePackageRelativePath(path)) {
                // Do not echo untrusted input: it may contain an absolute device path.
                issues += LumiAvatarModelPackageIssue(
                    LumiAvatarModelPackageIssueCode.INVALID_PATH,
                )
                return@forEach
            }

            if (!path.endsWith(expectedExtension, ignoreCase = true)) {
                issues += LumiAvatarModelPackageIssue(
                    LumiAvatarModelPackageIssueCode.UNEXPECTED_EXTENSION,
                    path,
                )
                return@forEach
            }

            val size = files.sizeBytes(path)
            when {
                size == null -> issues += LumiAvatarModelPackageIssue(
                    LumiAvatarModelPackageIssueCode.MISSING_FILE,
                    path,
                )
                size <= 0L -> issues += LumiAvatarModelPackageIssue(
                    LumiAvatarModelPackageIssueCode.EMPTY_FILE,
                    path,
                )
            }
        }

        return LumiAvatarModelPackageValidation(
            isValid = issues.isEmpty(),
            issues = issues.toList(),
        )
    }

    private fun isSafePackageRelativePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith('/') || '\\\\' in path || '\\u0000' in path) {
            return false
        }
        if (Regex("^[A-Za-z]:").containsMatchIn(path)) return false

        return path.split('/').all { segment ->
            segment.isNotBlank() && segment != "." && segment != ".."
        }
    }
}
