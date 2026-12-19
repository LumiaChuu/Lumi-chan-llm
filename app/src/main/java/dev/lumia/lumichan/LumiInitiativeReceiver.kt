package dev.lumia.lumichan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives one due initiative, verifies preferences/quiet hours/duplicates,
 * posts the Android notification, records delivery, and schedules the next plan.
 */
class LumiInitiativeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        try {
            val eventId = intent.getStringExtra(LumiInitiativeScheduler.EXTRA_EVENT_ID)
                ?.takeIf { it.isNotBlank() } ?: return
            val kind = intent.getStringExtra(LumiInitiativeScheduler.EXTRA_KIND)
                ?.let { name -> LumiInitiativeKind.entries.firstOrNull { it.name == name } }
                ?: return
            val store = LumiInitiativeStore(appContext)
            val personalityStore = LumiPersonalityStore(appContext)
            val preferences = personalityStore.loadPreferences().normalized()
            if (!preferences.initiative.enabled ||
                !LumiNotificationHelper.canPostNotifications(appContext)
            ) {
                runCatching { store.savePendingPlan(null) }
                LumiInitiativeScheduler.cancel(appContext)
                return
            }
            val now = System.currentTimeMillis()
            val delivered = runCatching { store.loadDelivered() }.getOrDefault(emptyList())
            if (delivered.any { it.eventId == eventId }) {
                LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                return
            }
            if (LumiInitiativeEngine.isQuietTime(now, preferences.initiative)) {
                LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                return
            }
            val pending = runCatching { store.loadPendingPlan() }.getOrNull()
                ?.takeIf { it.eventId == eventId }
            val title = pending?.title
                ?: intent.getStringExtra(LumiInitiativeScheduler.EXTRA_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: "Lumi-chan ♡"
            val message = pending?.message
                ?: intent.getStringExtra(LumiInitiativeScheduler.EXTRA_MESSAGE)
                ?.takeIf { it.isNotBlank() }
                ?: return

            val posted = LumiNotificationHelper.showInitiative(appContext, eventId, title, message)
            if (!posted) {
                LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                return
            }
            runCatching {
                store.recordDelivered(LumiDeliveredInitiative(eventId, kind, now))
            }
            runCatching { store.savePendingPlan(null) }
            val snapshot = store.loadSnapshot()
            val cleaned = snapshot.copy(
                lastReminderMessage = if (kind == LumiInitiativeKind.REMINDER_FOLLOW_UP) {
                    null
                } else {
                    snapshot.lastReminderMessage
                },
                lastReminderAtMillis = if (kind == LumiInitiativeKind.REMINDER_FOLLOW_UP) {
                    null
                } else {
                    snapshot.lastReminderAtMillis
                },
                pendingMilestoneTitle = if (kind == LumiInitiativeKind.MILESTONE_CELEBRATION) {
                    null
                } else {
                    snapshot.pendingMilestoneTitle
                },
            )
            runCatching { store.saveSnapshot(cleaned) }
            LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative delivery failed", error = e)
        }
    }
}
