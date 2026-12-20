package dev.lumia.lumichan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Synchronous app-private persistence for initiative context, delivered
 * markers (duplicate prevention), and the currently scheduled plan.
 */
internal class LumiInitiativeStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadSnapshot(): LumiInitiativeSnapshot {
        val raw = try {
            preferences.getString(KEY_SNAPSHOT, null)
        } catch (error: Exception) {
            throw IOException("Konteks inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return LumiInitiativeSnapshot()
        return try {
            val json = JSONObject(value)
            LumiInitiativeSnapshot(
                lastChatAtMillis = json.optNullableLong("lastChatAtMillis"),
                lastReminderMessage = json.optString("lastReminderMessage")
                    .takeIf { it.isNotBlank() && it != "null" },
                lastReminderAtMillis = json.optNullableLong("lastReminderAtMillis"),
                projectTopic = json.optString("projectTopic")
                    .takeIf { it.isNotBlank() && it != "null" },
                conversationTopic = json.optString("conversationTopic")
                    .takeIf { it.isNotBlank() && it != "null" },
                pendingMilestoneTitle = json.optString("pendingMilestoneTitle")
                    .takeIf { it.isNotBlank() && it != "null" },
                hasProjectMemory = json.optBoolean("hasProjectMemory", false),
                hasRelationshipMemory = json.optBoolean("hasRelationshipMemory", false),
            )
        } catch (error: Exception) {
            throw IOException("Konteks inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun saveSnapshot(snapshot: LumiInitiativeSnapshot) {
        val json = JSONObject()
            .putNullable("lastChatAtMillis", snapshot.lastChatAtMillis)
            .putNullable("lastReminderMessage", snapshot.lastReminderMessage)
            .putNullable("lastReminderAtMillis", snapshot.lastReminderAtMillis)
            .putNullable("projectTopic", snapshot.projectTopic)
            .putNullable("conversationTopic", snapshot.conversationTopic)
            .putNullable("pendingMilestoneTitle", snapshot.pendingMilestoneTitle)
            .put("hasProjectMemory", snapshot.hasProjectMemory)
            .put("hasRelationshipMemory", snapshot.hasRelationshipMemory)
        val saved = preferences.edit().putString(KEY_SNAPSHOT, json.toString()).commit()
        check(saved) { "Konteks inisiatif Lumi tidak dapat disimpan." }
    }

    @Synchronized
    fun loadDelivered(): List<LumiDeliveredInitiative> {
        val raw = try {
            preferences.getString(KEY_DELIVERED, null)
        } catch (error: Exception) {
            throw IOException("Catatan inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return emptyList()
        return try {
            val array = JSONArray(value)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val eventId = item.optString("eventId")
                    val kind = LumiInitiativeKind.entries.firstOrNull {
                        it.name == item.optString("kind")
                    } ?: continue
                    val deliveredAt = item.optLong("deliveredAtMillis", 0L)
                    if (eventId.isNotBlank() && deliveredAt > 0L) {
                        add(LumiDeliveredInitiative(eventId, kind, deliveredAt))
                    }
                }
            }.sortedBy { it.deliveredAtMillis }.takeLast(MAX_DELIVERED)
        } catch (error: Exception) {
            throw IOException("Catatan inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun recordDelivered(item: LumiDeliveredInitiative): List<LumiDeliveredInitiative> {
        val updated = (loadDelivered().filterNot { it.eventId == item.eventId } + item)
            .sortedBy { it.deliveredAtMillis }
            .takeLast(MAX_DELIVERED)
        val array = JSONArray()
        updated.forEach { delivered ->
            array.put(
                JSONObject()
                    .put("eventId", delivered.eventId)
                    .put("kind", delivered.kind.name)
                    .put("deliveredAtMillis", delivered.deliveredAtMillis),
            )
        }
        val saved = preferences.edit().putString(KEY_DELIVERED, array.toString()).commit()
        check(saved) { "Catatan inisiatif Lumi tidak dapat disimpan." }
        return updated
    }

    @Synchronized
    fun loadPendingPlan(): LumiInitiativePlan? {
        val raw = try {
            preferences.getString(KEY_PENDING_PLAN, null)
        } catch (error: Exception) {
            throw IOException("Jadwal inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return null
        return try {
            val json = JSONObject(value)
            val eventId = json.optString("eventId")
            val kind = LumiInitiativeKind.entries.firstOrNull { it.name == json.optString("kind") }
            val title = json.optString("title")
            val message = json.optString("message")
            val scheduledAt = json.optLong("scheduledAtMillis", 0L)
            if (eventId.isBlank() || kind == null || title.isBlank() || message.isBlank() || scheduledAt <= 0L) {
                null
            } else {
                LumiInitiativePlan(
                    kind = kind,
                    title = title,
                    message = message,
                    scheduledAtMillis = scheduledAt,
                    eventId = eventId,
                    reference = json.optString("reference").takeIf { it.isNotBlank() && it != "null" },
                )
            }
        } catch (error: Exception) {
            throw IOException("Jadwal inisiatif Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun savePendingPlan(plan: LumiInitiativePlan?) {
        val editor = preferences.edit()
        if (plan == null) {
            editor.remove(KEY_PENDING_PLAN)
        } else {
            val json = JSONObject()
                .put("kind", plan.kind.name)
                .put("title", plan.title)
                .put("message", plan.message)
                .put("scheduledAtMillis", plan.scheduledAtMillis)
                .put("eventId", plan.eventId)
                .putNullable("reference", plan.reference)
            editor.putString(KEY_PENDING_PLAN, json.toString())
        }
        check(editor.commit()) { "Jadwal inisiatif Lumi tidak dapat disimpan." }
    }

    private fun JSONObject.putNullable(key: String, value: String?): JSONObject =
        put(key, value ?: JSONObject.NULL)

    private fun JSONObject.putNullable(key: String, value: Long?): JSONObject =
        put(key, value ?: JSONObject.NULL)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private companion object {
        const val PREFS_NAME = "lumi_initiative"
        const val KEY_SNAPSHOT = "snapshot_v1"
        const val KEY_DELIVERED = "delivered_v1"
        const val KEY_PENDING_PLAN = "pending_plan_v1"
        const val MAX_DELIVERED = 60
    }
}
