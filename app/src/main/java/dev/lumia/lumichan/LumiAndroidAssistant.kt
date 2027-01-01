package dev.lumia.lumichan

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class LumiActionResult(val message: String, val ok: Boolean)

/**
 * Executes user-approved Android utilities by launching standard intents.
 * Nothing dangerous happens silently: calls open the dialer, SMS opens a draft
 * composer, and alarms/timers use the system clock app.
 */
internal class LumiAndroidAssistant(private val context: Context) {
    private val appContext = context.applicationContext

    fun execute(command: LumiCommand): LumiActionResult? = when (command) {
        is LumiCommand.OpenApp -> openApp(command.query)
        is LumiCommand.OpenUrl -> openUrl(command.url)
        is LumiCommand.WebSearch -> webSearch(command.query)
        is LumiCommand.MapSearch -> mapSearch(command.query, command.navigate)
        is LumiCommand.EmailDraft -> composeEmail(command.address, command.subject, command.body)
        is LumiCommand.SetAlarm -> setAlarm(command.triggerAtMillis, command.label)
        is LumiCommand.SetTimer -> setTimer(command.durationSeconds, command.label)
        is LumiCommand.SendSms -> composeSms(command.number, command.body)
        is LumiCommand.Dial -> openDialer(command.number)
        is LumiCommand.OpenSettings -> openSettings(command.target)
        else -> null
    }

    private fun openApp(query: String): LumiActionResult {
        val pm = appContext.packageManager
        val target = LumiAppCatalog.lookup(query)

        if (target != null) {
            for (packageName in target.packages) {
                val intent = runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull()
                if (intent != null) {
                    return launch(
                        intent = intent,
                        successMessage = "Siap! Aku buka ${target.labels.firstOrNull() ?: query} untukmu~ ✨",
                        failureMessage = "Aku menemukan aplikasinya, tapi belum bisa membukanya sekarang. Coba buka manual dulu ya~",
                    )
                }
            }
            for (label in target.labels) {
                findLauncherApp(label)?.let { app ->
                    return launchApp(app, target.labels.firstOrNull() ?: query)
                }
            }
        }

        findLauncherApp(query)?.let { app ->
            return launchApp(app, app.label)
        }
        return LumiActionResult(
            "Aku belum menemukan aplikasi \"$query\" di perangkat ini. Coba sebutkan nama aplikasinya lebih spesifik ya~ 🥺",
            false,
        )
    }

