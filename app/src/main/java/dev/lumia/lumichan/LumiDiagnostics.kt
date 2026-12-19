package dev.lumia.lumichan

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant

/**
 * Privacy-conscious diagnostics stored in app-private storage.
 *
 * Recorded fields are limited to: timestamp, event name, device/build metadata,
 * app id, available memory, model file name/size, and exception type/message.
 * Chat messages, user prompts, and system prompts are never accepted by this API.
 *
 * The log is append-only, bounded to [MAX_LOG_BYTES], and only leaves the app when
 * the user explicitly exports it through Android's document picker.
 */
internal object LumiDiagnostics {
    private const val DIRECTORY_NAME = "diagnostics"
    private const val FILE_NAME = "lumi-debug.log"
    private const val MAX_LOG_BYTES = 512L * 1024L
    private const val MAX_EVENT_LENGTH = 300
    private const val MAX_MESSAGE_LENGTH = 300

    private val lock = Any()

    fun record(
        context: Context,
        event: String,
        error: Throwable? = null,
        modelFile: File? = null,
    ) {
        val appContext = context.applicationContext
        synchronized(lock) {
            runCatching {
                val file = logFile(appContext)
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    rotateLog(file)
                }

                FileOutputStream(file, true).bufferedWriter().use { writer ->
                    val activityManager =
                        appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    val memoryInfo = ActivityManager.MemoryInfo()
                    activityManager?.getMemoryInfo(memoryInfo)

                    writer.appendLine("----- ${Instant.now()} -----")
                    writer.appendLine("event=${sanitize(event, MAX_EVENT_LENGTH)}")
                    writer.appendLine("device=${sanitize("${Build.MANUFACTURER} ${Build.MODEL}")}")
                    writer.appendLine("android_sdk=${Build.VERSION.SDK_INT}")
                    writer.appendLine("app_id=${appContext.packageName}")
                    if (activityManager != null) {
                        writer.appendLine("available_memory_bytes=${memoryInfo.availMem}")
                        writer.appendLine("low_memory=${memoryInfo.lowMemory}")
                    }
                    modelFile?.let { model ->
                        writer.appendLine("model_name=${sanitize(model.name)}")
                        writer.appendLine("model_size_bytes=${model.takeIf(File::exists)?.length() ?: -1L}")
                    }
                    error?.let { failure ->
                        writer.appendLine("error_type=${failure.javaClass.name}")
                        writer.appendLine("error_message=${sanitize(failure.message.orEmpty())}")
                    }
                    writer.appendLine()
                }
            }
        }
    }

    fun export(context: Context, destination: Uri) {
        val appContext = context.applicationContext
        val file = logFile(appContext)
        if (!file.exists()) {
            throw IOException("Belum ada log diagnostik untuk diekspor.")
        }
        val output = appContext.contentResolver.openOutputStream(destination)
            ?: throw IOException("Tidak dapat menulis ke lokasi yang dipilih.")
        output.use { target ->
            file.inputStream().use { source ->
                source.copyTo(target)
            }
        }
    }

    /** Exports performance events recorded in the diagnostics log. */
    fun exportPerformance(context: Context, destination: Uri) {
        val appContext = context.applicationContext
        val file = logFile(appContext)
        if (!file.exists()) {
            throw IOException("Belum ada log diagnostik untuk diekspor.")
        }
        val filtered = filterPerformanceEntries(file.readText())
        if (filtered.isBlank()) {
            throw IOException("Belum ada metrik performa untuk diekspor.")
        }
        val output = appContext.contentResolver.openOutputStream(destination)
            ?: throw IOException("Tidak dapat menulis ke lokasi yang dipilih.")
        output.bufferedWriter().use { writer ->
            writer.write(filtered)
        }
    }

    internal fun filterPerformanceEntries(rawLog: String): String =
        rawLog.split(Regex("\\r?\\n\\r?\\n"))
            .filter { block ->
                block.lineSequence().any { it.startsWith("event=perf_local") || it.startsWith("event=perf_cloud") }
            }
            .joinToString("\n\n")
            .let { if (it.isNotEmpty()) "$it\n" else "" }

    private fun rotateLog(file: File) {
        val backup = File(file.parentFile, "$FILE_NAME.1")
        if (backup.exists()) backup.delete()
        if (!file.renameTo(backup)) {
            file.delete()
        }
    }

    fun logFile(context: Context): File =
        File(File(context.applicationContext.filesDir, DIRECTORY_NAME), FILE_NAME)

    internal fun sanitize(value: String, maxLength: Int = MAX_MESSAGE_LENGTH): String =
        value.replace('\n', ' ').replace('\r', ' ').trim().take(maxLength)
}
