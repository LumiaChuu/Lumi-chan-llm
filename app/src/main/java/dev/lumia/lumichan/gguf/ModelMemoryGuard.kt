package dev.lumia.lumichan.gguf

import java.util.Locale

/**
 * Prevents the native runtime from being asked to load a GGUF that cannot fit
 * safely in the device's RAM.
 *
 * The patched Android llama.cpp binding mmaps weights and uses a Q8_0 KV cache,
 * so its anonymous overhead is small, but the working set still needs to hold
 * the model weights plus context buffers. Loading a 7B Q4 model (4+ GB) on an
 * 8 GB phone with little free RAM risks a native abort / Low Memory Killer
 * force close. Rejecting the load with a clear message keeps the previous
 * model and chat intact instead.
 */
object ModelMemoryGuard {
    private const val MAX_MODEL_PERCENT_OF_TOTAL_RAM = 45L
    private const val PERCENT_DENOMINATOR = 100L
    const val MIN_AVAILABLE_RAM_BYTES = 900L * 1024L * 1024L

    /**
     * Returns a user-facing reason when [modelSizeBytes] must not be loaded, or
     * null when it may proceed. Sizes are compared against [totalRamBytes] and
     * [availableRamBytes] from Android's [android.app.ActivityManager.MemoryInfo].
     */
    fun rejectReason(
        modelSizeBytes: Long,
        totalRamBytes: Long,
        availableRamBytes: Long,
    ): String? {
        if (modelSizeBytes <= 0L) return null
        if (totalRamBytes > 0L) {
            val maxModelBytes = totalRamBytes * MAX_MODEL_PERCENT_OF_TOTAL_RAM / PERCENT_DENOMINATOR
            if (modelSizeBytes > maxModelBytes) {
                return "Model ${formatBytes(modelSizeBytes)} terlalu besar untuk RAM " +
                    "${formatBytes(totalRamBytes)}. Gunakan model GGUF 1.5B–3B Q4 atau beralih ke Cloud API."
            }
        }
        if (availableRamBytes in 1 until MIN_AVAILABLE_RAM_BYTES) {
            return "RAM tersedia hanya ${formatBytes(availableRamBytes)}. " +
                "Tutup aplikasi lain untuk membebaskan memori, lalu coba lagi."
        }
        return null
    }

    internal fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}
