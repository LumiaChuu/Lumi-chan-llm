package dev.lumia.lumichan.avatar

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LumiAvatarPackageImporterTest {
    // ---------------------------------------------------------------- success

    @Test
    fun importsOneManifestIntoCommittedPackageDirectory() {
        withRoot("lumi-avatar-import-") { root ->
            val result = importZip(
                root,
                "model/model.model3.json" to "{}".toByteArray(),
                "model/model.moc3" to byteArrayOf(1, 2, 3),
            )

            assertTrue("Expected import success, got $result", result is LumiAvatarImportResult.Success)
            val success = result as LumiAvatarImportResult.Success
            assertEquals("manifest path should be package-relative", "model/model.model3.json", success.modelManifestPath)
            assertEquals("both file entries should be counted", 2, success.extractedEntries)
            assertEquals("total bytes should equal the sum of extracted file sizes", 5L, success.totalBytes)
            assertEquals("packageId should be echoed back", PACKAGE_ID, success.packageId)
            assertEquals(
                "package must be committed under the packages root",
                File(root.canonicalFile, PACKAGE_ID),
                success.packageDirectory,
            )
            assertTrue(
                "manifest file should exist in the committed package",
                File(success.packageDirectory, success.modelManifestPath).isFile,
            )
            assertArrayEquals(
                "extracted bytes must match the archive content",
                byteArrayOf(1, 2, 3),
                File(success.packageDirectory, "model/model.moc3").readBytes(),
            )
            assertNoStaging(root)
        }
    }

    @Test
    fun importsNestedDirectoriesAndExplicitDirectoryEntries() {
        withRoot("lumi-avatar-dirs-") { root ->
            val result = importZip(
                root,
                listOf(
                    "textures/" to null,
                    "textures/skin/" to null,
                    "textures/skin/texture_00.png" to byteArrayOf(9),
                    "model.model3.json" to "{}".toByteArray(),
                ),
            )

            val success = assertSuccess(result)
            assertEquals("only file entries carry bytes; directory entries still count as entries", 4, success.extractedEntries)
            assertTrue(
                "nested file must be extracted under its directory",
                File(success.packageDirectory, "textures/skin/texture_00.png").isFile,
            )
        }
    }

    @Test
    fun acceptsPerEntryLimitExactlyAtBoundary() {
        withRoot("lumi-avatar-boundary-") { root ->
            val result = importZip(
                root,
                listOf("a.model3.json" to ByteArray(8)),
                limits = LumiAvatarImportLimits(maxEntries = 1, maxEntryBytes = 8, maxTotalBytes = 8),
            )

            assertEquals(
                "an entry of exactly maxEntryBytes (and total of exactly maxTotalBytes) must be accepted",
                8L,
                assertSuccess(result).totalBytes,
            )
        }
    }

    // -------------------------------------------------------------- manifests

    @Test
    fun rejectsMissingOrAmbiguousManifest() {
        withRoot("lumi-avatar-manifest-") { root ->
            val missing = importZip(root, "texture.png" to byteArrayOf(1))
            assertFailure("archive without any .model3.json", missing, LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)
            assertNoPackageOrStaging(root, "missing manifest")

            val ambiguous = importZip(
                root,
                "one.model3.json" to byteArrayOf(1),
                "two.model3.json" to byteArrayOf(2),
            )
            assertFailure("archive with two .model3.json files", ambiguous, LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)
            assertNoPackageOrStaging(root, "multiple manifests")
        }
    }

    @Test
    fun manifestSuffixMatchIsCaseInsensitiveSoUppercaseDuplicatesAreCounted() {
        withRoot("lumi-avatar-manifest-case-") { root ->
            val result = importZip(
                root,
                "a/one.model3.json" to byteArrayOf(1),
                "b/TWO.MODEL3.JSON" to byteArrayOf(2),
            )

            assertFailure(
                "a lower-case and an upper-case manifest are still two manifests",
                result,
                LumiAvatarImportFailure.INVALID_MANIFEST_COUNT,
            )
        }
    }

    // ----------------------------------------------------------- path hazards

    @Test
    fun rejectsTraversalWithoutWritingOutsideStagingRoot() {
        withRoot("lumi-avatar-traversal-") { root ->
            val result = importZip(
                root,
                "../escape.txt" to "nope".toByteArray(),
                "model.model3.json" to "{}".toByteArray(),
            )

            assertFailure("'../' entry", result, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
            assertFalse("traversal must not create a file beside the packages root", File(root, "escape.txt").exists())
            assertFalse("traversal must not create a file in the packages root parent", File(root.parentFile, "escape.txt").exists())
            assertNoPackageOrStaging(root, "traversal")
        }
    }

    @Test
    fun rejectsEveryUnsafeEntryNameShape() {
        val unsafe = listOf(
            "absolute unix path" to "/tmp/evil.txt",
            "windows drive path with slash" to "C:/temp/evil.txt",
            "windows drive path lower-case" to "c:/temp/evil.txt",
            "windows drive without separator" to "C:evil.txt",
            "backslash separator" to "dir\\evil.txt",
            "backslash traversal" to "..\\evil.txt",
            "embedded traversal" to "a/../../evil.txt",
            "leading dot segment" to "./evil.txt",
            "embedded dot segment" to "a/./evil.txt",
            "bare dot-dot" to "..",
            "empty middle segment" to "a//evil.txt",
            "NUL byte" to "evil\u0000.txt",
            "newline control character" to "evil\n.txt",
            "blank name" to " ",
        )
        unsafe.forEach { (label, name) ->
            withRoot("lumi-avatar-unsafe-") { root ->
                val result = importZip(root, name to byteArrayOf(1))
                assertFailure("$label (entry name rejected before any write)", result, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
                assertNoPackageOrStaging(root, label)
            }
        }
    }

    @Test
    fun rejectsOverlongNamesAndExcessiveDepth() {
        withRoot("lumi-avatar-long-") { root ->
            val longSegment = "a".repeat(300)
            assertFailure(
                "a single path segment longer than 255 bytes",
                importZip(root, "$longSegment.txt" to byteArrayOf(1)),
                LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
            )

            val deep = (1..40).joinToString("/") { "d$it" } + "/file.txt"
            assertFailure(
                "a path nested far deeper than the depth limit",
                importZip(root, deep to byteArrayOf(1)),
                LumiAvatarImportFailure.INVALID_ARCHIVE_PATH,
            )
            assertNoPackageOrStaging(root, "long/deep names")
        }
    }

    @Test
    fun zipSymlinkEntryIsExtractedAsPlainFileNeverAsLink() {
        withRoot("lumi-avatar-symlink-entry-") { root ->
            // Unix mode bits are not interpreted by java.util.zip, so a "symlink" entry is
            // just a small file whose content looks like a target path.
            val result = importZip(
                root,
                "link" to "../../../etc/passwd".toByteArray(),
                "model.model3.json" to "{}".toByteArray(),
            )

            val success = assertSuccess(result)
            val link = File(success.packageDirectory, "link").toPath()
            assertFalse("archive entry must never become a symbolic link", Files.isSymbolicLink(link))
            assertTrue("archive entry must be a regular file", Files.isRegularFile(link, LinkOption.NOFOLLOW_LINKS))
            assertEquals(
                "content must be stored verbatim as data",
                "../../../etc/passwd",
                String(Files.readAllBytes(link)),
            )
        }
    }

    // -------------------------------------------------------------- duplicates

    @Test
    fun rejectsDuplicateZipEntriesWithoutOverwriting() {
        withRoot("lumi-avatar-duplicate-") { root ->
            val bytes = duplicateEntryZip()

            val result = LumiAvatarPackageImporter.importZip(
                archive = ByteArrayInputStream(bytes),
                packagesDirectory = root,
                packageId = PACKAGE_ID,
            )

            assertFailure("two entries both named 'a.txt'", result, LumiAvatarImportFailure.DUPLICATE_ENTRY)
            assertNoPackageOrStaging(root, "duplicate entries")
        }
    }

    @Test
    fun rejectsNamesThatCollideAfterCaseFolding() {
        withRoot("lumi-avatar-case-") { root ->
            val result = importZip(
                root,
                "Model.model3.json" to byteArrayOf(1),
                "model.MODEL3.json" to byteArrayOf(2),
            )

            assertFailure(
                "names differing only by case overwrite each other on case-insensitive file systems",
                result,
                LumiAvatarImportFailure.DUPLICATE_ENTRY,
            )
            assertNoPackageOrStaging(root, "case-fold duplicate")
        }
    }

    @Test
    fun rejectsFileThenDirectoryConflict() {
        withRoot("lumi-avatar-conflict-") { root ->
            val fileThenChild = importZip(
                root,
                "a" to byteArrayOf(1),
                "a/b.txt" to byteArrayOf(2),
            )
            assertFailure("file 'a' followed by 'a/b.txt'", fileThenChild, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)

            val fileThenDir = importZip(
                root,
                listOf(
                    "a" to byteArrayOf(1),
                    "a/" to null,
                ),
            )
            assertFailure("file 'a' followed by directory entry 'a/'", fileThenDir, LumiAvatarImportFailure.INVALID_ARCHIVE_PATH)
            assertNoPackageOrStaging(root, "file/dir conflict")
        }
    }

    // ------------------------------------------------------------------ limits

    @Test
    fun enforcesEntryCountAndStreamingByteLimits() {
        withRoot("lumi-avatar-limits-") { root ->
            val tooMany = importZip(
                root,
                listOf(
                    "a.model3.json" to byteArrayOf(1),
                    "b.txt" to byteArrayOf(2),
                ),
                limits = LumiAvatarImportLimits(maxEntries = 1),
            )
            assertFailure("2 entries with maxEntries=1", tooMany, LumiAvatarImportFailure.TOO_MANY_ENTRIES)
            assertNoPackageOrStaging(root, "entry count limit")

            val tooLarge = importZip(
                root,
                listOf("a.model3.json" to ByteArray(9)),
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 16),
            )
            assertFailure("9-byte entry with maxEntryBytes=8", tooLarge, LumiAvatarImportFailure.ENTRY_TOO_LARGE)
            assertNoPackageOrStaging(root, "per-entry limit")

            val packageTooLarge = importZip(
                root,
                listOf(
                    "a.model3.json" to ByteArray(5),
                    "b.txt" to ByteArray(5),
                ),
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 8),
            )
            assertFailure("5+5 bytes with maxTotalBytes=8", packageTooLarge, LumiAvatarImportFailure.PACKAGE_TOO_LARGE)
            assertNoPackageOrStaging(root, "total limit")
        }
    }

    @Test
    fun byteLimitsAreMeasuredFromTheDecompressedStreamNotZipMetadata() {
        withRoot("lumi-avatar-bomb-") { root ->
            // 4 MiB of zeros deflates to a few KiB: a classic small-archive/large-output bomb.
            val bomb = ByteArray(4 * 1024 * 1024)
            val archive = zipBytes(listOf("bomb.model3.json" to bomb))
            assertTrue(
                "test precondition: archive should be tiny compared with its content (was ${archive.size} bytes)",
                archive.size < 64 * 1024,
            )

            val result = LumiAvatarPackageImporter.importZip(
                archive = ByteArrayInputStream(archive),
                packagesDirectory = root,
                packageId = PACKAGE_ID,
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 1024, maxTotalBytes = 2048),
            )

            assertFailure("decompression bomb with a 1 KiB per-entry limit", result, LumiAvatarImportFailure.ENTRY_TOO_LARGE)
            assertNoPackageOrStaging(root, "bomb")
        }
    }

    @Test
    fun directoryEntryPayloadsAreSubjectToStreamingByteLimits() {
        withRoot("lumi-avatar-dir-limits-") { root ->
            val accepted = importZip(
                root,
                listOf(
                    "dir/" to ByteArray(4),
                    "model.model3.json" to ByteArray(2),
                ),
                packageId = "dir-ok",
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 8),
            )
            assertEquals(
                "directory payload consumes stream budget but only files count toward extracted bytes",
                2L,
                assertSuccess(accepted).totalBytes,
            )

            val tooLarge = importZip(
                root,
                listOf(
                    "dir/" to ByteArray(9),
                    "model.model3.json" to ByteArray(1),
                ),
                packageId = "dir-big",
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 64),
            )
            assertFailure("directory entry payload over maxEntryBytes", tooLarge, LumiAvatarImportFailure.ENTRY_TOO_LARGE)
            assertFalse(File(root, "dir-big").exists())
            assertNoStaging(root)

            val totalTooLarge = importZip(
                root,
                listOf(
                    "dir/" to ByteArray(6),
                    "model.model3.json" to ByteArray(5),
                ),
                packageId = "dir-total",
                limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 8, maxTotalBytes = 8),
            )
            assertFailure(
                "directory payload plus file payload over maxTotalBytes",
                totalTooLarge,
                LumiAvatarImportFailure.PACKAGE_TOO_LARGE,
            )
            assertFalse(File(root, "dir-total").exists())
            assertNoStaging(root)
        }
    }

    @Test
    fun invalidLimitsAreRejectedAtConstruction() {
        listOf<() -> LumiAvatarImportLimits>(
            { LumiAvatarImportLimits(maxEntries = 0) },
            { LumiAvatarImportLimits(maxEntryBytes = 0) },
            { LumiAvatarImportLimits(maxTotalBytes = 0) },
            { LumiAvatarImportLimits(maxEntryBytes = 10, maxTotalBytes = 5) },
        ).forEachIndexed { index, build ->
            val failed = try {
                build()
                false
            } catch (_: IllegalArgumentException) {
                true
            }
            assertTrue("limits case #$index should throw IllegalArgumentException", failed)
        }
    }

    // ------------------------------------------------------ archive shape/bytes

    @Test
    fun rejectsEmptyArchive() {
        withRoot("lumi-avatar-empty-") { root ->
            val result = LumiAvatarPackageImporter.importZip(
                archive = ByteArrayInputStream(EMPTY_ZIP),
                packagesDirectory = root,
                packageId = PACKAGE_ID,
            )

            assertFailure("valid ZIP containing zero entries", result, LumiAvatarImportFailure.EMPTY_ARCHIVE)
            assertNoPackageOrStaging(root, "empty archive")
        }
    }

    @Test
    fun rejectsZeroByteAndGarbageInputAsCorruptNotEmpty() {
        withRoot("lumi-avatar-corrupt-") { root ->
            assertFailure(
                "random non-ZIP bytes",
                LumiAvatarPackageImporter.importZip(
                    ByteArrayInputStream("this is definitely not a zip file".toByteArray()),
                    root,
                    PACKAGE_ID,
                ),
                LumiAvatarImportFailure.CORRUPT_ARCHIVE,
            )
            assertFailure(
                "zero-byte stream",
                LumiAvatarPackageImporter.importZip(ByteArrayInputStream(ByteArray(0)), root, PACKAGE_ID),
                LumiAvatarImportFailure.CORRUPT_ARCHIVE,
            )
            assertNoPackageOrStaging(root, "garbage input")
        }
    }

    @Test
    fun rejectsTruncatedArchive() {
        withRoot("lumi-avatar-truncated-") { root ->
            val noise = ByteArray(4000).also { java.util.Random(42).nextBytes(it) }
            val full = zipBytes(listOf("model.model3.json" to noise))
            val truncated = full.copyOf(1500)

            val result = LumiAvatarPackageImporter.importZip(ByteArrayInputStream(truncated), root, PACKAGE_ID)

            assertFailure("archive cut off in the middle of an entry", result, LumiAvatarImportFailure.CORRUPT_ARCHIVE)
            assertNoPackageOrStaging(root, "truncated archive")
        }
    }

    @Test
    fun rejectsCorruptedEntryData() {
        withRoot("lumi-avatar-bitflip-") { root ->
            val noise = ByteArray(2000).also { java.util.Random(7).nextBytes(it) }
            val bytes = zipBytes(listOf("model.model3.json" to noise), method = ZipEntry.STORED)
            // Flip a byte inside the stored payload so the entry CRC no longer matches.
            bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0xFF).toByte()

            val result = LumiAvatarPackageImporter.importZip(ByteArrayInputStream(bytes), root, PACKAGE_ID)

            assertFailure("stored entry whose payload no longer matches its CRC", result, LumiAvatarImportFailure.CORRUPT_ARCHIVE)
            assertNoPackageOrStaging(root, "bad CRC")
        }
    }

    // --------------------------------------------------------- id & destination

    @Test
    fun rejectsUnsafeOrReusedPackageIds() {
        withRoot("lumi-avatar-package-id-") { root ->
            val invalidIds = listOf("../bad", "a/b", "a\\b", "", ".", "..", "with space", ".hidden/x", "x".repeat(65), "naïve", "id\u0000")
            invalidIds.forEach { id ->
                val result = importZip(root, "model.model3.json" to byteArrayOf(1), packageId = id)
                assertFailure("package id '${id.replace("\u0000", "\\0")}'", result, LumiAvatarImportFailure.INVALID_PACKAGE_ID)
            }
            assertNoPackageOrStaging(root, "invalid ids (nothing may be created in or around the root)")
            assertFalse("a rejected id must not create anything beside the root", File(root.parentFile, "bad").exists())

            val accepted = importZip(root, "model.model3.json" to byteArrayOf(1), packageId = "Ab_9-" + "x".repeat(59))
            assertSuccess(accepted)
        }
    }

    @Test
    fun refusesExistingDestinationAndLeavesItUntouched() {
        withRoot("lumi-avatar-existing-") { root ->
            val existing = File(root, PACKAGE_ID)
            assertTrue("test precondition: create destination", existing.mkdir())
            val marker = File(existing, "keep.txt").apply { writeText("original") }

            val result = importZip(root, "model.model3.json" to byteArrayOf(1))

            assertFailure("destination directory already exists", result, LumiAvatarImportFailure.DESTINATION_EXISTS)
            assertEquals("existing package content must not be modified", "original", marker.readText())
            assertEquals("existing package must not gain files", listOf("keep.txt"), existing.list()!!.toList())
            assertFalse("no staging may be left next to the existing package", File(root, ".$PACKAGE_ID.importing").exists())
        }
    }

    @Test
    fun refusesStaleStagingDirectoryAndDoesNotDeleteIt() {
        withRoot("lumi-avatar-stale-staging-") { root ->
            val stale = File(root, ".$PACKAGE_ID.importing")
            assertTrue("test precondition: create stale staging", stale.mkdir())

            val result = importZip(root, "model.model3.json" to byteArrayOf(1))

            assertFailure("another import (or a crashed one) owns the staging directory", result, LumiAvatarImportFailure.DESTINATION_EXISTS)
            assertTrue("importer must not delete a staging directory it does not own", stale.isDirectory)
        }
    }

    @Test
    fun danglingSymlinkAtDestinationCountsAsExisting() {
        withRoot("lumi-avatar-dangling-") { root ->
            val link = File(root, PACKAGE_ID).toPath()
            assumeSymlinks { Files.createSymbolicLink(link, File(root, "does-not-exist").toPath()) }

            val result = importZip(root, "model.model3.json" to byteArrayOf(1))

            assertFailure("a symlink (even dangling) occupying the package id", result, LumiAvatarImportFailure.DESTINATION_EXISTS)
            assertTrue("the planted link must be left alone", Files.isSymbolicLink(link))
        }
    }

    @Test
    fun symlinkedPackagesRootIsResolvedOnceAndStillUsable() {
        withRoot("lumi-avatar-root-link-") { root ->
            val real = File(root, "real").apply { mkdir() }
            val alias = File(root, "alias").toPath()
            assumeSymlinks { Files.createSymbolicLink(alias, real.toPath()) }

            val result = importZip(alias.toFile(), "model.model3.json" to byteArrayOf(1))

            val success = assertSuccess(result)
            assertTrue("package must physically live in the real directory", File(real, PACKAGE_ID).isDirectory)
            assertEquals("returned directory must be the resolved real path", real.canonicalFile, success.packageDirectory.parentFile)
        }
    }

    // ------------------------------------------------------ filesystem & streams

    @Test
    fun reportsFilesystemFailureWithoutLeakingPaths() {
        withRoot("lumi-avatar-fsfail-") { root ->
            val notADirectory = File(root, "packages").apply { writeText("I am a file, not a directory") }

            val result = LumiAvatarPackageImporter.importZip(
                archive = ByteArrayInputStream(zipBytes(listOf("model.model3.json" to byteArrayOf(1)))),
                packagesDirectory = notADirectory,
                packageId = PACKAGE_ID,
            )

            assertFailure("packages directory is a regular file", result, LumiAvatarImportFailure.IO_FAILURE)
            assertEquals("the blocking file must remain untouched", "I am a file, not a directory", notADirectory.readText())
            // The result type carries only an enum, so there is structurally no path or message to leak.
            assertEquals(
                "Failure should expose only the coarse reason",
                "Failure(reason=IO_FAILURE)",
                result.toString(),
            )
        }
    }

    @Test
    fun streamFailureMidExtractionIsIoFailureAndCleansUp() {
        withRoot("lumi-avatar-stream-fail-") { root ->
            val archive = zipBytes(
                listOf(
                    "textures/t0.png" to ByteArray(2000) { it.toByte() },
                    "model.model3.json" to ByteArray(2000) { (it * 7).toByte() },
                ),
                method = ZipEntry.STORED,
            )
            val failing = FailingInputStream(archive, failAfterBytes = 2300)

            val result = LumiAvatarPackageImporter.importZip(failing, root, PACKAGE_ID)

            assertFailure("input stream throws IOException after some entries were written", result, LumiAvatarImportFailure.IO_FAILURE)
            assertNoPackageOrStaging(root, "stream failure after partial extraction")
            assertTrue("stream must be closed after a failure", failing.closed)
        }
    }

    @Test
    fun streamIsClosedOnEveryOutcome() {
        withRoot("lumi-avatar-close-") { root ->
            val good = TrackingInputStream(zipBytes(listOf("model.model3.json" to byteArrayOf(1))))
            assertSuccess(LumiAvatarPackageImporter.importZip(good, root, "good"))
            assertTrue("stream must be closed on success (close is idempotent, so >1 calls are fine), was ${good.closeCount}", good.closeCount >= 1)

            val badId = TrackingInputStream(ByteArray(0))
            LumiAvatarPackageImporter.importZip(badId, root, "../bad")
            assertTrue("stream must be closed when package id is rejected before reading, was ${badId.closeCount}", badId.closeCount >= 1)

            val existing = TrackingInputStream(zipBytes(listOf("model.model3.json" to byteArrayOf(1))))
            LumiAvatarPackageImporter.importZip(existing, root, "good")
            assertTrue("stream must be closed when destination exists, was ${existing.closeCount}", existing.closeCount >= 1)

            val traversal = TrackingInputStream(zipBytes(listOf("../x" to byteArrayOf(1))))
            LumiAvatarPackageImporter.importZip(traversal, root, "other")
            assertTrue("stream must be closed on traversal rejection, was ${traversal.closeCount}", traversal.closeCount >= 1)
        }
    }

    @Test
    fun closeFailureDoesNotTurnSuccessIntoFailure() {
        withRoot("lumi-avatar-close-throws-") { root ->
            val archive = object : ByteArrayInputStream(zipBytes(listOf("model.model3.json" to byteArrayOf(1)))) {
                override fun close() = throw IOException("close failed")
            }

            val result = LumiAvatarPackageImporter.importZip(archive, root, PACKAGE_ID)

            assertSuccess(result)
        }
    }

    // ------------------------------------------------ staging / commit behaviour

    @Test
    fun packageIsInvisibleUntilCommittedAndStagingIsHiddenWhileImporting() {
        withRoot("lumi-avatar-staging-") { root ->
            val reachedMiddle = CountDownLatch(1)
            val release = CountDownLatch(1)
            val archive = BlockingInputStream(
                bytes = zipBytes(
                    listOf(
                        "a.png" to ByteArray(3000) { it.toByteArray1() },
                        "model.model3.json" to byteArrayOf(1),
                    ),
                    method = ZipEntry.STORED,
                ),
                blockAfterBytes = 1500,
                reached = reachedMiddle,
                release = release,
            )
            val outcome = AtomicReference<LumiAvatarImportResult>()
            val worker = Thread { outcome.set(LumiAvatarPackageImporter.importZip(archive, root, PACKAGE_ID)) }
            worker.start()
            try {
                assertTrue("importer should reach the blocking point", reachedMiddle.await(10, TimeUnit.SECONDS))

                assertFalse(
                    "destination must not exist before the archive is fully extracted",
                    File(root, PACKAGE_ID).exists(),
                )
                assertTrue(
                    "partially extracted data must live in the hidden staging directory",
                    File(root, ".$PACKAGE_ID.importing").isDirectory,
                )

                // A concurrent import of the same id must back off, not share or delete staging.
                val concurrent = importZip(root, "model.model3.json" to byteArrayOf(1))
                assertFailure("second import of the same id while the first is running", concurrent, LumiAvatarImportFailure.DESTINATION_EXISTS)
                assertTrue(
                    "the running import's staging must survive the rejected concurrent attempt",
                    File(root, ".$PACKAGE_ID.importing").isDirectory,
                )
            } finally {
                release.countDown()
                worker.join(10_000)
            }

            val success = assertSuccess(outcome.get())
            assertTrue("package exists after commit", success.packageDirectory.isDirectory)
            assertNoStaging(root)
        }
    }

    @Test
    fun failedImportNeverLeavesPackageAndAllowsRetryWithSameId() {
        withRoot("lumi-avatar-retry-") { root ->
            val first = importZip(root, "a.txt" to byteArrayOf(1)) // no manifest
            assertFailure("first attempt without a manifest", first, LumiAvatarImportFailure.INVALID_MANIFEST_COUNT)
            assertNoPackageOrStaging(root, "after failed attempt")

            val second = importZip(root, "model.model3.json" to byteArrayOf(1))
            assertSuccess(second)
        }
    }

    @Test
    fun purgeRemovesOnlyImporterOwnedStagingDirectories() {
        withRoot("lumi-avatar-purge-") { root ->
            val orphanA = File(root, ".crashed-1.importing").apply { mkdir() }
            File(orphanA, "partial.bin").writeBytes(byteArrayOf(1, 2, 3))
            File(orphanA, "sub").mkdir()
            val orphanB = File(root, ".crashed-2.importing").apply { mkdir() }
            val keepPackage = File(root, "real-package").apply { mkdir() }
            val keepHidden = File(root, ".not-staging").apply { mkdir() }
            val keepFile = File(root, ".file.importing").apply { writeText("a file, not a dir") }

            val removed = LumiAvatarPackageImporter.purgeInterruptedImports(root)

            assertEquals("two orphaned staging directories should be removed", 2, removed)
            assertFalse("orphan A removed", orphanA.exists())
            assertFalse("orphan B removed", orphanB.exists())
            assertTrue("committed package must be preserved", keepPackage.isDirectory)
            assertTrue("unrelated hidden directory must be preserved", keepHidden.isDirectory)
            assertTrue("a regular file with a staging-like name must be preserved", keepFile.isFile)
        }
    }

    @Test
    fun purgeDoesNotFollowSymlinksOutOfTheRoot() {
        withRoot("lumi-avatar-purge-link-") { root ->
            val outside = File(root, "outside").apply { mkdir() }
            val precious = File(outside, "precious.txt").apply { writeText("keep me") }
            val packages = File(root, "packages").apply { mkdir() }
            assumeSymlinks {
                Files.createSymbolicLink(File(packages, ".evil.importing").toPath(), outside.toPath())
            }

            LumiAvatarPackageImporter.purgeInterruptedImports(packages)

            assertTrue("purge must never delete through a symlink", precious.isFile)
            assertEquals("content must be intact", "keep me", precious.readText())
        }
    }

    @Test
    fun purgeOnMissingDirectoryIsHarmless() {
        withRoot("lumi-avatar-purge-missing-") { root ->
            assertEquals(
                "nothing to purge when the directory does not exist",
                0,
                LumiAvatarPackageImporter.purgeInterruptedImports(File(root, "nope")),
            )
        }
    }

    // ------------------------------------------------------------- integration

    @Test
    fun importedPackageIsOnlyStructuralAndStillNeedsSeparateValidation() {
        withRoot("lumi-avatar-validator-") { root ->
            // Extraction succeeds even though the manifest is not JSON and references nothing.
            val success = assertSuccess(importZip(root, "m.model3.json" to "not json".toByteArray()))

            val files = LumiAvatarModelFileAccess { relative ->
                File(success.packageDirectory, relative).takeIf { it.isFile }?.length()
            }
            val validation = LumiAvatarModelPackageValidator.validate(
                LumiAvatarModelPackageDescriptor(
                    model3JsonPath = success.modelManifestPath,
                    moc3Path = "m.moc3",
                    texturePaths = emptyList(),
                ),
                files,
            )

            assertFalse(
                "the validator must still reject an extracted-but-incomplete package; import success is not validity",
                validation.isValid,
            )
            assertTrue(
                "missing moc3 should be reported by the validator, got ${validation.issues}",
                validation.issues.any { it.code == LumiAvatarModelPackageIssueCode.MISSING_FILE },
            )
            assertNotNull("sanity: importer output feeds the validator through package-relative paths", success.modelManifestPath)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun Int.toByteArray1(): Byte = (this % 251).toByte()

    private inline fun withRoot(prefix: String, block: (File) -> Unit) {
        val root = Files.createTempDirectory(prefix).toFile()
        try {
            block(root)
        } finally {
            deleteRecursivelyNoFollow(root)
        }
    }

    private fun deleteRecursivelyNoFollow(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            file.listFiles()?.forEach(::deleteRecursivelyNoFollow)
        }
        Files.deleteIfExists(path)
    }

    private fun assumeSymlinks(create: () -> Unit) {
        val supported = try {
            create()
            true
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
        assumeTrue("symbolic links are not supported in this environment", supported)
    }

    private fun importZip(
        root: File,
        vararg entries: Pair<String, ByteArray>,
        packageId: String = PACKAGE_ID,
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult = importZip(root, entries.toList(), packageId, limits)

    @JvmName("importZipNullable")
    private fun importZip(
        root: File,
        entries: List<Pair<String, ByteArray?>>,
        packageId: String = PACKAGE_ID,
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult = LumiAvatarPackageImporter.importZip(
        archive = ByteArrayInputStream(zipBytes(entries)),
        packagesDirectory = root,
        packageId = packageId,
        limits = limits,
    )

    private fun importZip(
        root: File,
        entries: List<Pair<String, ByteArray>>,
        packageId: String = PACKAGE_ID,
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
    ): LumiAvatarImportResult = importZip(root, entries.map { it.first to it.second as ByteArray? }, packageId, limits)

    /** Builds a ZIP; a null payload creates a directory entry (name should end with '/'). */
    private fun zipBytes(entries: List<Pair<String, ByteArray?>>, method: Int = ZipEntry.DEFLATED): ByteArray =
        ByteArrayOutputStream().also { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, content) ->
                    val entry = ZipEntry(name)
                    if (content != null && method == ZipEntry.STORED) {
                        entry.method = ZipEntry.STORED
                        entry.size = content.size.toLong()
                        entry.compressedSize = content.size.toLong()
                        entry.crc = java.util.zip.CRC32().apply { update(content) }.value
                    }
                    zip.putNextEntry(entry)
                    if (content != null) zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    /**
     * java.util.zip refuses to write two entries with one name, so produce two distinct
     * same-length names and rename the second one in both the local and central headers.
     */
    private fun duplicateEntryZip(): ByteArray {
        val bytes = zipBytes(listOf("a.txt" to byteArrayOf(1), "b.txt" to byteArrayOf(2)))
        val from = "b.txt".toByteArray()
        val to = "a.txt".toByteArray()
        var replaced = 0
        var i = 0
        while (i <= bytes.size - from.size) {
            if (from.indices.all { bytes[i + it] == from[it] }) {
                to.copyInto(bytes, i)
                replaced++
                i += from.size
            } else {
                i++
            }
        }
        assertEquals("test precondition: patch local + central header names", 2, replaced)
        return bytes
    }

    private fun assertSuccess(result: LumiAvatarImportResult?): LumiAvatarImportResult.Success {
        assertTrue("Expected import success, got $result", result is LumiAvatarImportResult.Success)
        return result as LumiAvatarImportResult.Success
    }

    private fun assertFailure(
        scenario: String,
        result: LumiAvatarImportResult,
        expected: LumiAvatarImportFailure,
    ) {
        assertTrue("[$scenario] Expected failure $expected, got $result", result is LumiAvatarImportResult.Failure)
        assertEquals(
            "[$scenario] Unexpected failure reason; result was $result",
            expected,
            (result as LumiAvatarImportResult.Failure).reason,
        )
    }

    private fun assertNoStaging(root: File) {
        val staging = root.list()?.filter { it.endsWith(".importing") }.orEmpty()
        assertTrue("staging directories must not outlive an import, found $staging", staging.isEmpty())
    }

    private fun assertNoPackageOrStaging(root: File, scenario: String) {
        val leftovers = root.list()?.toList().orEmpty()
        assertTrue("[$scenario] packages root must be empty after a rejected import, found $leftovers", leftovers.isEmpty())
    }

    /** Stream that serves [bytes] but throws once [failAfterBytes] have been delivered. */
    private class FailingInputStream(bytes: ByteArray, private val failAfterBytes: Int) :
        FilterInputStream(ByteArrayInputStream(bytes)) {
        var closed = false
            private set
        private var delivered = 0

        override fun read(): Int {
            if (delivered >= failAfterBytes) throw IOException("simulated storage failure")
            return super.read().also { if (it >= 0) delivered++ }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (delivered >= failAfterBytes) throw IOException("simulated storage failure")
            val allowed = minOf(length, failAfterBytes - delivered)
            return super.read(buffer, offset, allowed).also { if (it > 0) delivered += it }
        }

        override fun close() {
            closed = true
            super.close()
        }
    }

    private class TrackingInputStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var closeCount = 0
            private set

        override fun close() {
            closeCount++
            super.close()
        }
    }

    /** Pauses the importer after [blockAfterBytes] until the test releases it. */
    private class BlockingInputStream(
        bytes: ByteArray,
        private val blockAfterBytes: Int,
        private val reached: CountDownLatch,
        private val release: CountDownLatch,
    ) : FilterInputStream(ByteArrayInputStream(bytes)) {
        private var delivered = 0
        private var blocked = false

        override fun read(): Int {
            maybeBlock()
            return super.read().also { if (it >= 0) delivered++ }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            maybeBlock()
            val allowed = if (blocked) length else minOf(length, maxOf(1, blockAfterBytes - delivered))
            return super.read(buffer, offset, allowed).also { if (it > 0) delivered += it }
        }

        private fun maybeBlock() {
            if (!blocked && delivered >= blockAfterBytes) {
                blocked = true
                reached.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
        }
    }

    private companion object {
        const val PACKAGE_ID = "test-package"

        /** End-of-central-directory record of a ZIP with zero entries. */
        val EMPTY_ZIP = byteArrayOf(0x50, 0x4B, 0x05, 0x06) + ByteArray(18)
    }
}
