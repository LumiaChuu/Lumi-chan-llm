package dev.lumia.lumichan.avatar

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LumiAvatarImportControllerTest {
    private lateinit var packages: File
    private lateinit var executor: ExecutorService
    private lateinit var scope: CoroutineScope
    private val diagnostics = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        packages = Files.createTempDirectory("lumi-avatar-ctl-").toFile()
        executor = Executors.newFixedThreadPool(4)
        scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    }

    @After
    fun tearDown() {
        scope.cancel()
        executor.shutdownNow()
        deleteNoFollow(packages)
    }

    // ------------------------------------------------------------ picker

    @Test
    fun startsIdle() {
        val state = controller().state.value

        assertEquals(LumiAvatarImportPhase.IDLE, state.phase)
        assertNull("no error before anything happened", state.error)
        assertNull("no package before anything happened", state.validatedPackage)
    }

    @Test
    fun cancelledPickerReturnsToIdleWithoutError() {
        val controller = controller()

        assertTrue("first request should be accepted", controller.requestPick())
        assertEquals(LumiAvatarImportPhase.PICKING, controller.state.value.phase)
        controller.onPicked(null)

        assertEquals("backing out of the picker is not an error", LumiAvatarImportUiState(), controller.state.value)
        assertNoLeftovers("cancelled picker")
    }

    @Test
    fun resultWithoutPendingPickIsIgnored() {
        val controller = controller()
        val opened = AtomicBoolean(false)

        controller.onPicked { opened.set(true); zip(validPackage()) }

        assertFalse("a stale or duplicate picker callback must not read anything", opened.get())
        assertEquals(LumiAvatarImportPhase.IDLE, controller.state.value.phase)
    }

    @Test
    fun pickCannotBeRequestedWhileBusy() {
        val controller = controller()
        assertTrue(controller.requestPick())

        assertFalse("a second request while PICKING must be refused", controller.requestPick())
        assertEquals(LumiAvatarImportPhase.PICKING, controller.state.value.phase)
    }

    // ------------------------------------------------------------ source failures

    @Test
    fun nullInputStreamIsAnUnreadableSource() {
        val controller = controller()

        runImport(controller) { null }

        assertError(controller, LumiAvatarImportError.UNREADABLE_SOURCE)
        assertNoLeftovers("null stream")
    }

    @Test
    fun openerThatThrowsIsAnUnreadableSource() {
        listOf<() -> InputStream?>(
            { throw SecurityException("grant revoked") },
            { throw IOException("provider died") },
            { throw IllegalStateException("provider bug") },
        ).forEachIndexed { index, throwing ->
            val controller = controller()

            runImport(controller) { throwing() }

            assertError(controller, LumiAvatarImportError.UNREADABLE_SOURCE, "opener failure #$index")
            assertFalse(
                "exception text must never reach the state or diagnostics, got $diagnostics",
                diagnostics.any { it.contains("revoked") || it.contains("provider") },
            )
        }
        assertNoLeftovers("throwing openers")
    }

    @Test
    fun readFailureMidStreamIsUnreadableSourceAndCleansUp() {
        val archive = zipBytes(validPackage(), stored = true)
        val failing = FailingStream(archive, failAfterBytes = archive.size / 2)
        val controller = controller()

        runImport(controller) { failing }

        assertError(controller, LumiAvatarImportError.UNREADABLE_SOURCE, "a failing source stream is a source problem, not a storage problem")
        assertTrue("stream must be closed after failure", failing.closed)
        assertNoLeftovers("read failure")
    }

    // ------------------------------------------------------------ success & failure mapping

    @Test
    fun importSucceedsAndPackageIsOnlyStructurallyValid() {
        val controller = controller(newPackageId = { "pkg-1" })

        runImport(controller) { zip(validPackage()) }

        val state = awaitTerminal(controller)
        assertEquals("expected SUCCESS, got $state", LumiAvatarImportPhase.SUCCESS, state.phase)
        assertNotNull("validatedPackage must be present on SUCCESS", state.validatedPackage)
        val validated = state.validatedPackage!!
        assertEquals("pkg-1", validated.packageId)
        assertEquals("m.moc3", validated.descriptor.moc3Path)
        assertNull("no error on success", state.error)
        assertTrue("package must be committed", File(packages, "pkg-1/m.model3.json").isFile)
        assertNoStaging()
    }

    @Test
    fun mapsEveryImporterFailureToASafeCategory() {
        val cases = listOf(
            "corrupt bytes" to ("this is not a zip".toByteArray() to LumiAvatarImportError.ARCHIVE_CORRUPT),
            "zero bytes" to (ByteArray(0) to LumiAvatarImportError.ARCHIVE_CORRUPT),
            "empty archive" to (EMPTY_ZIP to LumiAvatarImportError.ARCHIVE_EMPTY),
            "traversal" to (zipBytes(mapOf("../evil.txt" to byteArrayOf(1), "m.model3.json" to "{}".toByteArray())) to LumiAvatarImportError.ARCHIVE_UNSAFE),
            "no manifest" to (zipBytes(mapOf("a.png" to byteArrayOf(1))) to LumiAvatarImportError.MANIFEST_COUNT),
            "two manifests" to (zipBytes(mapOf("a.model3.json" to byteArrayOf(1), "b.model3.json" to byteArrayOf(1))) to LumiAvatarImportError.MANIFEST_COUNT),
        )
        val controller = controller()
        cases.forEach { (label, case) ->
            val (bytes, expected) = case

            runImport(controller) { ByteArrayInputStream(bytes) }

            assertError(controller, expected, label)
            assertNoLeftovers(label)
            controller.acknowledgeResult()
        }
    }

    @Test
    fun truncatedArchiveIsReportedAsCorruptAndLeavesNothing() {
        val payload = ByteArray(4000).also { java.util.Random(42).nextBytes(it) }
        val full = zipBytes(mapOf("m.model3.json" to payload))
        val truncated = full.copyOf(1500)
        val controller = controller()

        runImport(controller) { ByteArrayInputStream(truncated) }

        assertError(controller, LumiAvatarImportError.ARCHIVE_CORRUPT, "truncated ZIP")
        assertNoLeftovers("truncated archive")
    }

    @Test
    fun oversizedArchiveIsReportedAsTooLarge() {
        val controller = controller(limits = LumiAvatarImportLimits(maxEntries = 10, maxEntryBytes = 16, maxTotalBytes = 32))

        runImport(controller) { zip(mapOf("m.model3.json" to ByteArray(64))) }

        assertError(controller, LumiAvatarImportError.ARCHIVE_TOO_LARGE)
        assertNoLeftovers("oversized")
    }

    @Test
    fun failedImportCanBeRetried() {
        val controller = controller()
        runImport(controller) { zip(mapOf("a.png" to byteArrayOf(1))) }
        assertError(controller, LumiAvatarImportError.MANIFEST_COUNT)

        runImport(controller) { zip(validPackage()) }

        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
    }

    @Test
    fun packageIdCollisionNeverOverwritesTheExistingPackage() {
        val controller = controller(newPackageId = { "same" })
        runImport(controller) { zip(validPackage()) }
        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        val original = File(packages, "same/m.moc3").readBytes()

        runImport(controller) { zip(validPackage(moc = byteArrayOf(9, 9, 9))) }

        assertError(controller, LumiAvatarImportError.STORAGE_FAILURE, "a colliding id must be refused")
        assertTrue("existing package must be untouched", original.contentEquals(File(packages, "same/m.moc3").readBytes()))
        assertNoStaging()
    }

    // ------------------------------------------------------------ validation after extraction

    @Test
    fun validationFailureAfterExtractionDiscardsThePackage() {
        val controller = controller(newPackageId = { "bad-pkg" })

        // Extraction succeeds (one manifest) but the manifest references files that do not exist.
        runImport(controller) { zip(mapOf("m.model3.json" to manifestJson().toByteArray())) }

        val state = awaitTerminal(controller)
        assertEquals("expected ERROR, got $state", LumiAvatarImportPhase.ERROR, state.phase)
        assertEquals(LumiAvatarImportError.PACKAGE_INVALID, state.error)
        assertTrue(
            "validator issues must be surfaced as codes, got ${state.issueCodes}",
            LumiAvatarModelPackageIssueCode.MISSING_FILE in state.issueCodes,
        )
        assertNull("an invalid package must not be exposed", state.validatedPackage)
        assertNoLeftovers("invalid package must not stay on disk")
    }

    @Test
    fun invalidPackageIsDeletedAndIdCanBeReused() {
        val controller = controller(newPackageId = { "reusable" })

        // Extraction succeeds, but the manifest references files that were not in the ZIP.
        runImport(controller) { zip(mapOf("m.model3.json" to manifestJson().toByteArray())) }
        assertError(controller, LumiAvatarImportError.PACKAGE_INVALID)
        assertFalse("invalid package must be deleted", File(packages, "reusable").exists())
        assertNoLeftovers("invalid package deletion")

        runImport(controller) { zip(validPackage()) }
        val state = awaitTerminal(controller)
        assertEquals("same id must be reusable after deleting the invalid package", LumiAvatarImportPhase.SUCCESS, state.phase)
        assertEquals("reusable", state.validatedPackage?.packageId)
        assertTrue("replacement package must be committed", File(packages, "reusable/m.model3.json").isFile)
        assertNoStaging()
    }

    @Test
    fun importingSameArchiveRepeatedlyCreatesIndependentPackages() {
        val ids = ArrayDeque(listOf("copy-1", "copy-2"))
        val archive = zipBytes(validPackage())
        val controller = controller(newPackageId = { ids.removeFirst() })

        runImport(controller) { ByteArrayInputStream(archive) }
        val first = awaitTerminal(controller)
        assertEquals(LumiAvatarImportPhase.SUCCESS, first.phase)
        assertEquals("copy-1", first.validatedPackage?.packageId)

        runImport(controller) { ByteArrayInputStream(archive) }
        val second = awaitTerminal(controller)
        assertEquals(LumiAvatarImportPhase.SUCCESS, second.phase)
        assertEquals("copy-2", second.validatedPackage?.packageId)

        assertEquals("both imports must persist independently", 2, packages.list()!!.count { !it.endsWith(".importing") })
        listOf("copy-1", "copy-2").forEach { id ->
            assertTrue("$id manifest", File(packages, "$id/m.model3.json").isFile)
            assertTrue("$id moc3", File(packages, "$id/m.moc3").isFile)
            assertTrue("$id texture", File(packages, "$id/t0.png").isFile)
        }
        assertNoStaging()
    }

    @Test
    fun malformedManifestAfterExtractionIsReportedWithManifestFailure() {
        val controller = controller()

        runImport(controller) { zip(mapOf("m.model3.json" to "not json".toByteArray())) }

        val state = awaitTerminal(controller)
        assertEquals(LumiAvatarImportError.PACKAGE_INVALID, state.error)
        assertEquals(LumiAvatarManifestFailure.NOT_A_JSON_OBJECT, state.manifestFailure)
        assertNoLeftovers("malformed manifest")
    }

    @Test
    fun unreadablePackageDuringVerificationIsDiscarded() {
        val controller = controller(
            verifier = { _, _, _ -> LumiAvatarPackageVerification.Unreadable },
            newPackageId = { "will-be-discarded" },
        )

        runImport(controller) { zip(validPackage()) }

        assertError(controller, LumiAvatarImportError.STORAGE_FAILURE)
        assertNoLeftovers("unreadable verification")
    }

    @Test
    fun failedDiscardIsLoggedWithoutPaths() {
        val controller = controller(
            verifier = { _, _, _ -> LumiAvatarPackageVerification.Invalid(null, emptyList()) },
            deletePackage = { _, _ -> false },
        )

        runImport(controller) { zip(validPackage()) }

        assertError(controller, LumiAvatarImportError.PACKAGE_INVALID)
        assertTrue("discard failure must be logged, got $diagnostics", "avatar_import_discard_failed" in diagnostics)
        assertFalse("log must not contain a path", diagnostics.any { it.contains(packages.path) || it.contains('/') })
    }

    // ------------------------------------------------------------ state transitions

    @Test
    fun walksThroughImportingAndValidatingBeforeSuccess() {
        val inImporter = CountDownLatch(1)
        val releaseImporter = CountDownLatch(1)
        val inVerifier = CountDownLatch(1)
        val releaseVerifier = CountDownLatch(1)
        val controller = controller(
            importer = { stream, dir, id, limits ->
                inImporter.countDown()
                releaseImporter.await(20, TimeUnit.SECONDS)
                LumiAvatarPackageImporter.importZip(stream, dir, id, limits)
            },
            verifier = { dir, id, manifest ->
                inVerifier.countDown()
                releaseVerifier.await(20, TimeUnit.SECONDS)
                LumiAvatarPackageVerifier.verify(dir, id, manifest)
            },
        )

        assertTrue(controller.requestPick())
        controller.onPicked { zip(validPackage()) }
        assertTrue("importer should start", inImporter.await(10, TimeUnit.SECONDS))
        assertEquals("while extracting", LumiAvatarImportPhase.IMPORTING, controller.state.value.phase)
        assertTrue("UI must report busy while importing", controller.state.value.isBusy)

        releaseImporter.countDown()
        assertTrue("verifier should start", inVerifier.await(10, TimeUnit.SECONDS))
        assertEquals("while verifying", LumiAvatarImportPhase.VALIDATING, controller.state.value.phase)

        releaseVerifier.countDown()
        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        assertFalse("SUCCESS is a result, not a busy phase", controller.state.value.isBusy)
    }

    @Test
    fun acknowledgeResultClearsSuccessAndErrorOnly() {
        val controller = controller()
        runImport(controller) { zip(mapOf("a.png" to byteArrayOf(1))) }
        assertError(controller, LumiAvatarImportError.MANIFEST_COUNT)

        controller.acknowledgeResult()
        assertEquals("ERROR dismissed", LumiAvatarImportPhase.IDLE, controller.state.value.phase)
        assertNull(controller.state.value.error)

        runImport(controller) { zip(validPackage()) }
        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        controller.acknowledgeResult()
        assertEquals("SUCCESS dismissed", LumiAvatarImportPhase.IDLE, controller.state.value.phase)
        assertNull("dismissing must drop the package reference", controller.state.value.validatedPackage)

        assertTrue(controller.requestPick())
        controller.acknowledgeResult()
        assertEquals("a pending pick must not be dismissed by acknowledge", LumiAvatarImportPhase.PICKING, controller.state.value.phase)
    }

    // ------------------------------------------------------------ duplicate / concurrent import

    @Test
    fun secondImportWhileFirstRunsIsIgnored() {
        val inImporter = CountDownLatch(1)
        val release = CountDownLatch(1)
        val importerCalls = AtomicInteger()
        val controller = controller(
            importer = { stream, dir, id, limits ->
                importerCalls.incrementAndGet()
                inImporter.countDown()
                release.await(20, TimeUnit.SECONDS)
                LumiAvatarPackageImporter.importZip(stream, dir, id, limits)
            },
        )
        assertTrue(controller.requestPick())
        controller.onPicked { zip(validPackage()) }
        assertTrue(inImporter.await(10, TimeUnit.SECONDS))

        val secondOpened = AtomicBoolean(false)
        assertFalse("a new pick must be refused while importing", controller.requestPick())
        controller.onPicked { secondOpened.set(true); zip(validPackage()) }
        release.countDown()

        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        assertFalse("the duplicate selection must never be opened", secondOpened.get())
        assertEquals("importer must run exactly once", 1, importerCalls.get())
        assertEquals("exactly one package may exist", 1, packages.list()!!.size)
    }

    @Test
    fun doubleDeliveryOfOneResultImportsOnce() {
        val importerCalls = AtomicInteger()
        val controller = controller(
            importer = { stream, dir, id, limits ->
                importerCalls.incrementAndGet()
                LumiAvatarPackageImporter.importZip(stream, dir, id, limits)
            },
        )
        assertTrue(controller.requestPick())

        controller.onPicked { zip(validPackage()) }
        controller.onPicked { zip(validPackage()) } // e.g. a replayed activity result

        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        assertEquals("one pick, one import", 1, importerCalls.get())
    }

    // ------------------------------------------------------------ cancellation & lifecycle

    @Test
    fun cancelDuringExtractionStopsTheReadAndCleansStaging() {
        val blocking = BlockingStream(zipBytes(bigPackage(), stored = true), blockAfterBytes = 4_000)
        val controller = controller()
        assertTrue(controller.requestPick())
        controller.onPicked { blocking }
        assertTrue("importer should be reading", blocking.reached.await(10, TimeUnit.SECONDS))
        assertTrue("staging exists while extracting", packages.list()!!.any { it.endsWith(".importing") })

        controller.cancel()
        assertEquals("cancel returns to IDLE immediately", LumiAvatarImportPhase.IDLE, controller.state.value.phase)
        blocking.release.countDown()

        awaitUntil("staging removed and stream closed after cancel") { blocking.closed && packages.list()!!.isEmpty() }
        assertEquals("a cancelled import must never publish a result", LumiAvatarImportPhase.IDLE, controller.state.value.phase)
        assertNull(controller.state.value.error)
        assertTrue("cancellation must not be logged as a failure, got $diagnostics", diagnostics.none { it.startsWith("avatar_import_failed") })
    }

    @Test
    fun scopeCancellationLikeViewModelClearedCleansUp() {
        val blocking = BlockingStream(zipBytes(bigPackage(), stored = true), blockAfterBytes = 4_000)
        val controller = controller()
        assertTrue(controller.requestPick())
        controller.onPicked { blocking }
        assertTrue(blocking.reached.await(10, TimeUnit.SECONDS))

        scope.cancel() // what happens when the owning ViewModel is cleared
        blocking.release.countDown()

        awaitUntil("staging removed after scope cancellation") { blocking.closed && packages.list()!!.isEmpty() }
    }

    @Test
    fun cancelAfterCommitDeletesTheCommittedPackage() {
        val inVerifier = CountDownLatch(1)
        val release = CountDownLatch(1)
        val controller = controller(
            newPackageId = { "committed" },
            verifier = { dir, id, manifest ->
                inVerifier.countDown()
                release.await(20, TimeUnit.SECONDS)
                LumiAvatarPackageVerifier.verify(dir, id, manifest)
            },
        )
        assertTrue(controller.requestPick())
        controller.onPicked { zip(validPackage()) }
        assertTrue(inVerifier.await(10, TimeUnit.SECONDS))
        assertTrue("package is already committed", File(packages, "committed").isDirectory)

        controller.cancel()
        release.countDown()

        awaitUntil("committed package removed after cancel") { packages.list()!!.isEmpty() }
        assertEquals(LumiAvatarImportPhase.IDLE, controller.state.value.phase)
    }

    @Test
    fun cancelAfterImporterCommitsButBeforeItReturnsStillDeletesPackage() {
        val importerCommitted = AtomicBoolean(false)
        val importerFinished = CountDownLatch(1)
        lateinit var subject: LumiAvatarImportController
        subject = controller(
            newPackageId = { "cancel-after-commit" },
            importer = { stream, dir, id, importLimits ->
                val result = LumiAvatarPackageImporter.importZip(stream, dir, id, importLimits)
                importerCommitted.set(result is LumiAvatarImportResult.Success)
                // Cancel while the blocking importer owns the result, before runImport resumes.
                subject.cancel()
                importerFinished.countDown()
                result
            },
        )
        assertTrue(subject.requestPick())
        subject.onPicked { zip(validPackage()) }

        assertTrue("importer should finish", importerFinished.await(10, TimeUnit.SECONDS))
        assertTrue("the importer must have committed before cancel", importerCommitted.get())
        awaitUntil("package committed before cancellation is removed") { packages.list()!!.isEmpty() }
        assertEquals(LumiAvatarImportPhase.IDLE, subject.state.value.phase)
    }

    @Test
    fun cancelledImportCannotClobberALaterImport() {
        val blocking = BlockingStream(zipBytes(bigPackage(), stored = true), blockAfterBytes = 4_000)
        val controller = controller()
        assertTrue(controller.requestPick())
        controller.onPicked { blocking }
        assertTrue(blocking.reached.await(10, TimeUnit.SECONDS))
        controller.cancel()

        // Start a fresh import before the cancelled one has finished unwinding.
        runImport(controller) { zip(validPackage()) }
        blocking.release.countDown()

        val state = awaitTerminal(controller)
        assertEquals("the new import's result must stand, got $state", LumiAvatarImportPhase.SUCCESS, state.phase)
        awaitUntil("old staging gone") { packages.list()!!.none { it.endsWith(".importing") } }
        assertEquals("still SUCCESS after the old job finished", LumiAvatarImportPhase.SUCCESS, controller.state.value.phase)
    }

    @Test
    fun slowOpenerThatFailsAfterCancelCannotOverwriteIdle() {
        // ContentResolver.openInputStream() blocks and cannot be interrupted. If the user cancels
        // while it is blocked and it later fails, that late failure must not resurrect an ERROR.
        val insideOpener = CountDownLatch(1)
        val releaseOpener = CountDownLatch(1)
        val controller = controller()
        assertTrue(controller.requestPick())
        controller.onPicked {
            insideOpener.countDown()
            releaseOpener.await(20, TimeUnit.SECONDS)
            null // the provider gives up after the user already cancelled
        }
        assertTrue("opener should be running", insideOpener.await(10, TimeUnit.SECONDS))

        controller.cancel()
        releaseOpener.countDown()
        Thread.sleep(300) // give the orphaned job time to (wrongly) publish

        assertEquals(
            "a cancelled import's late failure must be dropped",
            LumiAvatarImportUiState(),
            controller.state.value,
        )
        assertTrue("and must not be logged either, got $diagnostics", diagnostics.none { it.startsWith("avatar_import_failed") })
    }

    @Test
    fun cancelOutsideAnImportChangesNothing() {
        val controller = controller()
        controller.cancel()
        assertEquals(LumiAvatarImportPhase.IDLE, controller.state.value.phase)

        runImport(controller) { zip(validPackage()) }
        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        controller.cancel()
        assertEquals("a finished result is not cancellable", LumiAvatarImportPhase.SUCCESS, controller.state.value.phase)
    }

    @Test
    fun importWaitsForStartupRecovery() {
        val recoveryDone = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        val controller = controller(awaitRecovery = { recoveryDone.await(20, TimeUnit.SECONDS) })
        assertTrue(controller.requestPick())

        controller.onPicked { opened.set(true); zip(validPackage()) }
        Thread.sleep(300)
        assertFalse("nothing may be read before recovery has finished", opened.get())
        assertEquals(LumiAvatarImportPhase.IMPORTING, controller.state.value.phase)

        recoveryDone.countDown()
        assertEquals(LumiAvatarImportPhase.SUCCESS, awaitTerminal(controller).phase)
        assertTrue(opened.get())
    }

    @Test
    fun unexpectedExceptionBecomesASafeErrorAndLeavesNothing() {
        val controller = controller(importer = { _, _, _, _ -> throw IllegalStateException("secret /data/user/0/x") })

        runImport(controller) { zip(validPackage()) }

        assertError(controller, LumiAvatarImportError.UNEXPECTED)
        assertFalse("exception text must not leak", diagnostics.any { it.contains("secret") || it.contains("/data") })
    }

    @Test
    fun userMessagesNeverContainPathsOrExceptionText() {
        LumiAvatarImportError.values().forEach { error ->
            assertTrue("message for $error must be non-blank", error.userMessage.isNotBlank())
            assertFalse("message for $error must not look like a path: ${error.userMessage}", error.userMessage.contains('/'))
        }
    }

    // ------------------------------------------------------------ helpers

    private fun controller(
        limits: LumiAvatarImportLimits = LumiAvatarImportLimits(),
        newPackageId: () -> String = { java.util.UUID.randomUUID().toString() },
        awaitRecovery: suspend () -> Unit = {},
        importer: (InputStream, File, String, LumiAvatarImportLimits) -> LumiAvatarImportResult =
            { stream, dir, id, importLimits -> LumiAvatarPackageImporter.importZip(stream, dir, id, importLimits) },
        verifier: (File, String, String) -> LumiAvatarPackageVerification =
            { dir, id, manifest -> LumiAvatarPackageVerifier.verify(dir, id, manifest) },
        deletePackage: (File, String) -> Boolean =
            { dir, id -> LumiAvatarPackageImporter.deletePackage(dir, id) },
    ) = LumiAvatarImportController(
        scope = scope,
        ioDispatcher = executor.asCoroutineDispatcher(),
        packagesDirectory = packages,
        awaitRecovery = awaitRecovery,
        limits = limits,
        newPackageId = newPackageId,
        importer = importer,
        verifier = verifier,
        deletePackage = deletePackage,
        onDiagnostic = { diagnostics += it },
    )

    private fun runImport(controller: LumiAvatarImportController, open: () -> InputStream?) {
        assertTrue("requestPick should be accepted from ${controller.state.value.phase}", controller.requestPick())
        controller.onPicked { open() }
    }

    private fun awaitTerminal(controller: LumiAvatarImportController): LumiAvatarImportUiState = runBlocking {
        withTimeout(20_000) {
            controller.state.first {
                it.phase == LumiAvatarImportPhase.SUCCESS || it.phase == LumiAvatarImportPhase.ERROR
            }
        }
    }

    private fun assertError(
        controller: LumiAvatarImportController,
        expected: LumiAvatarImportError,
        label: String = "import",
    ) {
        val state = awaitTerminal(controller)
        assertEquals("[$label] expected ERROR, got $state", LumiAvatarImportPhase.ERROR, state.phase)
        assertEquals("[$label] wrong error category; state was $state", expected, state.error)
        assertNull("[$label] no package may be exposed on ERROR", state.validatedPackage)
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for: $what; packages dir has ${packages.list()?.toList()}")
    }

    private fun assertNoStaging() {
        val staging = packages.list()?.filter { it.endsWith(".importing") }.orEmpty()
        assertTrue("staging directories must not outlive an import, found $staging", staging.isEmpty())
    }

    private fun assertNoLeftovers(label: String) {
        // Wait briefly: cleanup in a failing path finishes before the terminal state, but cancelled paths are async.
        awaitUntil("[$label] packages root empty") { packages.list()?.isEmpty() != false }
    }

    private fun manifestJson() =
        """{"Version":3,"FileReferences":{"Moc":"m.moc3","Textures":["t0.png"]}}"""

    private fun validPackage(moc: ByteArray = byteArrayOf(1, 2, 3)): Map<String, ByteArray> = mapOf(
        "m.model3.json" to manifestJson().toByteArray(),
        "m.moc3" to moc,
        "t0.png" to byteArrayOf(4, 5),
    )

    private fun bigPackage(): Map<String, ByteArray> = mapOf(
        "m.model3.json" to manifestJson().toByteArray(),
        "m.moc3" to ByteArray(64 * 1024) { (it * 31).toByte() },
        "t0.png" to ByteArray(64 * 1024) { (it * 17).toByte() },
    )

    private fun zip(entries: Map<String, ByteArray>, stored: Boolean = false): InputStream =
        ByteArrayInputStream(zipBytes(entries, stored))

    private fun zipBytes(entries: Map<String, ByteArray>, stored: Boolean = false): ByteArray =
        ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                entries.forEach { (name, content) ->
                    val entry = ZipEntry(name)
                    if (stored) {
                        entry.method = ZipEntry.STORED
                        entry.size = content.size.toLong()
                        entry.compressedSize = content.size.toLong()
                        entry.crc = java.util.zip.CRC32().apply { update(content) }.value
                    }
                    zip.putNextEntry(entry)
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private fun deleteNoFollow(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) file.listFiles()?.forEach(::deleteNoFollow)
        Files.deleteIfExists(path)
    }

    private class FailingStream(bytes: ByteArray, private val failAfterBytes: Int) :
        FilterInputStream(ByteArrayInputStream(bytes)) {
        @Volatile var closed = false
        private var delivered = 0

        override fun read(): Int {
            if (delivered >= failAfterBytes) throw IOException("simulated provider failure")
            return super.read().also { if (it >= 0) delivered++ }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (delivered >= failAfterBytes) throw IOException("simulated provider failure")
            val allowed = minOf(length, failAfterBytes - delivered)
            return super.read(buffer, offset, allowed).also { if (it > 0) delivered += it }
        }

        override fun close() {
            closed = true
            super.close()
        }
    }

    /** Serves bytes, then parks the reader once [blockAfterBytes] have been delivered. */
    private class BlockingStream(bytes: ByteArray, private val blockAfterBytes: Int) :
        FilterInputStream(ByteArrayInputStream(bytes)) {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var closed = false
        private var delivered = 0
        private var parked = false

        override fun read(): Int {
            parkIfNeeded()
            return super.read().also { if (it >= 0) delivered++ }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            parkIfNeeded()
            val allowed = if (parked) length else minOf(length, maxOf(1, blockAfterBytes - delivered))
            return super.read(buffer, offset, allowed).also { if (it > 0) delivered += it }
        }

        private fun parkIfNeeded() {
            if (!parked && delivered >= blockAfterBytes) {
                parked = true
                reached.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
        }

        override fun close() {
            closed = true
            super.close()
        }
    }

    private companion object {
        val EMPTY_ZIP = byteArrayOf(0x50, 0x4B, 0x05, 0x06) + ByteArray(18)
    }
}
