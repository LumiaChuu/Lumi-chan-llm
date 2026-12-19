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
    }
}

/** Re-arms persisted reminders after reboot, clock changes, or app updates. */
class LumiReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> runCatching { LumiReminderScheduler.rescheduleAll(context) }
        }
    }
}
