package dev.lumia.lumichan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Checks the public GitHub Releases page for a newer Lumi-chan APK. Never downloads or installs anything. */
internal object LumiUpdateChecker {
    const val LATEST_URL = "https://api.github.com/repos/LumiaChuu/Lumi-chan-llm/releases/latest"

    sealed interface Result {
        data class UpToDate(val version: String) : Result
        data class Available(val version: String, val pageUrl: String) : Result
        data class Failed(val message: String) : Result
    }

    /** Numeric dotted compare; "v0.13.0" and "0.13.0" are equivalent. Non-numeric parts count as 0. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.', '-')
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    fun parse(json: String, currentVersion: String): Result = try {
        val obj = JSONObject(json)
        val tag = obj.getString("tag_name")
        val url = obj.optString("html_url", "")
        if (compareVersions(tag, currentVersion) > 0 && url.startsWith("https://github.com/")) {
            Result.Available(tag.removePrefix("v"), url)
        } else {
            Result.UpToDate(currentVersion)
        }
    } catch (e: Exception) {
        Result.Failed("Balasan GitHub tidak dikenali.")
    }

    suspend fun check(currentVersion: String): Result = withContext(Dispatchers.IO) {
        try {
            withTimeout(15_000) {
                val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 10_000
                    conn.setRequestProperty("Accept", "application/vnd.github+json")
                    when (val code = conn.responseCode) {
                        200 -> parse(conn.inputStream.bufferedReader().use { it.readText() }, currentVersion)
                        404 -> Result.Failed("Rilis tidak ditemukan (repo privat atau belum ada rilis).")
                        else -> Result.Failed("GitHub membalas HTTP $code.")
                    }
                } finally {
                    conn.disconnect()
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed("Tidak bisa menghubungi GitHub.")
        }
    }
}

/** One tiny real request to verify a typed cloud profile (key, base URL, model) before saving. */
internal object CloudConnectionTester {
    sealed interface Result {
        data object Ok : Result
        data class Failed(val message: String) : Result
    }

    suspend fun test(config: CloudApiConfig): Result = try {
        val cfg = config.normalized().copy(fallbackModel = "")
        cfg.validate()
        withTimeout(25_000) {
            val first = CloudLlmEngine(cfg, "Balas satu kata.").generate("Halo", 8).firstOrNull()
            if (first != null) Result.Ok else Result.Failed("Model tidak mengirim balasan.")
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.Failed(e.message?.take(160) ?: "Gagal terhubung.")
    }
}
