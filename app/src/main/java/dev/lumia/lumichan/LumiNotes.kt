package dev.lumia.lumichan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A quick note captured by "Catatan: ..." or by sharing text to Lumi from another app. */
data class LumiNote(
    val id: String,
    val text: String,
    val createdAtMillis: Long,
    val shared: Boolean = false,
)

internal object NoteJson {
    const val MAX_TEXT_CHARS = 1_000
    const val MAX_NOTES = 100

    /** Collapses control characters (keeping newlines), trims and caps the text; null if nothing is left. */
    fun clean(raw: String): String? {
        val text = raw.replace(Regex("[\\u0000-\\u0009\\u000b-\\u001f]"), " ")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
            .take(MAX_TEXT_CHARS)
            .trim()
        return text.ifBlank { null }
    }

    fun encode(notes: List<LumiNote>): JSONArray {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(
                JSONObject()
                    .put("id", note.id)
                    .put("text", note.text.take(MAX_TEXT_CHARS))
                    .put("createdAt", note.createdAtMillis)
                    .put("shared", note.shared),
            )
        }
        return array
    }

    /** Invalid entries are skipped; newest first, capped at [MAX_NOTES]. */
    fun decode(array: JSONArray): List<LumiNote> = buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id")
            val text = clean(item.optString("text")) ?: continue
            if (id.isBlank()) continue
            add(LumiNote(id, text, item.optLong("createdAt", 0L).coerceAtLeast(0L), item.optBoolean("shared", false)))
        }
    }.sortedByDescending { it.createdAtMillis }.take(MAX_NOTES)
}

/** App-private persistence for notes. Unreadable data throws instead of looking empty. */
internal class LumiNoteStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun loadAll(): List<LumiNote> {
        val raw = try {
            preferences.getString(KEY_NOTES, null)
        } catch (error: Exception) {
            throw IOException("Catatan Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        } ?: return emptyList()
        return try {
            NoteJson.decode(JSONArray(raw))
        } catch (error: Exception) {
            throw IOException("Catatan Lumi tidak dapat dibaca; data lama dipertahankan.", error)
        }
    }

    @Synchronized
    fun add(note: LumiNote): List<LumiNote> {
        val updated = (listOf(note) + loadAll().filterNot { it.id == note.id })
            .sortedByDescending { it.createdAtMillis }
            .take(NoteJson.MAX_NOTES)
        save(updated)
        return updated
    }

    @Synchronized
    fun remove(id: String): List<LumiNote> {
        val updated = loadAll().filterNot { it.id == id }
        save(updated)
        return updated
    }

    private fun save(notes: List<LumiNote>) {
        check(preferences.edit().putString(KEY_NOTES, NoteJson.encode(notes).toString()).commit()) {
            "Catatan Lumi tidak dapat disimpan."
        }
    }

    private companion object {
        const val PREFS_NAME = "lumi_notes"
        const val KEY_NOTES = "notes_v1"
    }
}

/** Offline "what is on today" text built from reminders and notes. No network, no model. */
internal object LumiDailySummary {
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("id-ID"))

    fun build(
        reminders: List<LumiReminder>,
        noteCount: Int,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val todays = reminders
            .filter { it.triggerAtMillis >= nowMillis }
            .filter { Instant.ofEpochMilli(it.triggerAtMillis).atZone(zone).toLocalDate() == today }
            .sortedBy { it.triggerAtMillis }
        val postponed = reminders.filter { it.snoozeCount >= LumiReminderNudge.THRESHOLD }
        val lines = mutableListOf<String>()
        lines += if (todays.isEmpty()) {
            "Hari ini belum ada pengingat yang tersisa, jadwalmu lega~ 🌸"
        } else {
            "Hari ini ada ${todays.size} pengingat:\n" + todays.joinToString("\n") { reminder ->
                val time = timeFormat.format(Instant.ofEpochMilli(reminder.triggerAtMillis).atZone(zone))
                "• $time — ${reminder.message}"
            }
        }
        if (postponed.isNotEmpty()) {
            lines += "Yang sudah beberapa kali kamu tunda: " +
                postponed.joinToString(", ") { "\"${it.message.take(40)}\"" } +
                ". Mau dicicil 5 menit saja dulu? 💪"
        }
        if (noteCount > 0) lines += "Kamu juga punya $noteCount catatan tersimpan (lihat lewat tombol Catatan)."
        return lines.joinToString("\n\n")
    }
}

/** Gentle wording once a reminder was postponed several times. */
internal object LumiReminderNudge {
    const val THRESHOLD = 3

    fun suffix(snoozeCount: Int): String? = when {
        snoozeCount >= THRESHOLD + 2 -> "Sudah ditunda $snoozeCount kali. Coba mulai 5 menit saja, nanti kuingatkan lagi ya 💕"
        snoozeCount >= THRESHOLD -> "Sudah ditunda $snoozeCount kali, kita cicil sedikit yuk?"
        else -> null
    }
}
