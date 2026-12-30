package dev.lumia.lumichan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.provider.CalendarContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Opt-in switches for what Lumi may notice about the phone. Everything defaults to off. */
internal data class AwarenessPrefs(
    val battery: Boolean = false,
    val calendar: Boolean = false,
    val weather: Boolean = false,
)

internal object LumiAwarenessStore {
    private const val PREFS = "lumi_awareness"

    fun load(context: Context): AwarenessPrefs = runCatching {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        AwarenessPrefs(p.getBoolean("battery", false), p.getBoolean("calendar", false), p.getBoolean("weather", false))
    }.getOrDefault(AwarenessPrefs())

    fun save(context: Context, prefs: AwarenessPrefs) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("battery", prefs.battery)
                .putBoolean("calendar", prefs.calendar)
                .putBoolean("weather", prefs.weather)
                .apply()
        }
    }
}

/** Pure text rules; every function returns a short Indonesian hint for the prompt, or null when there is nothing to say. */
internal object LumiBatteryHint {
    const val LOW_PERCENT = 20

    fun hint(percent: Int, charging: Boolean): String? = when {
        percent !in 0..100 -> null
        charging -> null
        percent <= 10 -> "Baterai HP pengguna tinggal $percent% dan tidak diisi daya; ingatkan dengan lembut untuk mengisi daya."
        percent <= LOW_PERCENT -> "Baterai HP pengguna $percent%; boleh menyinggung singkat soal mengisi daya."
        else -> null
    }
}

internal object LumiWeatherHint {
    data class Info(val temperatureC: Double, val code: Int, val precipitationMm: Double)

    fun parse(json: String): Info? = try {
        val cur = JSONObject(json).getJSONObject("current")
        Info(cur.getDouble("temperature_2m"), cur.getInt("weather_code"), cur.optDouble("precipitation", 0.0))
    } catch (e: Exception) {
        null
    }

    fun describe(code: Int): String = when (code) {
        0 -> "cerah"
        1, 2, 3 -> "berawan"
        45, 48 -> "berkabut"
        in 51..57 -> "gerimis"
        in 61..67, in 80..82 -> "hujan"
        in 71..77 -> "bersalju"
        in 95..99 -> "badai petir"
        else -> "tidak menentu"
    }

    fun isWet(info: Info): Boolean = info.code in 51..67 || info.code in 80..99 || info.precipitationMm > 0.2

    fun hint(info: Info): String {
        val t = String.format(Locale.US, "%.0f", info.temperatureC)
        val tail = if (isWet(info)) " Boleh mengingatkan membawa payung." else ""
        return "Cuaca di sekitar pengguna sekarang ${describe(info.code)}, sekitar $t°C.$tail"
    }

    /** Coordinates are rounded to 0.1° (~11 km) before leaving the phone. */
    fun roundCoord(value: Double): Double = Math.round(value * 10.0) / 10.0
}

internal object LumiCalendarHint {
    data class Event(val title: String, val startMillis: Long, val allDay: Boolean)

    private fun clean(title: String) = title.replace(Regex("[\\r\\n\\u0000-\\u001f]+"), " ")
        .replace("<", "‹").replace(">", "›").trim().take(60)

    fun hint(events: List<Event>, zone: ZoneId): String? {
        val items = events.filter { clean(it.title).isNotEmpty() }.take(3)
        if (items.isEmpty()) return null
        val list = items.joinToString("; ") { e ->
            val time = if (e.allDay) "seharian" else Instant.ofEpochMilli(e.startMillis).atZone(zone).toLocalTime().let {
                "%02d:%02d".format(it.hour, it.minute)
            }
            "${clean(e.title)} ($time)"
        }
        return "Agenda kalender pengguna yang tersisa hari ini: $list. Sebut hanya bila relevan, jangan membacakan semuanya."
    }
}

/** Remembers on how many recent days the user chatted very late, so Lumi can be gently caring. */
internal object LumiHabits {
    const val WINDOW_DAYS = 7
    const val NIGHT_OWL_THRESHOLD = 3

    fun record(days: Set<String>, dayKey: String, windowKeys: List<String>): Set<String> =
        (days + dayKey).filter { it in windowKeys }.toSet()

    fun isNightOwl(days: Set<String>, windowKeys: List<String>): Boolean =
        days.count { it in windowKeys } >= NIGHT_OWL_THRESHOLD

