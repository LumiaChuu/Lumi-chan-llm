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
        runCatching { LumiReminderStore(context).remove(id) }
        LumiNotificationHelper.showReminder(context, id, message)
        scheduleReminderFollowUp(context, message)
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
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                runCatching { LumiReminderScheduler.rescheduleAll(context) }
                runCatching { LumiInitiativeScheduler.rescheduleStored(context) }
            }
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> {
                runCatching { LumiReminderScheduler.rescheduleAll(context) }
                // Clock or timezone changes can move greeting slots and quiet
                // hours, so recompute the next initiative in the new local time.
                runCatching { LumiInitiativeScheduler.scheduleNextFromStored(context) }
            }
        }
    }
}
