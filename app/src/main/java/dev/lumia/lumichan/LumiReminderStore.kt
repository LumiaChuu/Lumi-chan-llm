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
import java.io.IOException

/** App-private persistence for Lumi's scheduled reminders. */
internal class LumiReminderStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Returns [] only when no reminder has ever been saved. Unreadable stored
     * JSON throws instead of looking empty, so a later add/remove cannot
     * silently overwrite reminders that may still be recoverable.
     */
    @Synchronized
    fun loadAll(): List<LumiReminder> {
        val raw = try {
            preferences.getString(KEY_REMINDERS, null)
        } catch (error: Exception) {
            throw IOException("Data pengingat Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return emptyList()
        return try {
            ReminderJson.decode(JSONArray(value))
        } catch (error: Exception) {
            throw IOException("Data pengingat Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun saveAll(reminders: List<LumiReminder>) {
        val array = ReminderJson.encode(reminders)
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
    }
}

/** Schedules one-shot reminder alarms with a graceful exact-alarm fallback. */
internal object LumiReminderScheduler {
    const val EXTRA_ID = "dev.lumia.lumichan.extra.REMINDER_ID"
    const val EXTRA_MESSAGE = "dev.lumia.lumichan.extra.REMINDER_MESSAGE"
    const val EXTRA_SNOOZES = "dev.lumia.lumichan.extra.REMINDER_SNOOZES"
    const val ACTION_SNOOZE = "dev.lumia.lumichan.action.REMINDER_SNOOZE"
    const val ACTION_DONE = "dev.lumia.lumichan.action.REMINDER_DONE"
    const val SNOOZE_MINUTES = 10L
    private const val ACTION_REMINDER = "dev.lumia.lumichan.action.REMINDER"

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

    /**
     * Re-arms saved reminders after reboot, time changes, app updates, or app
     * startup. A due reminder is consumed only after Android accepted the
     * notification; otherwise it stays persisted so a later retry can deliver it.
     */
    fun rescheduleAll(context: Context): List<LumiReminder> {
        val appContext = context.applicationContext
        val store = LumiReminderStore(appContext)
        val now = System.currentTimeMillis()
        val reminders = store.loadAll()
        for (reminder in reminders) {
            when (ReminderReschedulePolicy.actionFor(reminder.triggerAtMillis, now)) {
                ReminderRescheduleAction.SCHEDULE -> runCatching {
                    schedule(appContext, reminder)
                }.onFailure {
                    LumiDiagnostics.record(appContext, "Reminder reschedule failed", error = it)
                }
                ReminderRescheduleAction.NOTIFY -> {
                    val notified = runCatching {
                        LumiNotificationHelper.showReminder(
                            appContext,
                            reminder.id,
                            reminder.message,
                            reminder.snoozeCount,
                        )
                    }.getOrDefault(false)
                    if (ReminderReschedulePolicy.shouldRemoveAfterNotification(notified)) {
                        runCatching { completeDelivered(appContext, store, reminder, now) }
                            .onFailure {
                                LumiDiagnostics.record(
                                    appContext,
                                    "Delivered overdue reminder could not be removed",
                                    error = it,
                                )
                            }
                    }
                }
            }
        }
        return store.loadAll()
    }

    /**
     * Bookkeeping after a reminder was actually shown: a one-shot reminder is removed,
     * a repeating one moves to its next occurrence and is re-armed.
     */
    fun completeDelivered(
        context: Context,
        store: LumiReminderStore,
        reminder: LumiReminder,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val next = LumiReminderRecurrence.advance(reminder, nowMillis)
        if (next == null) {
            store.remove(reminder.id)
            return
        }
        store.add(next)
        schedule(context, next)
    }

    /** Re-arms the same message as a new one-shot reminder [SNOOZE_MINUTES] from now. */
    fun snooze(
        context: Context,
        message: String,
        previousSnoozes: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): LumiReminder {
        val snoozed = LumiReminder(
            id = java.util.UUID.randomUUID().toString(),
            message = message,
            triggerAtMillis = nowMillis + SNOOZE_MINUTES * 60_000L,
            createdAtMillis = nowMillis,
            snoozeCount = (previousSnoozes + 1).coerceAtMost(99),
        )
        val store = LumiReminderStore(context)
        store.add(snoozed)
        try {
            schedule(context, snoozed)
        } catch (error: Exception) {
            runCatching { store.remove(snoozed.id) }
            throw error
        }
        return snoozed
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

    fun showReminder(context: Context, id: String, message: String, snoozeCount: Int = 0): Boolean {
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
        val nudge = LumiReminderNudge.suffix(snoozeCount)
        val bigText = if (nudge == null) body else "$body\n\n$nudge"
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
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .addAction(
                0,
                "Tunda ${LumiReminderScheduler.SNOOZE_MINUTES} mnt",
                actionIntent(appContext, id, body, snoozeCount, LumiReminderScheduler.ACTION_SNOOZE),
            )
            .addAction(
                0,
                "Selesai",
                actionIntent(appContext, id, body, snoozeCount, LumiReminderScheduler.ACTION_DONE),
            )
            .build()
        return runCatching {
            NotificationManagerCompat.from(appContext).notify(id.hashCode() and 0x7fffffff, notification)
        }.isSuccess
    }

    fun cancelReminderNotification(context: Context, id: String) {
        runCatching {
            NotificationManagerCompat.from(context.applicationContext)
                .cancel(id.hashCode() and 0x7fffffff)
        }
    }

    private fun actionIntent(
        context: Context,
        id: String,
        message: String,
        snoozeCount: Int,
        action: String,
    ): PendingIntent {
        val intent = Intent(context, LumiReminderReceiver::class.java).apply {
            this.action = action
            putExtra(LumiReminderScheduler.EXTRA_ID, id)
            putExtra(LumiReminderScheduler.EXTRA_MESSAGE, message)
            putExtra(LumiReminderScheduler.EXTRA_SNOOZES, snoozeCount)
        }
        // Distinct request codes per action, otherwise Snooze and Done would share one PendingIntent.
        val requestCode = (id.hashCode() * 31 + action.hashCode()) and 0x7fffffff
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Posts one proactive Lumi initiative. Never called for reminders, which use their own channel. */
    fun showInitiative(
        context: Context,
        eventId: String,
        title: String,
        message: String,
        maxBodyLength: Int = 260,
    ): Boolean {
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
        val body = message.trim().ifBlank { "Lumi menyapamu~ ♡" }.take(maxBodyLength)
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
