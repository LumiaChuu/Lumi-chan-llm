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
            val delivered = try {
                store.loadDelivered()
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Delivered initiative log unreadable; delivery skipped", error = e)
                return
            }
            if (delivered.any { it.eventId == eventId }) {
                LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                return
            }
            if (LumiInitiativeEngine.isQuietTime(now, preferences.initiative)) {
                LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                return
            }
            val pending = try {
                store.loadPendingPlan()
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Pending initiative plan unreadable; delivery skipped", error = e)
                return
            }?.takeIf { it.eventId == eventId }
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
            runCatching { store.recordDelivered(LumiDeliveredInitiative(eventId, kind, now)) }
                .onFailure {
                    LumiDiagnostics.record(appContext, "Initiative delivery could not be recorded", error = it)
                }
            runCatching { store.savePendingPlan(null) }
                .onFailure {
                    LumiDiagnostics.record(appContext, "Delivered initiative plan could not be cleared", error = it)
                }
            val snapshot = try {
                store.loadSnapshot()
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Initiative snapshot unreadable after delivery", error = e)
                null
            }
            if (snapshot != null) {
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
                    .onFailure {
                        LumiDiagnostics.record(appContext, "Cleaned initiative snapshot save failed", error = it)
                    }
            }
            LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative delivery failed", error = e)
        }
    }
}
