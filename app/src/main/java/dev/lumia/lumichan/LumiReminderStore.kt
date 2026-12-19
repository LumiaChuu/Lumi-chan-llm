package dev.lumia.lumichan

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/** App-private persistence for Lumi's scheduled reminders. */
internal class LumiReminderStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadAll(): List<LumiReminder> {
        val raw = preferences.getString(KEY_REMINDERS, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id")
                    val message = item.optString("message").trim()
                    val triggerAt = item.optLong("triggerAt", 0L)
                    val createdAt = item.optLong("createdAt", 0L)
                    if (id.isNotBlank() && message.isNotBlank() && triggerAt > 0L) {
                        add(
                            LumiReminder(
                                id = id,
                                message = message.take(MAX_MESSAGE_CHARS),
                                triggerAtMillis = triggerAt,
                                createdAtMillis = createdAt,
                            ),
                        )
                    }
                }
            }.sortedBy { it.triggerAtMillis }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveAll(reminders: List<LumiReminder>) {
        val array = JSONArray()
        reminders.forEach { reminder ->
            array.put(
                JSONObject()
                    .put("id", reminder.id)
                    .put("message", reminder.message.take(MAX_MESSAGE_CHARS))
                    .put("triggerAt", reminder.triggerAtMillis)
                    .put("createdAt", reminder.createdAtMillis),
            )
        }
        check(preferences.edit().putString(KEY_REMINDERS, array.toString()).commit()) {
            "Pengingat Lumi tidak dapat disimpan."
        }
    }

    @Synchronized
    fun add(reminder: LumiReminder): List<LumiReminder> {
        val updated = (loadAll().filterNot { it.id == reminder.id } + reminder)
            .sortedBy { it.triggerAtMillis }
        saveAll(updated)
        return updated
    }

    @Synchronized
    fun remove(id: String): List<LumiReminder> {
        val updated = loadAll().filterNot { it.id == id }
        saveAll(updated)
        return updated
    }

    private companion object {
        const val PREFS_NAME = "lumi_reminders"
        const val KEY_REMINDERS = "reminders_v1"
        const val MAX_MESSAGE_CHARS = 240
    }
}

/** Schedules one-shot reminder alarms with a graceful exact-alarm fallback. */
internal object LumiReminderScheduler {
    const val EXTRA_ID = "dev.lumia.lumichan.extra.REMINDER_ID"
    const val EXTRA_MESSAGE = "dev.lumia.lumichan.extra.REMINDER_MESSAGE"
    private const val ACTION_REMINDER = "dev.lumia.lumichan.action.REMINDER"
    private const val MISSED_NOTIFY_WINDOW_MS = 24L * 60L * 60L * 1000L

    fun schedule(context: Context, reminder: LumiReminder) {
        val now = System.currentTimeMillis()
        if (reminder.triggerAtMillis <= now) return
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = pendingIntent(
            appContext,
            reminder.id,
            reminder.message,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return

        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.triggerAtMillis,
                    pendingIntent,
                )
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.triggerAtMillis,
                    pendingIntent,
                )
            }
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.triggerAtMillis,
                pendingIntent,
            )
        }
    }

    fun cancel(context: Context, id: String) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = pendingIntent(
            appContext,
            id,
            message = null,
            flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    /** Re-arms saved reminders after reboot, time changes, or app updates. */
    fun rescheduleAll(context: Context) {
        val appContext = context.applicationContext
        val store = LumiReminderStore(appContext)
        val now = System.currentTimeMillis()
        val reminders = store.loadAll()
        for (reminder in reminders) {
            if (reminder.triggerAtMillis > now) {
                runCatching { schedule(appContext, reminder) }
            } else {
                val expiredBeyondWindow = now - reminder.triggerAtMillis > MISSED_NOTIFY_WINDOW_MS
                val notified = if (!expiredBeyondWindow) {
                    runCatching {
                        LumiNotificationHelper.showReminder(appContext, reminder.id, reminder.message)
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (expiredBeyondWindow || notified) {
                    runCatching { store.remove(reminder.id) }
                }
            }
        }
    }

    private fun pendingIntent(
        context: Context,
        id: String,
        message: String?,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, LumiReminderReceiver::class.java).apply {
            action = ACTION_REMINDER
            putExtra(EXTRA_ID, id)
            if (message != null) putExtra(EXTRA_MESSAGE, message)
        }
        return PendingIntent.getBroadcast(
            context,
            id.hashCode() and 0x7fffffff,
            intent,
            flags,
        )
    }
}

internal object LumiNotificationHelper {
    private const val REMINDER_CHANNEL_ID = "lumi_reminders"
    private const val INITIATIVE_CHANNEL_ID = "lumi_initiative"

    /** Notification permission and app-level switch must both allow posting. */
    fun canPostNotifications(context: Context): Boolean {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        }.getOrDefault(true)
    }

    fun showReminder(context: Context, id: String, message: String): Boolean {
        val appContext = context.applicationContext
        ensureChannel(
            appContext,
            REMINDER_CHANNEL_ID,
            "Pengingat Lumi",
            "Pengingat dan alarm dari Lumi-chan",
            NotificationManager.IMPORTANCE_HIGH,
        )
        if (!canPostNotifications(appContext)) return false
        val body = message.trim().ifBlank { "Pengingat dari Lumi" }.take(240)
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            id.hashCode() and 0x7fffffff,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_lumi)
            .setContentTitle("Lumi-chan ♡ Pengingat")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        return runCatching {
            NotificationManagerCompat.from(appContext).notify(id.hashCode() and 0x7fffffff, notification)
        }.isSuccess
    }

    /** Posts one proactive Lumi initiative. Never called for reminders, which use their own channel. */
    fun showInitiative(context: Context, eventId: String, title: String, message: String): Boolean {
        val appContext = context.applicationContext
        ensureChannel(
            appContext,
            INITIATIVE_CHANNEL_ID,
            "Inisiatif Lumi",
            "Sapaan, progres proyek, dan tindak lanjut dari Lumi-chan",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        if (!canPostNotifications(appContext)) return false
        val safeTitle = title.trim().ifBlank { "Lumi-chan ♡" }.take(80)
        val body = message.trim().ifBlank { "Lumi menyapamu~ ♡" }.take(260)
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notificationId = eventId.hashCode() and 0x7fffffff
        val contentIntent = PendingIntent.getActivity(
            appContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, INITIATIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_lumi)
            .setContentTitle(safeTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        return runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationId, notification)
        }.isSuccess
    }

    private fun ensureChannel(
        context: Context,
        id: String,
        name: String,
        descriptionText: String,
        importance: Int,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(
            id,
            name,
            importance,
        ).apply {
            description = descriptionText
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }
}
