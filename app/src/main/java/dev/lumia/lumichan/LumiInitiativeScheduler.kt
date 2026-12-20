package dev.lumia.lumichan

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Schedules at most one pending initiative plan with AlarmManager. The plan is
 * persisted so reboot/time-change/app-update receivers can restore it, and the
 * receiver reschedules the next plan after each delivery.
 */
internal object LumiInitiativeScheduler {
    const val EXTRA_EVENT_ID = "dev.lumia.lumichan.extra.INITIATIVE_EVENT_ID"
    const val EXTRA_KIND = "dev.lumia.lumichan.extra.INITIATIVE_KIND"
    const val EXTRA_TITLE = "dev.lumia.lumichan.extra.INITIATIVE_TITLE"
    const val EXTRA_MESSAGE = "dev.lumia.lumichan.extra.INITIATIVE_MESSAGE"

    private const val ACTION_INITIATIVE = "dev.lumia.lumichan.action.INITIATIVE"
    private const val REQUEST_CODE = 4107
    private const val MISSED_WINDOW_MS = 6L * 60L * 60L * 1000L

    fun refresh(
        context: Context,
        preferences: LumiPersonalityPreferences,
        state: LumiEmotionalState,
        snapshot: LumiInitiativeSnapshot,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val appContext = context.applicationContext
        val store = LumiInitiativeStore(appContext)
        val normalized = preferences.normalized()
        runCatching { store.saveSnapshot(snapshot) }
        if (!normalized.initiative.enabled || !LumiNotificationHelper.canPostNotifications(appContext)) {
            cancel(appContext)
            runCatching { store.savePendingPlan(null) }
            return
        }
        val delivered = try {
            store.loadDelivered()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Delivered initiative log unreadable; refresh skipped", error = e)
            return
        }
        val plan = LumiInitiativeEngine.plan(
            context = LumiInitiativeContext(
                nowMillis = nowMillis,
                lastDeliveredAtMillis = delivered.maxOfOrNull { it.deliveredAtMillis },
                lastChatAtMillis = snapshot.lastChatAtMillis,
                delivered = delivered,
                hasProjectMemory = snapshot.hasProjectMemory,
                hasRelationshipMemory = snapshot.hasRelationshipMemory,
                projectTopic = snapshot.projectTopic,
                conversationTopic = snapshot.conversationTopic,
                lastReminderMessage = snapshot.lastReminderMessage,
                lastReminderAtMillis = snapshot.lastReminderAtMillis,
                pendingMilestoneTitle = snapshot.pendingMilestoneTitle,
                behaviorMode = state.behavior,
            ),
            preferences = normalized,
        )
        if (plan == null) {
            cancel(appContext)
            runCatching { store.savePendingPlan(null) }
            return
        }
        runCatching { store.savePendingPlan(plan) }
        runCatching { schedulePlan(appContext, plan) }
    }

    fun scheduleNextFromStored(context: Context, nowMillis: Long = System.currentTimeMillis()) {
        val appContext = context.applicationContext
        val personalityStore = LumiPersonalityStore(appContext)
        val preferences = try {
            personalityStore.loadPreferences()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative preferences unreadable; schedule skipped", error = e)
            return
        }
        val state = try {
            personalityStore.loadState()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Behavior state unreadable; initiative schedule skipped", error = e)
            return
        }
        val snapshot = try {
            LumiInitiativeStore(appContext).loadSnapshot()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative snapshot unreadable; schedule skipped", error = e)
            return
        }
        refresh(appContext, preferences, state, snapshot, nowMillis)
    }

    /** Re-arms the persisted plan after reboot, clock changes, or app updates. */
    fun rescheduleStored(context: Context) {
        val appContext = context.applicationContext
        val preferences = try {
            LumiPersonalityStore(appContext).loadPreferences()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative preferences unreadable; reschedule skipped", error = e)
            return
        }
        if (!preferences.initiative.enabled ||
            !LumiNotificationHelper.canPostNotifications(appContext)
        ) {
            cancel(appContext)
            runCatching { LumiInitiativeStore(appContext).savePendingPlan(null) }
            return
        }
        val store = LumiInitiativeStore(appContext)
        val plan = try {
            store.loadPendingPlan()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Pending initiative plan unreadable; reschedule skipped", error = e)
            return
        }
        val delivered = try {
            store.loadDelivered()
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Delivered initiative log unreadable; reschedule skipped", error = e)
            return
        }
        val now = System.currentTimeMillis()
        if (plan != null && delivered.none { it.eventId == plan.eventId }) {
            if (plan.scheduledAtMillis > now) {
                runCatching { schedulePlan(appContext, plan) }
                return
            }
            if (now - plan.scheduledAtMillis <= MISSED_WINDOW_MS) {
                val posted = runCatching {
                    LumiNotificationHelper.showInitiative(
                        appContext,
                        plan.eventId,
                        plan.title,
                        plan.message,
                    )
                }.getOrDefault(false)
                if (!posted) {
                    // Permission may have changed since the check above; retry
                    // after the next refresh instead of consuming the plan.
                    runCatching { store.savePendingPlan(null) }
                    LumiInitiativeScheduler.scheduleNextFromStored(appContext, now)
                    return
                }
                runCatching {
                    store.recordDelivered(
                        LumiDeliveredInitiative(plan.eventId, plan.kind, now),
                    )
                }
                runCatching { store.savePendingPlan(null) }
                val snapshot = store.loadSnapshot()
                runCatching {
                    store.saveSnapshot(
                        snapshot.copy(
                            lastReminderMessage = if (plan.kind == LumiInitiativeKind.REMINDER_FOLLOW_UP) {
                                null
                            } else {
                                snapshot.lastReminderMessage
                            },
                            lastReminderAtMillis = if (plan.kind == LumiInitiativeKind.REMINDER_FOLLOW_UP) {
                                null
                            } else {
                                snapshot.lastReminderAtMillis
                            },
                            pendingMilestoneTitle = if (plan.kind == LumiInitiativeKind.MILESTONE_CELEBRATION) {
                                null
                            } else {
                                snapshot.pendingMilestoneTitle
                            },
                        ),
                    )
                }
            }
        }
        scheduleNextFromStored(appContext, now)
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE,
            Intent(appContext, LumiInitiativeReceiver::class.java).apply {
                action = ACTION_INITIATIVE
            },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        alarmManager?.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun schedulePlan(context: Context, plan: LumiInitiativePlan) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, LumiInitiativeReceiver::class.java).apply {
            action = ACTION_INITIATIVE
            putExtra(EXTRA_EVENT_ID, plan.eventId)
            putExtra(EXTRA_KIND, plan.kind.name)
            putExtra(EXTRA_TITLE, plan.title)
            putExtra(EXTRA_MESSAGE, plan.message)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    plan.scheduledAtMillis,
                    pendingIntent,
                )
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    plan.scheduledAtMillis,
                    pendingIntent,
                )
            }
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                plan.scheduledAtMillis,
                pendingIntent,
            )
        }
    }
}
