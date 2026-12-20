package dev.lumia.lumichan.avatar

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAvatarPackageImporterTest {
    @Test
    fun importsOneManifestIntoCommittedPackageDirectory() {
        val root = Files.createTempDirectory("lumi-avatar-import-").toFile()
        try {
            val result = importZip(
                root,
                "model/model.model3.json" to "{}".toByteArray(),
                "model/model.moc3" to byteArrayOf(1, 2, 3),
            )

            assertTrue("Expected import success, got $result", result is LumiAvatarImportResult.Success)
            val success = result as LumiAvatarImportResult.Success
            assertEquals("model/model.model3.json", success.modelManifestPath)
            assertEquals(2, success.extractedEntries)
            assertEquals(5L, success.totalBytes)
            assertTrue(File(success.packageDirectory, success.modelManifestPath).isFile)
            assertFalse(File(root, ".test-package.importing").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsTraversalWithoutWritingOutsideStagingRoot() {
        val root = Files.createTempDirectory("lumi-avatar-traversal-").toFile()
        try {
            val result = importZip(
                root,
                "../escape.txt" to "nope".toByteArray(),
                "model.model3.json" to "{}".toByteArray(),
            )

            assertFailure(result, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
            assertFalse(File(root, "escape.txt").exists())
            assertFalse(File(root, ".test-package.importing").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsAbsoluteAndWindowsArchivePaths() {
        val root = Files.createTempDirectory("lumi-avatar-absolute-").toFile()
        try {
            val absolute = importZip(root, "/tmp/evil.txt" to byteArrayOf(1))
            assertFailure(absolute, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)

            val windows = importZip(root, "C:/temp/evil.txt" to byteArrayOf(1))
            assertFailure(windows, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun enforcesEntryCountAndStreamingByteLimits() {
        val root = Files.createTempDirectory("lumi-avatar-limits-").toFile()
        try {
            val tooMany = importZip(
                root,
                listOf(
                    "a.model3.json" to byteArrayOf(1),
                    "b.txt" to byteArrayOf(2),
                ),
                limits = LumiAvatarImportLimits(maxEntries = 1),
            )
            assertFailure(tooMany, LumiAvatarImportFailure.TOO_MANY_ENTRIES)

            val tooLarge = importZip(
                root,
                listOf(
                    "a.model3.json" to ByteArray(9),
                ),
                limits = LumiAvatarImportLimits(
                    maxEntries = 10,
                    maxEntryBytes = 8,
                    maxTotalBytes = 16,
                ),
            )
            assertFailure(tooLarge, LumiAvatarImportFailure.ENTRY_TOO_LARGE)

            val packageTooLarge = importZip(
                root,
                listOf(
                    "a.model3.json" to ByteArray(5),
                    "b.txt" to ByteArray(5),
                ),
                limits = LumiAvatarImportLimits(
                    maxEntries = 10,
                    maxEntryBytes = 8,
                    maxTotalBytes = 8,
                ),
            )
            assertFailure(packageTooLarge, LumiAvatarImportFailure.PACKAGE_TOO_LARGE)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsMissingOrAmbiguousManifest() {
        val root = Files.createTempDirectory("lumi-avatar-manifest-").toFile()
        try {
            val missing = importZip(root, "texture.png" to byteArrayOf(1))
            assertFailure(missing, LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)

            val ambiguous = importZip(
                root,
                "one.model3.json" to byteArrayOf(1),
                "two.model3.json" to byteArrayOf(2),
            )
            assertFailure(ambiguous, LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnsafeOrReusedPackageIds() {
        val root = Files.createTempDirectory("lumi-avatar-package-id-").toFile()
        try {
            val invalid = importZip(root, "model.model3.json" to byteArrayOf(1), packageId = "../bad")
            assertFailure(invalid, LumiAvatarImportFailure.INVALID_PACKAGE_ID)

            val existing = File(root, "test-package")
            assertTrue(existing.mkdir())
            val duplicate = importZip(
                root,
                "model.model3.json" to byteArrayOf(1),
            )
            assertFailure(duplicate, LumiAvatarImportFailure.DESTINATION_EXISTS)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun importZip(
        root: File,
        vararg entries: Pair<String, ByteArray>,
        packageId: String = "test-package",
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult = importZip(root, entries.toList(), packageId, limits)

    private fun importZip(
        root: File,
        entries: List<Pair<String, ByteArray>>,
        packageId: String = "test-package",
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult {
        val bytes = ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

        return LumiAvatarPackageImporter.importZip(
            archive = ByteArrayInputStream(bytes),
            packagesDirectory = root,
            packageId = packageId,
            limits = limits,
        )
    }

    private fun assertFailure(
        result: LumiAvatarImportResult,
        expected: LumiAvatarImportFailure,
    ) {
        assertTrue("Expected failure $expected, got $result", result is LumiAvatarImportResult.Failure)
        assertEquals("Unexpected failure result: $result", expected, (result as LumiAvatarImportResult.Failure).reason)
    }
}
