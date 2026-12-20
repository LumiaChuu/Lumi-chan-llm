package dev.lumia.lumichan.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAvatarModelPackageValidatorTest {
    private val descriptor = LumiAvatarModelPackageDescriptor(
        model3JsonPath = "model/Lumi.model3.json",
        moc3Path = "model/Lumi.moc3",
        texturePaths = listOf("model/texture_00.png", "model/texture_01.png"),
        physics3JsonPath = "model/Lumi.physics3.json",
    )

    @Test
    fun acceptsCompleteNonEmptyPackage() {
        val result = LumiAvatarModelPackageValidator.validate(descriptor) { 128L }

        assertTrue(result.isValid)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun rejectsMissingRequiredFiles() {
        val result = LumiAvatarModelPackageValidator.validate(descriptor) { path ->
            if (path == "model/texture_01.png") null else 128L
        }

        assertFalse(result.isValid)
        assertEquals(
            listOf(
                LumiAvatarModelPackageIssue(
                    LumiAvatarModelPackageIssueCode.MISSING_FILE,
                    "model/texture_01.png",
                ),
            ),
            result.issues,
        )
    }

    @Test
    fun rejectsEmptyFiles() {
        val result = LumiAvatarModelPackageValidator.validate(descriptor) { path ->
            if (path == "model/Lumi.moc3") 0L else 128L
        }

        assertFalse(result.isValid)
        assertEquals(
            LumiAvatarModelPackageIssueCode.EMPTY_FILE,
            result.issues.single().code,
        )
    }

    @Test
    fun rejectsTraversalAndAbsolutePathsBeforeFileAccessWithoutEchoingThem() {
        val unsafe = descriptor.copy(
            moc3Path = "../outside/Lumi.moc3",
            texturePaths = listOf("/storage/emulated/0/texture.png"),
        )
        val accessedPaths = mutableListOf<String>()

        val result = LumiAvatarModelPackageValidator.validate(unsafe) { path ->
            accessedPaths += path
            128L
        }

        assertFalse(result.isValid)
        assertFalse("../outside/Lumi.moc3" in accessedPaths)
        assertFalse("/storage/emulated/0/texture.png" in accessedPaths)
        val invalidPathIssues = result.issues.filter {
            it.code == LumiAvatarModelPackageIssueCode.INVALID_PATH
        }
        assertEquals(2, invalidPathIssues.size)
        invalidPathIssues.forEach { assertNull(it.relativePath) }
    }

    @Test
    fun rejectsWindowsPathsAndBackslashSeparators() {
        val unsafe = descriptor.copy(
            moc3Path = "C:\\models\\Lumi.moc3",
        )

        val result = LumiAvatarModelPackageValidator.validate(unsafe) { 128L }

        assertFalse(result.isValid)
        assertEquals(
            LumiAvatarModelPackageIssueCode.INVALID_PATH,
            result.issues.single().code,
        )
        assertNull(result.issues.single().relativePath)
    }

    @Test
    fun rejectsUnexpectedExtensions() {
        val invalid = descriptor.copy(
            model3JsonPath = "model/Lumi.json",
            texturePaths = listOf("model/texture_00.jpg"),
        )

        val result = LumiAvatarModelPackageValidator.validate(invalid) { 128L }

        assertFalse(result.isValid)
        assertEquals(
            2,
            result.issues.count {
                it.code == LumiAvatarModelPackageIssueCode.UNEXPECTED_EXTENSION
            },
        )
    }

    @Test
    fun rejectsPackageWithoutTextures() {
        val result = LumiAvatarModelPackageValidator.validate(
            descriptor.copy(texturePaths = emptyList()),
        ) { 128L }

        assertFalse(result.isValid)
        assertTrue(
            result.issues.any {
                it.code == LumiAvatarModelPackageIssueCode.NO_TEXTURES
            },
        )
    }

    @Test
    fun physicsFileIsOptionalButRequiredWhenDeclared() {
        val withoutPhysics = descriptor.copy(physics3JsonPath = null)
        val valid = LumiAvatarModelPackageValidator.validate(withoutPhysics) { 128L }
        val missingPhysics = LumiAvatarModelPackageValidator.validate(descriptor) { path ->
            if (path.endsWith(".physics3.json")) null else 128L
        }

        assertTrue(valid.isValid)
        assertFalse(missingPhysics.isValid)
        assertEquals(
            LumiAvatarModelPackageIssueCode.MISSING_FILE,
            missingPhysics.issues.single().code,
        )
    }
}
