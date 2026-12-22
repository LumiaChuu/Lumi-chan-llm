package dev.lumia.lumichan.avatar

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Removes staging directories left behind by an avatar import that was killed mid-flight.
 *
 * - Runs on [ioDispatcher], so it never blocks startup UI.
 * - [ensureStarted] is idempotent: every call returns the same job, so the cleanup runs
 *   at most once per instance. Share one instance per process (see the Android holder)
 *   so it can never race an import started later in the same process.
 * - A failing cleanup is logged as a fixed event name only (no path, no exception text)
 *   and never propagates: the app must start regardless.
 * - What gets deleted is decided entirely by [LumiAvatarPackageImporter.purgeInterruptedImports]:
 *   only directories matching the importer's own staging pattern, never through symlinks,
 *   never a committed package.
 */
class LumiAvatarStartupRecovery(
    private val packagesDirectory: File,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val purge: (File) -> Int = { LumiAvatarPackageImporter.purgeInterruptedImports(it) },
    private val onDiagnostic: (String) -> Unit = {},
) {
    private val lock = Any()
    private var job: Job? = null

    /** Starts the cleanup the first time it is called; later calls return the same job. */
    fun ensureStarted(): Job = synchronized(lock) {
        job ?: scope.launch { runPurge() }.also { job = it }
    }

    /** Suspends until the cleanup has finished (starting it if needed). */
    suspend fun awaitCompleted() {
        ensureStarted().join()
    }

    private suspend fun runPurge() {
        try {
            val removed = withContext(ioDispatcher) { purge(packagesDirectory) }
            if (removed > 0) onDiagnostic("avatar_staging_purged:$removed")
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            onDiagnostic("avatar_staging_purge_failed")
        }
    }
}
