package dev.lumia.lumichan

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Stores privacy-conscious diagnostics in app-private storage.
 *
 * Chat messages and prompts are deliberately never accepted by this API.
 */
internal object LumiDiagnostics {
    private const val DIRECTORY_NAME = "diagnostics"
    private const val FILE_NAME = "lumi-debug.log"
    private const val MAX_LOG_BYTES = 512L * 1024L
    private val lock = Any()

    fun record(
        context: Context,
        event: String,
        error: Throwable? = null,
        modelFile: File? = null
    ) {
        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    file.delete()
                }

                FileOutputStream(file, true).bufferedWriter().use { writer ->
                    val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val memoryInfo = ActivityManager.MemoryInfo().also(memory::getMemoryInfo)

                    writer.appendLine("----- ${Instant.now()} -----")
                    writer.appendLine("event=$event")
                    writer.appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
                    writer.appendLine("android_sdk=${Build.VERSION.SDK_INT}")
                    writer.appendLine("app_id=${context.packageName}")
                    writer.appendLine("available_memory_bytes=${memoryInfo.availMem}")
                    writer.appendLine("low_memory=${memoryInfo.lowMemory}")
                    modelFile?.let {
                        writer.appendLine("model_name=${it.name}")
                        writer.appendLine("model_size_bytes=${it.takeIf(File::exists)?.length() ?: -1L}")
                    }
                    error?.let {
                        writer.appendLine("error_type=${it.javaClass.name}")
                        writer.appendLine("error_message=${sanitize(it.message.orEmpty())}")
                        writer.appendLine("stack_trace:")
                        writer.appendLine(sanitize(it.stackTraceToString()))
                    }
                    writer.appendLine()
                }
            }
        }
    }

    fun export(context: Context, destination: Uri) {
        synchronized(lock) {
            val appLog = logFile(context)
            val nativeLog = File(File(context.filesDir, DIRECTORY_NAME), "llama-native.log")
            context.contentResolver.openOutputStream(destination)?.bufferedWriter()?.use { writer ->
                if (appLog.exists()) {
                    writer.appendLine("===== App diagnostics =====")
                    appLog.bufferedReader().use { it.copyTo(writer) }
                } else {
                    writer.appendLine("No app-side diagnostic events have been recorded yet.")
                }
                writer.appendLine()
                writer.appendLine("===== llama.cpp model-load diagnostics =====")
                if (nativeLog.exists()) {
                    nativeLog.bufferedReader().use { it.copyTo(writer) }
                } else {
                    writer.appendLine("No native model-load diagnostics have been recorded yet.")
                }
                writer.appendLine()
                writer.appendLine("Native logs are captured only during model loading; inference prompts are not included.")
            } ?: error("Tidak dapat membuka tujuan ekspor.")
        }
    }

    private fun logFile(context: Context) =
        File(File(context.filesDir, DIRECTORY_NAME), FILE_NAME)

    private fun sanitize(value: String): String =
        value.replace(Regex("/(?:data|storage|sdcard)/[^\\s:]+"), "<local-path>")
            .replace(Regex("[\\r\\n]+"), " ")
}


@Composable
internal fun DebugLogExportButton(context: Context, scope: CoroutineScope) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { destination ->
        if (destination != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        LumiDiagnostics.export(context, destination)
                    }
                }.onSuccess {
                    LumiDiagnostics.record(context, "Diagnostic log exported")
                }.onFailure {
                    LumiDiagnostics.record(context, "Diagnostic log export failed", it)
                }
            }
        }
    }

    TextButton(onClick = { launcher.launch("lumi-debug-log.txt") }) {
        Text("Export Logs")
    }
}
