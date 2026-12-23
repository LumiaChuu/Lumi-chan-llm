package dev.lumia.lumichan.avatar

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class LumiAvatarPackageVerifierTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("lumi-avatar-verify-").toFile()
    }

    @After
    fun tearDown() {
        deleteNoFollow(root)
    }

    // ------------------------------------------------------------- verification

    @Test
    fun acceptsCompletePackage() {
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText(manifest())
            File(dir, "m.moc3").writeBytes(byteArrayOf(1))
            File(dir, "t0.png").writeBytes(byteArrayOf(2))
            File(dir, "m.physics3.json").writeText("{}")
        }

        val result = LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json")

        assertTrue("Expected Valid, got $result", result is LumiAvatarPackageVerification.Valid)
        val descriptor = (result as LumiAvatarPackageVerification.Valid).descriptor
        assertEquals("m.moc3", descriptor.moc3Path)
        assertEquals(listOf("t0.png"), descriptor.texturePaths)
    }

    @Test
    fun reportsMissingReferencedFileAsValidatorIssue() {
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText(manifest(physics = null))
            File(dir, "t0.png").writeBytes(byteArrayOf(2)) // moc3 is missing
        }

        val invalid = assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"))

        assertEquals("no manifest-level failure expected", null, invalid.manifestFailure)
        assertEquals(
            "exactly the missing moc3 should be reported, got ${invalid.issues}",
            listOf(LumiAvatarModelPackageIssueCode.MISSING_FILE),
            invalid.issues.map { it.code },
        )
    }

    @Test
    fun reportsEmptyFileAndMissingTextures() {
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText("""{"FileReferences":{"Moc":"m.moc3"}}""")
            File(dir, "m.moc3").writeBytes(ByteArray(0))
        }

        val codes = assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"))
            .issues.map { it.code }

        assertTrue("empty moc3 should be flagged, got $codes", LumiAvatarModelPackageIssueCode.EMPTY_FILE in codes)
        assertTrue("a model without textures should be flagged, got $codes", LumiAvatarModelPackageIssueCode.NO_TEXTURES in codes)
    }

    @Test
    fun reportsUnexpectedExtension() {
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText("""{"FileReferences":{"Moc":"m.bin","Textures":["t0.png"]}}""")
            File(dir, "m.bin").writeBytes(byteArrayOf(1))
            File(dir, "t0.png").writeBytes(byteArrayOf(2))
        }

        val codes = assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"))
            .issues.map { it.code }

        assertEquals(listOf(LumiAvatarModelPackageIssueCode.UNEXPECTED_EXTENSION), codes)
    }

    @Test
    fun rejectsOversizedAndNonUtf8Manifests() {
        makePackage("big") { dir ->
            File(dir, "m.model3.json").writeBytes(ByteArray((LumiAvatarManifestResolver.MAX_MANIFEST_BYTES + 1).toInt()) { ' '.code.toByte() })
        }
        assertEquals(
            LumiAvatarManifestFailure.MANIFEST_TOO_LARGE,
            assertInvalid(LumiAvatarPackageVerifier.verify(root, "big", "m.model3.json")).manifestFailure,
        )

        makePackage("bad-utf8") { dir ->
            File(dir, "m.model3.json").writeBytes(byteArrayOf(0x7B, 0xC3.toByte(), 0x28, 0x7D)) // invalid UTF-8 sequence
        }
        assertEquals(
            LumiAvatarManifestFailure.NOT_A_JSON_OBJECT,
            assertInvalid(LumiAvatarPackageVerifier.verify(root, "bad-utf8", "m.model3.json")).manifestFailure,
        )
    }

    @Test
    fun propagatesManifestRejection() {
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText("""{"FileReferences":{"Moc":"../m.moc3","Textures":["t.png"]}}""")
        }

        assertEquals(
            LumiAvatarManifestFailure.INVALID_REFERENCE,
            assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json")).manifestFailure,
        )
    }

    @Test
    fun unreadablePackageOrManifestIsReportedAsUnreadable() {
        assertEquals(
            "package directory does not exist",
            LumiAvatarPackageVerification.Unreadable,
            LumiAvatarPackageVerifier.verify(root, "nope", "m.model3.json"),
        )

        makePackage("pkg") { /* empty package */ }
        assertEquals(
            "manifest file does not exist",
            LumiAvatarPackageVerification.Unreadable,
            LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"),
        )
    }

    // ------------------------------------------------------------- symlinks

    @Test
    fun symlinkedReferenceIsTreatedAsMissingNeverFollowed() {
        val outside = File(root, "outside.png").apply { writeBytes(byteArrayOf(9)) }
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText(manifest(physics = null))
            File(dir, "m.moc3").writeBytes(byteArrayOf(1))
            assumeSymlinks { Files.createSymbolicLink(File(dir, "t0.png").toPath(), outside.toPath()) }
        }

        val codes = assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"))
            .issues.map { it.code }

        assertEquals("a link to an outside file must not satisfy the reference", listOf(LumiAvatarModelPackageIssueCode.MISSING_FILE), codes)
    }

    @Test
    fun symlinkedDirectoryComponentIsNotTraversed() {
        val outside = File(root, "outside").apply { mkdir() }
        File(outside, "t0.png").writeBytes(byteArrayOf(9))
        makePackage("pkg") { dir ->
            File(dir, "m.model3.json").writeText("""{"FileReferences":{"Moc":"m.moc3","Textures":["tex/t0.png"]}}""")
            File(dir, "m.moc3").writeBytes(byteArrayOf(1))
            assumeSymlinks { Files.createSymbolicLink(File(dir, "tex").toPath(), outside.toPath()) }
        }

        val codes = assertInvalid(LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"))
            .issues.map { it.code }

        assertEquals("a linked directory must not be walked through", listOf(LumiAvatarModelPackageIssueCode.MISSING_FILE), codes)
    }

    @Test
    fun symlinkedManifestIsNeverRead() {
        val outside = File(root, "outside.json").apply { writeText(manifest()) }
        makePackage("pkg") { dir ->
            assumeSymlinks { Files.createSymbolicLink(File(dir, "m.model3.json").toPath(), outside.toPath()) }
        }

        assertEquals(
            LumiAvatarPackageVerification.Unreadable,
            LumiAvatarPackageVerifier.verify(root, "pkg", "m.model3.json"),
        )
    }

    @Test
    fun rejectsUnsafePackageIdsWithoutResolvingOutsideThePackagesRoot() {
        // A sibling package that "../<root name>/outside" would resolve to if verify()
        // blindly joined the id onto the packages root.
        val outside = File(root, "outside")
        assertTrue(outside.mkdirs())
        File(outside, "m.model3.json").writeText(manifest())
        File(outside, "m.moc3").writeBytes(byteArrayOf(1))
        File(outside, "t0.png").writeBytes(byteArrayOf(2))
        File(outside, "m.physics3.json").writeText("{}")

        val unsafeIds = listOf(
            "../${root.name}/outside",
            outside.absolutePath,
            "a/b",
            ".",
            "..",
            "",
            ".pkg.importing",
            "x".repeat(65),
        )
        unsafeIds.forEach { id ->
            assertEquals(
                "id '$id' must be rejected before resolving a directory",
                LumiAvatarPackageVerification.Unreadable,
                LumiAvatarPackageVerifier.verify(root, id, "m.model3.json"),
            )
        }
    }

    // ------------------------------------------------------------- package deletion

    @Test
    fun deletePackageRemovesOnlyThatCommittedPackage() {
        makePackage("pkg") { dir -> File(dir, "sub").mkdir(); File(dir, "sub/a.bin").writeBytes(byteArrayOf(1)) }
        makePackage("other") { dir -> File(dir, "keep.bin").writeBytes(byteArrayOf(1)) }

        assertTrue("delete should succeed", LumiAvatarPackageImporter.deletePackage(root, "pkg"))

        assertFalse("package must be gone", File(root, "pkg").exists())
        assertTrue("sibling package must be untouched", File(root, "other/keep.bin").isFile)
    }

    @Test
    fun deletePackageRefusesUnsafeIdsAndStagingNames() {
        File(root, ".pkg.importing").mkdir()
        makePackage("pkg") { }

        listOf("../pkg", "", ".", "..", ".pkg.importing", "a/b", "pkg/", "x".repeat(65)).forEach { id ->
            assertFalse("id '$id' must be refused", LumiAvatarPackageImporter.deletePackage(root, id))
        }

        assertTrue("staging directory must survive", File(root, ".pkg.importing").isDirectory)
        assertTrue("package must survive refused deletions", File(root, "pkg").isDirectory)
    }

    @Test
    fun deletePackageIsIdempotent() {
        makePackage("pkg") { }

        assertTrue(LumiAvatarPackageImporter.deletePackage(root, "pkg"))
        assertTrue("deleting an already-absent package is a success", LumiAvatarPackageImporter.deletePackage(root, "pkg"))
    }

    @Test
    fun deletePackageDoesNotFollowSymlinkAtPackageId() {
        val outside = File(root, "outside").apply { mkdir() }
        val precious = File(outside, "precious.txt").apply { writeText("keep") }
        assumeSymlinks { Files.createSymbolicLink(File(root, "pkg").toPath(), outside.toPath()) }

        assertFalse("a symlink is not a package and must be refused", LumiAvatarPackageImporter.deletePackage(root, "pkg"))

        assertTrue("target of the link must be intact", precious.isFile)
    }

    // ----------------------------------------------------------------- helpers

    private fun manifest(physics: String? = "m.physics3.json"): String {
        val physicsPart = physics?.let { ""","Physics":"$it"""" }.orEmpty()
        return """{"Version":3,"FileReferences":{"Moc":"m.moc3","Textures":["t0.png"]$physicsPart}}"""
    }

    private fun makePackage(id: String, populate: (File) -> Unit) {
        val dir = File(root, id)
        assertTrue("test setup: create package dir", dir.mkdirs())
        populate(dir)
    }

    private fun assertInvalid(result: LumiAvatarPackageVerification): LumiAvatarPackageVerification.Invalid {
        assertTrue("Expected Invalid, got $result", result is LumiAvatarPackageVerification.Invalid)
        return result as LumiAvatarPackageVerification.Invalid
    }

    private fun assumeSymlinks(create: () -> Unit) {
        val supported = try {
            create()
            true
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IOException) {
            false
        }
        assumeTrue("symbolic links are not supported in this environment", supported)
    }

    private fun deleteNoFollow(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) file.listFiles()?.forEach(::deleteNoFollow)
        Files.deleteIfExists(path)
    }
}
