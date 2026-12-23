package dev.lumia.lumichan.avatar

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class LumiAvatarStartupRecoveryTest {
    private lateinit var packages: File
    private lateinit var executor: ExecutorService
    private lateinit var scope: CoroutineScope
    private val diagnostics = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        packages = Files.createTempDirectory("lumi-avatar-recovery-").toFile()
        executor = Executors.newFixedThreadPool(2, ThreadFactory { r -> Thread(r, "avatar-io-test").apply { isDaemon = true } })
        scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    }

    @After
    fun tearDown() {
        scope.cancel()
        executor.shutdownNow()
        deleteNoFollow(packages)
    }

    private fun recovery(
        purge: (File) -> Int = { LumiAvatarPackageImporter.purgeInterruptedImports(it) },
    ) = LumiAvatarStartupRecovery(
        packagesDirectory = packages,
        scope = scope,
        ioDispatcher = executor.asCoroutineDispatcher(),
        purge = purge,
        onDiagnostic = { diagnostics += it },
    )

    @Test
    fun removesInterruptedStagingButKeepsCommittedPackages() {
        val orphan = File(packages, ".dead-import.importing").apply { mkdir() }
        File(orphan, "partial.bin").writeBytes(byteArrayOf(1, 2, 3))
        File(orphan, "sub").mkdir()
        val committed = File(packages, "good-package").apply { mkdir() }
        File(committed, "m.model3.json").writeText("{}")
        val unrelated = File(packages, ".something-else").apply { mkdir() }

        runBlocking { recovery().awaitCompleted() }

        assertFalse("orphaned staging must be removed", orphan.exists())
        assertTrue("a committed package must never be removed", File(committed, "m.model3.json").isFile)
        assertTrue("directories that are not importer staging must be left alone", unrelated.isDirectory)
        assertTrue("removal should be reported by count only, got $diagnostics", "avatar_staging_purged:1" in diagnostics)
    }

    @Test
    fun cleanupIsIdempotentAcrossRepeatedRuns() {
        File(packages, ".a.importing").mkdir()
        File(packages, ".b.importing").mkdir()
        File(packages, "keep").mkdir()

        val first = LumiAvatarPackageImporter.purgeInterruptedImports(packages)
        val second = LumiAvatarPackageImporter.purgeInterruptedImports(packages)
        val third = LumiAvatarPackageImporter.purgeInterruptedImports(packages)

        assertEquals("first run removes both orphans", 2, first)
        assertEquals("second run finds nothing", 0, second)
        assertEquals("third run finds nothing", 0, third)
        assertTrue("committed package survives every run", File(packages, "keep").isDirectory)
    }

    @Test
    fun startedOnceNoMatterHowOftenItIsRequested() {
        val calls = AtomicInteger()
        val recovery = recovery(purge = { calls.incrementAndGet(); 0 })

        val first = recovery.ensureStarted()
        val second = recovery.ensureStarted()
        runBlocking {
            recovery.awaitCompleted()
            recovery.awaitCompleted()
        }

        assertSame("repeated calls must return the same job", first, second)
        assertEquals("purge must run exactly once per instance", 1, calls.get())
    }

    @Test
    fun doesNotBlockTheCallerAndRunsOnTheIoDispatcher() {
        val release = CountDownLatch(1)
        val purgeThread = AtomicReference<String>()
        val recovery = recovery(purge = {
            purgeThread.set(Thread.currentThread().name)
            release.await(20, TimeUnit.SECONDS)
            0
        })

        val startedAt = System.nanoTime()
        val job = recovery.ensureStarted()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertTrue("ensureStarted must return immediately even though cleanup is blocked (took ${elapsedMs}ms)", elapsedMs < 1_000)
        assertFalse("cleanup is still running", job.isCompleted)
        release.countDown()
        runBlocking { withTimeout(10_000) { job.join() } }
        // With assertions enabled (as under Gradle) kotlinx.coroutines appends " @coroutine#N" to the
        // thread name, so compare the prefix, never the whole name.
        assertTrue(
            "cleanup must run on the I/O dispatcher's thread, but ran on '${purgeThread.get()}'",
            purgeThread.get().startsWith("avatar-io-test"),
        )
        assertNotEquals(
            "cleanup must not run on the caller's thread",
            Thread.currentThread().name,
            purgeThread.get().substringBefore(" @coroutine"),
        )
    }

    @Test
    fun failingCleanupIsLoggedWithoutDetailsAndDoesNotPropagate() {
        val recovery = recovery(purge = { throw IOException("/data/user/0/dev.lumia.lumichan/files/avatar secret") })

        runBlocking { withTimeout(10_000) { recovery.awaitCompleted() } }

        assertTrue("failure must be logged as a fixed event, got $diagnostics", "avatar_staging_purge_failed" in diagnostics)
        assertFalse(
            "no path or exception text may be logged, got $diagnostics",
            diagnostics.any { it.contains("/data") || it.contains("secret") },
        )
        assertTrue("the job still completes normally so imports are not blocked forever", recovery.ensureStarted().isCompleted)
    }

    @Test
    fun missingPackagesDirectoryIsHarmless() {
        val missing = File(packages, "never-created")

        assertEquals(0, LumiAvatarPackageImporter.purgeInterruptedImports(missing))
        assertFalse("purge must not create the directory", missing.exists())
    }

    @Test
    fun doesNotFollowASymlinkedStagingDirectory() {
        val outside = File(packages, "outside").apply { mkdir() }
        val precious = File(outside, "precious.txt").apply { writeText("keep me") }
        val sandbox = File(packages, "sandbox").apply { mkdir() }
        val link = File(sandbox, ".evil.importing").toPath()
        val supported = try {
            Files.createSymbolicLink(link, outside.toPath())
            true
        } catch (_: UnsupportedOperationException) {
            false
        } catch (_: IOException) {
            false
        }
        assumeTrue("symbolic links are not supported in this environment", supported)

        LumiAvatarPackageImporter.purgeInterruptedImports(sandbox)

        assertTrue("the link target must never be deleted", precious.isFile)
        assertEquals("keep me", precious.readText())
    }

    @Test
    fun recoversCrashedStagingThenAllowsFreshImportWhileKeepingCommittedPackages() {
        // Simulates a process killed after extraction created a staging directory but before
        // cleanup could run. The next process runs startup recovery, then a fresh import.
        val orphan = File(packages, ".crashed.importing").apply { mkdirs() }
        File(orphan, "partial.bin").writeBytes(byteArrayOf(1, 2, 3))
        val committed = File(packages, "existing-package").apply { mkdirs() }
        File(committed, "m.model3.json").writeText("{}")
        val recovery = recovery()

        recovery.ensureStarted()
        val controller = LumiAvatarImportController(
            scope = scope,
            ioDispatcher = executor.asCoroutineDispatcher(),
            packagesDirectory = packages,
            awaitRecovery = recovery::awaitCompleted,
            newPackageId = { "fresh-import" },
        )
        assertTrue(controller.requestPick())
        controller.onPicked { ByteArrayInputStream(validZipBytes()) }
        val state = runBlocking {
            withTimeout(15_000) {
                controller.state.first {
                    it.phase == LumiAvatarImportPhase.SUCCESS || it.phase == LumiAvatarImportPhase.ERROR
                }
            }
        }

        assertEquals("fresh import after recovery should succeed", LumiAvatarImportPhase.SUCCESS, state.phase)
        assertFalse("crashed staging must be purged", orphan.exists())
        assertTrue("committed package must survive recovery", File(committed, "m.model3.json").isFile)
        assertTrue("fresh package must be committed", File(packages, "fresh-import/m.model3.json").isFile)
        assertTrue(
            "no staging directory may remain",
            packages.list()!!.none { it.endsWith(".importing") },
        )
    }

    @Test
    fun importerWaitsForRecoveryBeforeStartingToRead() {
        // Contract with the controller: it awaits recovery, so purge finishes before any import
        // creates a staging directory of its own.
        val purgeEntered = CountDownLatch(1)
        val releasePurge = CountDownLatch(1)
        val order = CopyOnWriteArrayList<String>()
        val recovery = recovery(purge = {
            order += "purge-start"
            purgeEntered.countDown()
            releasePurge.await(20, TimeUnit.SECONDS)
            order += "purge-end"
            0
        })
        val controller = LumiAvatarImportController(
            scope = scope,
            ioDispatcher = executor.asCoroutineDispatcher(),
            packagesDirectory = packages,
            awaitRecovery = recovery::awaitCompleted,
            importer = { stream, dir, id, limits ->
                order += "import"
                LumiAvatarPackageImporter.importZip(stream, dir, id, limits)
            },
        )
        recovery.ensureStarted()
        assertTrue(purgeEntered.await(10, TimeUnit.SECONDS))

        assertTrue(controller.requestPick())
        controller.onPicked { java.io.ByteArrayInputStream(ByteArray(0)) }
        Thread.sleep(300)
        assertEquals("import must not start while purge is running, got $order", listOf("purge-start"), order.toList())

        releasePurge.countDown()
        runBlocking {
            withTimeout(15_000) {
                controller.state.first {
                    it.phase == LumiAvatarImportPhase.ERROR || it.phase == LumiAvatarImportPhase.SUCCESS
                }
            }
        }
        assertEquals(
            "purge must fully finish before the import touches anything",
            listOf("purge-start", "purge-end", "import"),
            order.toList(),
        )
    }

    private fun validZipBytes(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            put(
                "m.model3.json",
                """{"Version":3,"FileReferences":{"Moc":"m.moc3","Textures":["t0.png"]}}""".toByteArray(),
            )
            put("m.moc3", byteArrayOf(1, 2, 3))
            put("t0.png", byteArrayOf(4, 5))
        }
    }.toByteArray()

    private fun deleteNoFollow(file: File) {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) file.listFiles()?.forEach(::deleteNoFollow)
        Files.deleteIfExists(path)
    }
}
