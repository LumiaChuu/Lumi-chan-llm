package dev.lumia.lumichan

import android.content.Context
import org.json.JSONObject
import java.io.IOException

/**
 * Synchronous app-private persistence for personality preferences and the
 * simulated emotional state. Shared preferences are used because broadcast
 * receivers must read initiative settings/quiet hours without launching the UI
 * or waiting for an asynchronous DataStore read.
 */
internal class LumiPersonalityStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadPreferences(): LumiPersonalityPreferences {
        val defaults = LumiPersonalityPreferences()
        val raw = try {
            preferences.getString(KEY_PREFERENCES, null)
        } catch (error: Exception) {
            throw IOException("Preferensi kepribadian Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return defaults
        return try {
            LumiPersonalityJson.decodePreferences(JSONObject(value))
        } catch (error: Exception) {
            throw IOException("Preferensi kepribadian Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun savePreferences(preferences: LumiPersonalityPreferences) {
        val json = LumiPersonalityJson.encodePreferences(preferences)
        val saved = this.preferences.edit()
            .putString(KEY_PREFERENCES, json.toString())
            .commit()
        check(saved) { "Preferensi kepribadian Lumi tidak dapat disimpan." }
    }

    @Synchronized
    fun loadState(): LumiEmotionalState {
        val defaults = LumiEmotionalState()
        val raw = try {
            preferences.getString(KEY_STATE, null)
        } catch (error: Exception) {
            throw IOException("State perilaku Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
        val value = raw ?: return defaults
        return try {
            val json = JSONObject(value)
            LumiEmotionalState.restored(
                behaviorName = json.optString("behavior").takeIf { it.isNotBlank() },
                energy = json.optDouble("energy", defaults.energy).toFloat(),
                affection = json.optDouble("affection", defaults.affection).toFloat(),
                curiosity = json.optDouble("curiosity", defaults.curiosity).toFloat(),
                playfulness = json.optDouble("playfulness", defaults.playfulness).toFloat(),
                focus = json.optDouble("focus", defaults.focus).toFloat(),
                initiative = json.optDouble("initiative", defaults.initiative).toFloat(),
                turnsInMode = json.optInt("turnsInMode", defaults.turnsInMode),
                updatedAtMillis = json.optLong("updatedAtMillis", defaults.updatedAtMillis),
            )
        } catch (error: Exception) {
            throw IOException("State perilaku Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun saveState(state: LumiEmotionalState) {
        val json = JSONObject()
            .put("behavior", state.behavior.name)
            .put("energy", state.energy)
            .put("affection", state.affection)
            .put("curiosity", state.curiosity)
            .put("playfulness", state.playfulness)
            .put("focus", state.focus)
            .put("initiative", state.initiative)
            .put("turnsInMode", state.turnsInMode)
            .put("updatedAtMillis", state.updatedAtMillis)
        val saved = preferences.edit()
            .putString(KEY_STATE, json.toString())
            .commit()
        check(saved) { "State perilaku Lumi tidak dapat disimpan." }
    }

    private companion object {
        const val PREFS_NAME = "lumi_personality"
        const val KEY_PREFERENCES = "preferences_v1"
        const val KEY_STATE = "emotional_state_v1"
    }
}

/** JSON (de)serialization of personality preferences, shared by storage and backups. */
internal object LumiPersonalityJson {
    fun encodePreferences(preferences: LumiPersonalityPreferences): JSONObject {
        val normalized = preferences.normalized()
        return JSONObject()
            .put("genki", normalized.genkiIntensity)
            .put("affection", normalized.affectionIntensity)
            .put("curiosity", normalized.curiosityIntensity)
            .put("playfulness", normalized.playfulnessIntensity)
            .put("focus", normalized.focusIntensity)
            .put(
                "initiative",
                JSONObject()
                    .put("enabled", normalized.initiative.enabled)
                    .put("intensity", normalized.initiative.intensity)
                    .put("frequency", normalized.initiative.frequency.name)
                    .put("quietStart", normalized.initiative.quietHoursStartMinute)
                    .put("quietEnd", normalized.initiative.quietHoursEndMinute),
            )
            .put(
                "style",
                JSONObject()
                    .put("formality", normalized.speakingStyle.formality.name)
                    .put("emoji", normalized.speakingStyle.emoji.name)
                    .put("length", normalized.speakingStyle.length.name)
                    .put("candor", normalized.speakingStyle.candor.name),
            )
    }

    /** Missing or unknown fields fall back to defaults; values are clamped to valid ranges. */
    fun decodePreferences(json: JSONObject): LumiPersonalityPreferences {
        val defaults = LumiPersonalityPreferences()
        val initiativeDefaults = defaults.initiative
        val initiative = json.optJSONObject("initiative")
        val frequency = LumiInitiativeFrequency.entries.firstOrNull {
            it.name == initiative?.optString("frequency")
        } ?: initiativeDefaults.frequency
        val style = json.optJSONObject("style")
        val styleDefaults = defaults.speakingStyle
        return LumiPersonalityPreferences(
            genkiIntensity = json.optInt("genki", defaults.genkiIntensity).coerceIn(0, 100),
            affectionIntensity = json.optInt("affection", defaults.affectionIntensity).coerceIn(0, 100),
            curiosityIntensity = json.optInt("curiosity", defaults.curiosityIntensity).coerceIn(0, 100),
            playfulnessIntensity = json.optInt("playfulness", defaults.playfulnessIntensity).coerceIn(0, 100),
            focusIntensity = json.optInt("focus", defaults.focusIntensity).coerceIn(0, 100),
            initiative = LumiInitiativePreferences(
                enabled = initiative?.optBoolean("enabled", initiativeDefaults.enabled)
                    ?: initiativeDefaults.enabled,
                intensity = (initiative?.optInt("intensity", initiativeDefaults.intensity)
                    ?: initiativeDefaults.intensity).coerceIn(0, 100),
                frequency = frequency,
                quietHoursStartMinute = (initiative?.optInt(
                    "quietStart",
                    initiativeDefaults.quietHoursStartMinute,
                ) ?: initiativeDefaults.quietHoursStartMinute)
                    .coerceIn(0, LumiInitiativePreferences.MAX_MINUTE_OF_DAY),
                quietHoursEndMinute = (initiative?.optInt(
                    "quietEnd",
                    initiativeDefaults.quietHoursEndMinute,
                ) ?: initiativeDefaults.quietHoursEndMinute)
                    .coerceIn(0, LumiInitiativePreferences.MAX_MINUTE_OF_DAY),
            ),
            speakingStyle = LumiSpeakingStyle(
                formality = LumiFormality.entries.firstOrNull { it.name == style?.optString("formality") }
                    ?: styleDefaults.formality,
                emoji = LumiEmojiLevel.entries.firstOrNull { it.name == style?.optString("emoji") }
                    ?: styleDefaults.emoji,
                length = LumiReplyLength.entries.firstOrNull { it.name == style?.optString("length") }
                    ?: styleDefaults.length,
                candor = LumiCandor.entries.firstOrNull { it.name == style?.optString("candor") }
                    ?: styleDefaults.candor,
            ),
        )
    }
}
