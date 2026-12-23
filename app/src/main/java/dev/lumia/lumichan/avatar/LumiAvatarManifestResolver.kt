package dev.lumia.lumichan.avatar

import dev.lumia.lumichan.CloudSseParser

/** Why a `.model3.json` manifest could not be turned into a package descriptor. */
enum class LumiAvatarManifestFailure {
    /** Not UTF-8, not JSON, too deeply nested, or the root is not an object. */
    NOT_A_JSON_OBJECT,

    /** `FileReferences.Moc` is absent or not a string: no descriptor can be formed. */
    MISSING_MOC_REFERENCE,

    /** A reference is not a plain package-relative path (absolute, `..`, backslash, ...). */
    INVALID_REFERENCE,

    /** More texture references than any real model needs. */
    TOO_MANY_TEXTURES,

    /** The manifest file exceeds [LumiAvatarManifestResolver.MAX_MANIFEST_BYTES]. */
    MANIFEST_TOO_LARGE,
}

sealed interface LumiAvatarManifestResolution {
    data class Resolved(val descriptor: LumiAvatarModelPackageDescriptor) : LumiAvatarManifestResolution
    data class Rejected(val reason: LumiAvatarManifestFailure) : LumiAvatarManifestResolution
}

/**
 * Turns the text of a Cubism `.model3.json` into the [LumiAvatarModelPackageDescriptor]
 * that [LumiAvatarModelPackageValidator] expects.
 *
 * Deliberately narrow: it reads only `FileReferences.Moc`, `FileReferences.Textures`
 * and `FileReferences.Physics`, and resolves them relative to the manifest's own
 * directory. Every other key (motions, expressions, hit areas, groups, ...) is ignored.
 * Reference paths are accepted only when they are plain relative paths; `.`/`..`
 * segments are rejected outright rather than normalized, so a reference can never be
 * "fixed up" into something unexpected. Whether the referenced files exist is the
 * validator's job, not this class's. It does not load or understand the model.
 */
object LumiAvatarManifestResolver {
    const val MAX_MANIFEST_BYTES = 1L * 1024L * 1024L
    private const val MAX_TEXTURES = 64
    private const val MAX_REFERENCE_CHARS = 512

    fun resolve(manifestPath: String, manifestJson: String): LumiAvatarManifestResolution {
        val root = try {
            CloudSseParser.MiniJsonParser(manifestJson.removePrefix("\uFEFF")).parse()
        } catch (_: IllegalArgumentException) {
            null
        } as? Map<*, *> ?: return rejected(LumiAvatarManifestFailure.NOT_A_JSON_OBJECT)

        val references = root["FileReferences"] as? Map<*, *>
            ?: return rejected(LumiAvatarManifestFailure.MISSING_MOC_REFERENCE)

        val moc = references["Moc"] as? String
            ?: return rejected(LumiAvatarManifestFailure.MISSING_MOC_REFERENCE)

        val textureValues: List<Any?> = when (val raw = references["Textures"]) {
            null -> emptyList<Any?>()
            is List<*> -> raw
            else -> return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
        }
        if (textureValues.size > MAX_TEXTURES) {
            return rejected(LumiAvatarManifestFailure.TOO_MANY_TEXTURES)
        }

        val physics = when (val raw = references["Physics"]) {
            null -> null
            is String -> raw
            else -> return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
        }

        val baseDirectory = manifestPath.substringBeforeLast('/', missingDelimiterValue = "")

        val mocPath = join(baseDirectory, moc)
            ?: return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
        val texturePaths = textureValues.map { value ->
            val text = value as? String
                ?: return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
            join(baseDirectory, text)
                ?: return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
        }
        val physicsPath = physics?.let {
            join(baseDirectory, it) ?: return rejected(LumiAvatarManifestFailure.INVALID_REFERENCE)
        }

        return LumiAvatarManifestResolution.Resolved(
            LumiAvatarModelPackageDescriptor(
                model3JsonPath = manifestPath,
                moc3Path = mocPath,
                texturePaths = texturePaths,
                physics3JsonPath = physicsPath,
            ),
        )
    }

    private fun rejected(reason: LumiAvatarManifestFailure) =
        LumiAvatarManifestResolution.Rejected(reason)

    /** Joins [reference] under [baseDirectory], or returns null if it is not a plain relative path. */
    private fun join(baseDirectory: String, reference: String): String? {
        if (reference.isBlank() || reference.length > MAX_REFERENCE_CHARS) return null
        if (reference.startsWith('/') || '\\' in reference) return null
        if (reference.any { it.isISOControl() }) return null
        if (reference.length >= 2 && reference[1] == ':' &&
            (reference[0] in 'A'..'Z' || reference[0] in 'a'..'z')
        ) {
            return null
        }
        val segments = reference.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
        return if (baseDirectory.isEmpty()) reference else "$baseDirectory/$reference"
    }
}
