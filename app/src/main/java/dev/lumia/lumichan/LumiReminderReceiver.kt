package dev.lumia.lumichan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fires when a scheduled Lumi reminder is due. */
class LumiReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(LumiReminderScheduler.EXTRA_ID) ?: return
        val message = intent.getStringExtra(LumiReminderScheduler.EXTRA_MESSAGE)
            ?.takeIf { it.isNotBlank() }
            ?: "Pengingat dari Lumi"
        when (intent.action) {
            LumiReminderScheduler.ACTION_SNOOZE -> {
                handleSnooze(context, id, message, intent.getIntExtra(LumiReminderScheduler.EXTRA_SNOOZES, 0))
                return
            }
            LumiReminderScheduler.ACTION_DONE -> {
                LumiNotificationHelper.cancelReminderNotification(context, id)
                return
            }
        }
        val stored = runCatching { LumiReminderStore(context).loadAll().firstOrNull { it.id == id } }
            .getOrNull()
        // Do not consume a reminder until Android confirms that the notification
        // was posted. If notification permission is revoked, keep the persisted
        // reminder so rescheduleAll() can retry when the app next re-arms alarms.
        val posted = runCatching {
            LumiNotificationHelper.showReminder(context, id, message, stored?.snoozeCount ?: 0)
        }.getOrElse { error ->
            LumiDiagnostics.record(
                context.applicationContext,
                "Reminder notification dispatch failed; reminder retained",
                error = error,
            )
            false
        }
        if (!posted) {
            LumiDiagnostics.record(
                context.applicationContext,
                "Reminder notification was not posted; reminder retained",
            )
            return
        }

        runCatching {
            val store = LumiReminderStore(context)
            if (stored != null) {
                // One-shot reminders are removed; repeating ones move to their next occurrence.
                LumiReminderScheduler.completeDelivered(context.applicationContext, store, stored)
            } else {
                store.remove(id)
            }
        }.onFailure {
            LumiDiagnostics.record(
                context.applicationContext,
                "Posted reminder could not be advanced or removed",
                error = it,
            )
        }
        scheduleReminderFollowUp(context, message)
    }

    private fun handleSnooze(context: Context, id: String, message: String, previousSnoozes: Int) {
        val appContext = context.applicationContext
        // Replace the shown notification only if the new alarm really exists.
        runCatching { LumiReminderScheduler.snooze(appContext, message, previousSnoozes) }
            .onSuccess { LumiNotificationHelper.cancelReminderNotification(appContext, id) }
            .onFailure {
                LumiDiagnostics.record(appContext, "Reminder snooze failed; notification kept", error = it)
            }
    }

    private fun scheduleReminderFollowUp(context: Context, message: String) {
        val appContext = context.applicationContext
        runCatching {
            val now = System.currentTimeMillis()
            val store = LumiInitiativeStore(appContext)
            val snapshot = store.loadSnapshot().copy(
                lastReminderMessage = message.take(160),
                lastReminderAtMillis = now,
            )
            val personalityStore = LumiPersonalityStore(appContext)
            LumiInitiativeScheduler.refresh(
                appContext,
                personalityStore.loadPreferences(),
                personalityStore.loadState(),
                snapshot,
                now,
            )
        }.onFailure {
            LumiDiagnostics.record(appContext, "Reminder initiative follow-up failed", error = it)
        }
    }
}

/** Re-arms persisted reminders and initiatives after reboot, clock changes, or app updates. */
class LumiReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                runCatching { LumiReminderScheduler.rescheduleAll(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Boot reminder reschedule failed", error = it)
                    }
                runCatching { LumiInitiativeScheduler.rescheduleStored(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Boot initiative reschedule failed", error = it)
                    }
                runCatching { LumiMorningScheduler.rescheduleStored(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Boot morning summary reschedule failed", error = it)
                    }
            }
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> {
                runCatching { LumiReminderScheduler.rescheduleAll(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Time-change reminder reschedule failed", error = it)
                    }
                // Clock or timezone changes can move greeting slots and quiet
                // hours, so recompute the next initiative in the new local time.
                runCatching { LumiInitiativeScheduler.scheduleNextFromStored(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Time-change initiative reschedule failed", error = it)
                    }
                runCatching { LumiMorningScheduler.rescheduleStored(appContext) }
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Time-change morning summary reschedule failed", error = it)
                    }
            }
        }
    }
}
