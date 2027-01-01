package dev.lumia.lumichan.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

/** Single app-wide DataStore instance for lightweight user preferences. */
val Context.lumiDataStore: DataStore<Preferences> by preferencesDataStore(name = "lumi_prefs")

object LumiPrefKeys {
    val ACTIVE_MODEL_PATH = stringPreferencesKey("active_model_path")
    val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    val SYSTEM_PROMPT_VERSION = intPreferencesKey("system_prompt_version")
    val USE_CLOUD_API = booleanPreferencesKey("use_cloud_api")
    val ADULT_MODE_ENABLED = booleanPreferencesKey("adult_mode_enabled")
    val MOOD_EMOTION = stringPreferencesKey("mood_emotion")
    val MOOD_INTENSITY = intPreferencesKey("mood_intensity")
    val MOOD_REASON = stringPreferencesKey("mood_reason")
    val MOOD_UPDATED_AT = longPreferencesKey("mood_updated_at")
}