    fun windowKeys(nowMillis: Long, zone: ZoneId): List<String> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return (0 until WINDOW_DAYS).map {
            val d = today.minusDays(it.toLong())
            "%04d%02d%02d".format(d.year, d.monthValue, d.dayOfMonth)
        }
    }

    fun hint(): String =
        "Pengguna sering begadang beberapa hari terakhir; di malam hari bantu ia beristirahat dengan lembut, tanpa menggurui."

    private const val PREFS = "lumi_habits"

    fun recordNow(context: Context, nowMillis: Long, zone: ZoneId): Boolean = runCatching {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = windowKeys(nowMillis, zone)
        val saved = p.getStringSet("late", emptySet()).orEmpty()
        val days = if (LumiBehaviorEngine.isLateNight(nowMillis, zone)) record(saved, keys.first(), keys) else saved.filter { it in keys }.toSet()
        p.edit().putStringSet("late", days).apply()
        isNightOwl(days, keys)
    }.getOrDefault(false)
}

/** Reads the allowed sources and builds one `<device_context>` block (or null). Runs on the IO dispatcher. */
internal object LumiAwarenessProvider {
    private const val WEATHER_TTL_MS = 30 * 60 * 1000L
    @Volatile private var cachedWeather: Pair<Long, String>? = null

    fun hasPermission(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    suspend fun build(context: Context, prefs: AwarenessPrefs, nowMillis: Long, zone: ZoneId, nightOwl: Boolean): String? =
        withContext(Dispatchers.IO) {
            val hints = mutableListOf<String>()
            if (prefs.battery) batteryHint(context)?.let(hints::add)
            if (prefs.calendar) calendarHint(context, nowMillis, zone)?.let(hints::add)
            if (prefs.weather) weatherHint(context, nowMillis)?.let(hints::add)
            if (nightOwl && LumiBehaviorEngine.isLateNight(nowMillis, zone)) hints.add(LumiHabits.hint())
            if (hints.isEmpty()) null else "<device_context>\n" + hints.joinToString("\n") + "\n</device_context>"
        }

    private fun batteryHint(context: Context): String? = runCatching {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (level < 0 || scale <= 0) null else LumiBatteryHint.hint(level * 100 / scale, charging)
    }.getOrNull()

    private fun calendarHint(context: Context, nowMillis: Long, zone: ZoneId): String? = runCatching {
        if (!hasPermission(context, Manifest.permission.READ_CALENDAR)) return null
        val endOfDay = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, nowMillis)
            android.content.ContentUris.appendId(it, endOfDay)
        }.build()
        val events = mutableListOf<LumiCalendarHint.Event>()
        context.contentResolver.query(
            uri,
            arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
            null,
            null,
            CalendarContract.Instances.BEGIN + " ASC",
        )?.use { c ->
            while (c.moveToNext() && events.size < 5) {
                events += LumiCalendarHint.Event(c.getString(0).orEmpty(), c.getLong(1), c.getInt(2) == 1)
            }
        }
        LumiCalendarHint.hint(events, zone)
    }.getOrNull()

    private suspend fun weatherHint(context: Context, nowMillis: Long): String? {
        cachedWeather?.let { (at, text) -> if (nowMillis - at < WEATHER_TTL_MS) return text }
        if (!hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val loc = runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        }.getOrNull() ?: return null
        val lat = LumiWeatherHint.roundCoord(loc.latitude)
        val lon = LumiWeatherHint.roundCoord(loc.longitude)
        val body = withTimeoutOrNull(5_000) {
            runCatching {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,precipitation,weather_code",
                )
                val conn = url.openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 4_000
                    conn.readTimeout = 4_000
                    if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        } ?: return null
        val text = LumiWeatherHint.parse(body)?.let(LumiWeatherHint::hint) ?: return null
        cachedWeather = nowMillis to text
        return text
    }
}

/** Pure helpers for the "fokus bareng Lumi" timer. */
internal object LumiFocus {
    val PRESET_MINUTES = listOf(15, 25, 45)

    fun format(remainingSeconds: Int): String {
        val s = remainingSeconds.coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }

    fun startMessage(minutes: Int) = "Oke, fokus $minutes menit bareng Lumi! Aku temani, semangat ya ♡"

    fun doneMessage(minutes: Int) = "Selesai! $minutes menit fokus, kamu hebat banget ✨ Istirahat sebentar, minum dulu ya~"

    fun stoppedMessage() = "Sesi fokus dihentikan. Nggak apa-apa, kita coba lagi nanti ya~"
}
