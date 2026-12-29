package dev.lumia.lumichan

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Opt-in daily morning notification. Off by default; the time is a minute of the local day. */
data class MorningSummaryPrefs(
    val enabled: Boolean = false,
    val minuteOfDay: Int = DEFAULT_MINUTE,
) {
    fun normalized(): MorningSummaryPrefs = copy(minuteOfDay = minuteOfDay.coerceIn(0, 24 * 60 - 1))

    companion object {
        const val DEFAULT_MINUTE = 7 * 60
        val PRESET_MINUTES = listOf(6 * 60, 7 * 60, 8 * 60, 9 * 60)

        fun formatMinute(minuteOfDay: Int): String = "%02d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)
    }
}

internal class LumiMorningStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("lumi_morning", Context.MODE_PRIVATE)

    fun load(): MorningSummaryPrefs = MorningSummaryPrefs(
        enabled = preferences.getBoolean(KEY_ENABLED, false),
        minuteOfDay = preferences.getInt(KEY_MINUTE, MorningSummaryPrefs.DEFAULT_MINUTE),
    ).normalized()

    fun save(prefs: MorningSummaryPrefs) {
        val safe = prefs.normalized()
        check(
            preferences.edit().putBoolean(KEY_ENABLED, safe.enabled).putInt(KEY_MINUTE, safe.minuteOfDay).commit(),
        ) { "Pengaturan ringkasan pagi tidak dapat disimpan." }
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_MINUTE = "minute"
    }
}

internal object LumiMorningScheduler {
    const val ACTION = "dev.lumia.lumichan.action.MORNING_SUMMARY"
    private const val REQUEST_CODE = 7001

    /** First occurrence of [minuteOfDay] strictly after [afterMillis] in [zone] (DST-safe: uses wall-clock dates). */
    fun nextTriggerMillis(afterMillis: Long, minuteOfDay: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
        val minute = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        val time = LocalTime.of(minute / 60, minute % 60)
        val after = Instant.ofEpochMilli(afterMillis)
        val date = after.atZone(zone).toLocalDate()
        var candidate = ZonedDateTime.of(date, time, zone)
        if (!candidate.toInstant().isAfter(after)) candidate = ZonedDateTime.of(date.plusDays(1), time, zone)
        return candidate.toInstant().toEpochMilli()
    }

    fun schedule(context: Context, prefs: MorningSummaryPrefs, afterMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = pendingIntent(appContext, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        if (!prefs.enabled) {
            cancel(appContext)
            return
        }
        val triggerAt = nextTriggerMillis(afterMillis, prefs.minuteOfDay)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        try {
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = pendingIntent(appContext, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    fun rescheduleStored(context: Context) {
        schedule(context, LumiMorningStore(context).load())
    }

    private fun pendingIntent(context: Context, flags: Int): PendingIntent? {
        val intent = Intent(context, LumiMorningReceiver::class.java).setAction(ACTION)
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }
}

/** Builds today's summary from stored reminders/notes at delivery time, posts it, then arms tomorrow. */
class LumiMorningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LumiMorningScheduler.ACTION) return
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val prefs = runCatching { LumiMorningStore(appContext).load() }.getOrNull() ?: return
        if (!prefs.enabled) return
        try {
            val reminders = runCatching { LumiReminderStore(appContext).loadAll() }.getOrNull()
            val noteCount = runCatching { LumiNoteStore(appContext).loadAll().size }.getOrDefault(0)
            val body = if (reminders == null) {
                "Aku belum bisa membaca daftar pengingatmu pagi ini. Buka aplikasi untuk melihat agendamu ya~"
            } else {
                LumiDailySummary.build(reminders, noteCount, now)
            }
            val dayKey = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            LumiNotificationHelper.showInitiative(appContext, "morning-$dayKey", "Selamat pagi ♡", body, maxBodyLength = 600)
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Morning summary failed", error = e)
        } finally {
            // Re-arm from a minute later so an alarm delivered a hair early cannot fire twice.
            runCatching { LumiMorningScheduler.schedule(appContext, prefs, now + 60_000L) }
                .onFailure { LumiDiagnostics.record(appContext, "Morning summary re-arm failed", error = it) }
        }
    }
}

/** Short "welcome back" line that remembers how the previous chat ended. Pure, so it is unit-testable. */
internal object LumiContinuity {
    const val MIN_GAP_MILLIS = 3L * 60 * 60 * 1000
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    const val ID_PREFIX = "continuity-"

    fun greeting(
        lastUserText: String?,
        lastChatAtMillis: Long,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String? {
        val text = lastUserText?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (text.isEmpty() || lastChatAtMillis <= 0L) return null
        val gap = nowMillis - lastChatAtMillis
        if (gap < MIN_GAP_MILLIS) return null
        if (LumiBehaviorEngine.soundsDistressed(text)) {
            return "Terakhir kali kamu kedengarannya lagi berat. Sekarang gimana perasaanmu? " +
                "Aku di sini kalau mau cerita 🌙"
        }
        if (LumiBehaviorEngine.isLateNight(lastChatAtMillis, zone)) {
            return "Kemarin kamu ngobrol sampai larut malam. Semoga sempat istirahat ya. Hari ini gimana? 💕"
        }
        val whenLabel = when {
            gap >= 3 * DAY_MILLIS -> "Sudah beberapa hari ya! Terakhir"
            gap >= DAY_MILLIS -> "Kemarin"
            else -> "Tadi"
        }
        val isCommand = LumiCommandParser.parse(text, lastChatAtMillis, zone) != null
        return if (isCommand || text.length < 8) {
            "Selamat datang kembali! Gimana harimu sejak terakhir kita ngobrol? ♡"
        } else {
            val topic = if (text.length > 60) text.take(60).trimEnd() + "…" else text
            "$whenLabel kita sempat bahas \"$topic\". Mau lanjut, atau ada cerita baru? ♡"
        }
    }
}
