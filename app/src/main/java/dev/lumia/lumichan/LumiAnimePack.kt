package dev.lumia.lumichan

import android.content.Context
import dev.lumia.lumichan.avatar.LumiAvatarExpression
import java.time.Instant
import java.time.ZoneId

/** Visible closeness level derived from RelationshipProfile.closeness (same thresholds as the prompt). */
internal object LumiLevel {
    data class Info(val index: Int, val name: String, val progress: Float)

    private val steps = listOf(0 to "Baru kenal", 15 to "Mulai akrab", 45 to "Dekat", 75 to "Sangat dekat")

    fun of(closeness: Int): Info {
        val c = closeness.coerceIn(0, 100)
        val index = steps.indexOfLast { c >= it.first }
        val start = steps[index].first
        val end = steps.getOrNull(index + 1)?.first ?: 100
        val progress = ((c - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)
        return Info(index + 1, steps[index].second, progress)
    }
}

/** Reactions when the avatar is tapped. Pure: the caller tracks the count and the timing. */
internal object LumiPoke {
    const val RESET_AFTER_MILLIS = 20_000L

    data class Reaction(val expression: LumiAvatarExpression, val text: String)

    fun reaction(pokeCount: Int): Reaction = when {
        pokeCount <= 1 -> Reaction(LumiAvatarExpression.SURPRISED, "Eh?! Kaget…")
        pokeCount == 2 -> Reaction(LumiAvatarExpression.SHY, "K-kok diketuk…")
        pokeCount == 3 -> Reaction(LumiAvatarExpression.WINK, "Hehe, kamu iseng ya~")
        pokeCount in 4..5 -> Reaction(LumiAvatarExpression.POUTY, "Udah dong, geli tau!")
        else -> Reaction(LumiAvatarExpression.ANGRY, "Lumi ngambek! >_<")
    }

    /** Consecutive pokes only count while they come within [RESET_AFTER_MILLIS] of each other. */
    fun nextCount(previousCount: Int, lastPokeAt: Long, now: Long): Int =
        if (previousCount > 0 && now - lastPokeAt <= RESET_AFTER_MILLIS) previousCount + 1 else 1
}

/** Greetings for special calendar days and "days together" milestones. */
internal object LumiSpecialDays {
    private val milestoneDays = setOf(7, 30, 100, 200, 365, 500, 730, 1000)

    /** Stable id of the day (yyyyMMdd) used to show each greeting at most once a day. */
    fun dayKey(nowMillis: Long, zone: ZoneId): String {
        val d = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return "%04d%02d%02d".format(d.year, d.monthValue, d.dayOfMonth)
    }

    fun daysTogether(firstMillis: Long?, nowMillis: Long, zone: ZoneId): Int? {
        if (firstMillis == null || firstMillis <= 0L || firstMillis > nowMillis) return null
        val a = Instant.ofEpochMilli(firstMillis).atZone(zone).toLocalDate().toEpochDay()
        val b = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toEpochDay()
        return (b - a).toInt()
    }

    fun message(nowMillis: Long, zone: ZoneId, firstMillis: Long?): String? {
        val date = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val days = daysTogether(firstMillis, nowMillis, zone)
        return when {
            days != null && days in milestoneDays ->
                "Hari ini genap $days hari kita ngobrol bareng! ♡ Makasih sudah menemani Lumi~"
            date.monthValue == 12 && date.dayOfMonth == 31 ->
                "Malam tahun baru! Semoga tahun depan kita makin banyak cerita bareng ✨"
            date.monthValue == 1 && date.dayOfMonth == 1 ->
                "Selamat tahun baru! ♡ Tahun ini Lumi mau temani kamu terus, ya~"
            else -> null
        }
    }
}

/** Which faces the user has seen so far (expression gallery). Stored in app-private preferences. */
internal object LumiExpressionCollection {
    private const val PREFS = "lumi_collection"
    private const val KEY = "seen"
    private const val DAY_KEY = "special_day"

    fun parse(raw: String?): Set<LumiAvatarExpression> =
        raw.orEmpty().split(',').mapNotNull { name -> LumiAvatarExpression.values().firstOrNull { it.name == name.trim() } }.toSet()

    fun serialize(set: Set<LumiAvatarExpression>): String = set.joinToString(",") { it.name }

    fun load(context: Context): Set<LumiAvatarExpression> =
        runCatching { parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)) }
            .getOrDefault(emptySet())

    fun save(context: Context, set: Set<LumiAvatarExpression>) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, serialize(set)).apply() }
    }

    fun specialDayShown(context: Context): String? =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DAY_KEY, null) }.getOrNull()

    fun markSpecialDayShown(context: Context, key: String) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(DAY_KEY, key).apply() }
    }
}