    private fun launchApp(app: LauncherApp, displayName: String): LumiActionResult {
        val pm = appContext.packageManager
        val intent = runCatching { pm.getLaunchIntentForPackage(app.packageName) }.getOrNull()
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(app.packageName, app.activityName)
            }
        return launch(
            intent = intent,
            successMessage = "Siap! Aku buka $displayName untukmu~ ✨",
            failureMessage = "Aku menemukan $displayName, tapi belum bisa membukanya sekarang. Coba buka manual dulu ya~",
        )
    }

    private fun findLauncherApp(query: String): LauncherApp? {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.length < 2) return null
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = runCatching {
            appContext.packageManager.queryIntentActivities(mainIntent, 0)
        }.getOrElse { return null }
        val apps = activities.mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            val pkg = activityInfo.packageName ?: return@mapNotNull null
            val name = activityInfo.name ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(appContext.packageManager).toString() }
                .getOrDefault("")
                .trim()
            if (label.isBlank()) null else LauncherApp(label, pkg, name)
        }.distinctBy { it.packageName }
        return apps.firstOrNull { it.label.lowercase(Locale.ROOT) == normalized }
            ?: apps.firstOrNull { it.label.lowercase(Locale.ROOT).startsWith(normalized) }
            ?: apps.firstOrNull {
                val label = it.label.lowercase(Locale.ROOT)
                label.contains(normalized) || normalized.contains(label)
            }
    }

    private fun openUrl(url: String): LumiActionResult {
        val safeUrl = LumiUrlPolicy.safeWebUrl(url)
            ?: return LumiActionResult(
                "Tautannya harus berupa alamat http:// atau https:// yang valid ya~",
                false,
            )
        val uri = runCatching { Uri.parse(safeUrl) }.getOrNull()
            ?: return LumiActionResult("Tautan itu tidak bisa aku buka.", false)
        return launch(
            Intent(Intent.ACTION_VIEW, uri),
            "Aku buka tautan itu di browser~ 🌐",
            "Tidak ada browser yang bisa membuka tautan itu.",
        )
    }

    private fun webSearch(query: String): LumiActionResult = launch(
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")),
        "Aku buka hasil pencarian \"$query\" di Google~ 🔎",
        "Tidak ada browser yang bisa membuka pencarian itu.",
    )

    private fun mapSearch(query: String, navigate: Boolean): LumiActionResult {
        val uri = if (navigate) {
            Uri.parse("google.navigation:q=${Uri.encode(query)}")
        } else {
            Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        }
        return launch(
            Intent(Intent.ACTION_VIEW, uri),
            if (navigate) "Aku buka navigasi menuju $query~ 🗺️" else "Aku cari lokasi $query di aplikasi peta~ 🗺️",
            "Tidak ada aplikasi peta yang bisa membuka lokasi itu.",
        )
    }

    private fun composeEmail(address: String, subject: String, body: String): LumiActionResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$address")).apply {
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        return launch(
            intent,
            "Draft email untuk $address sudah kubuka. Periksa isinya lalu tekan kirim~ ✉️",
            "Tidak ada aplikasi email yang bisa membuka draft itu.",
        )
    }

    private fun setAlarm(triggerAtMillis: Long, label: String?): LumiActionResult {
        val time = Instant.ofEpochMilli(triggerAtMillis).atZone(ZoneId.systemDefault())
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            label?.takeIf { it.isNotBlank() }?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        }
        val clock = time.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
        val detail = label?.takeIf { it.isNotBlank() }?.let { " untuk \"$it\"" }.orEmpty()
        return launch(
            intent,
            "Alarm jam $clock$detail sudah aku pasang~ ⏰",
            "Aplikasi jam di perangkat ini belum mendukung pemasangan alarm otomatis. Coba buka aplikasi Jam manual ya~",
        )
    }

    private fun setTimer(durationSeconds: Int, label: String?): LumiActionResult {
        if (durationSeconds <= 0) return LumiActionResult("Durasi timer harus lebih dari nol ya~", false)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, durationSeconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            label?.takeIf { it.isNotBlank() }?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        }
        val detail = label?.takeIf { it.isNotBlank() }?.let { " untuk \"$it\"" }.orEmpty()
        return launch(
            intent,
            "Timer ${formatDuration(durationSeconds)}$detail sudah berjalan~ ⏱️",
            "Aplikasi jam di perangkat ini belum mendukung pemasangan timer otomatis. Coba buka aplikasi Jam manual ya~",
        )
    }

    private fun composeSms(number: String, body: String): LumiActionResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
            putExtra("sms_body", body)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        return launch(
            intent,
            "Draft SMS ke $number sudah aku buka. Tinggal tekan kirim ya~ 💌",
            "Aplikasi pesan tidak ditemukan untuk membuka draft SMS.",
        )
    }

    private fun openDialer(number: String): LumiActionResult = launch(
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")),
        "Nomor $number sudah aku buka di dialer~ 📞",
        "Aplikasi telepon tidak ditemukan untuk membuka dialer.",
    )

    private fun openSettings(target: String): LumiActionResult {
        val (action, label) = when (target) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS to "Wi-Fi"
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth"
            "suara" -> Settings.ACTION_SOUND_SETTINGS to "suara"
            "layar" -> Settings.ACTION_DISPLAY_SETTINGS to "layar"
            "lokasi" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS to "lokasi"
            else -> Settings.ACTION_SETTINGS to "utama"
        }
        val result = launch(
            Intent(action),
            "Pengaturan $label sudah aku buka~ ⚙️",
            "Pengaturan $label tidak bisa dibuka di perangkat ini.",
        )
        if (result.ok || action == Settings.ACTION_SETTINGS) return result
        return launch(
            Intent(Settings.ACTION_SETTINGS),
            "Pengaturan $label tidak tersedia langsung, jadi aku buka pengaturan utama~ ⚙️",
            "Pengaturan perangkat tidak bisa dibuka.",
        )
    }

    private fun launch(intent: Intent, successMessage: String, failureMessage: String): LumiActionResult {
        return try {
            appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            LumiActionResult(successMessage, true)
        } catch (error: Exception) {
            LumiDiagnostics.record(appContext, "Android utility action failed", error = error)
            LumiActionResult(failureMessage, false)
        }
    }

    private fun formatDuration(seconds: Int): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return buildList {
            if (hours > 0) add("$hours jam")
            if (minutes > 0) add("$minutes menit")
            if (secs > 0) add("$secs detik")
        }.joinToString(" ").ifBlank { "$seconds detik" }
    }

    private data class LauncherApp(
        val label: String,
        val packageName: String,
        val activityName: String,
    )
}
