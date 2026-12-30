package dev.lumia.lumichan

import android.content.Context
import dev.lumia.lumichan.avatar.LumiAvatarExpression
import java.time.ZoneId

/** Small offline "anime" interactions: omikuji fortune, rock-paper-scissors and a nickname for the user. */
internal object LumiFunCommands {
    sealed interface NicknameChange {
        data class Set(val name: String) : NicknameChange
        data object Clear : NicknameChange
    }

    data class Result(
        val reply: String,
        val expression: LumiAvatarExpression? = null,
        val nickname: NicknameChange? = null,
        val status: String = "Lumi bermain",
    )

    enum class Hand(val label: String) { BATU("batu"), GUNTING("gunting"), KERTAS("kertas") }

    private val omikujiRegex = Regex("^(omikuji|ramalan(\\s+hari\\s+ini)?|ramal\\s+aku)[\\s!.?]*$", RegexOption.IGNORE_CASE)
    private val suitRegex = Regex("^(main\\s+)?suit\\s+(batu|gunting|kertas)[\\s!.?]*$", RegexOption.IGNORE_CASE)
    private val nameRegex = Regex("^panggil\\s+(aku|saya|ku)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val clearNameRegex = Regex("^(hapus|lupakan)\\s+panggilan[\\s!.?]*$", RegexOption.IGNORE_CASE)

    const val MAX_NICKNAME = 24

    /** Letters, digits, spaces and . _ - only; anything else would be a prompt-injection surface. */
    fun sanitizeNickname(raw: String): String? {
        val cleaned = raw.trim().trim('.', '!', '?', ' ')
            .filter { it.isLetterOrDigit() || it == ' ' || it == '.' || it == '_' || it == '-' }
            .replace(Regex("\\s+"), " ").trim()
        return cleaned.takeIf { it.isNotEmpty() }?.take(MAX_NICKNAME)
    }

    fun handle(text: String, nowMillis: Long, zone: ZoneId, lumiHandIndex: Int): Result? {
        val t = text.trim()
        if (omikujiRegex.matches(t)) return omikuji(nowMillis, zone)
        suitRegex.matchEntire(t)?.let { m ->
            val player = Hand.values().first { it.label == m.groupValues[2].lowercase() }
            return suit(player, Hand.values()[Math.floorMod(lumiHandIndex, 3)])
        }
        if (clearNameRegex.matches(t)) {
            return Result("Oke, Lumi nggak pakai panggilan khusus lagi. Tapi kalau kamu mau, bilang aja ya~", nickname = NicknameChange.Clear, status = "Panggilan dihapus")
        }
        nameRegex.matchEntire(t)?.let { m ->
            val name = sanitizeNickname(m.groupValues[2])
                ?: return Result("Hmm, namanya belum bisa Lumi pakai. Coba pakai huruf dan angka saja ya~", LumiAvatarExpression.CONFUSED)
            return Result("Siap! Mulai sekarang Lumi panggil kamu $name ♡", LumiAvatarExpression.SHY, NicknameChange.Set(name), "Panggilan disimpan")
        }
        return null
    }

    fun suit(player: Hand, lumi: Hand): Result {
        val beats = mapOf(Hand.BATU to Hand.GUNTING, Hand.GUNTING to Hand.KERTAS, Hand.KERTAS to Hand.BATU)
        val head = "Kamu ${player.label}, Lumi ${lumi.label}! "
        return when {
            player == lumi -> Result(head + "Seri! Sekali lagi yuk~", LumiAvatarExpression.SURPRISED, status = "Suit: seri")
            beats[player] == lumi -> Result(head + "Aaa kamu menang… curang ya! Lumi ngambek dikit >_<", LumiAvatarExpression.POUTY, status = "Suit: kamu menang")
            else -> Result(head + "Lumi menang! Yeay~ ♡", LumiAvatarExpression.LAUGHING, status = "Suit: Lumi menang")
        }
    }

    private val fortunes = listOf(
        "Dai-kichi (keberuntungan besar)" to "Hari ini hampir semua berjalan mulus. Berani mulai hal baru ya!",
        "Kichi (beruntung)" to "Ada kabar baik kecil yang menunggumu. Tetap ramah ke siapa pun.",
        "Chu-kichi (cukup beruntung)" to "Hari yang stabil. Kerjakan satu hal penting dulu, sisanya menyusul.",
        "Sho-kichi (sedikit beruntung)" to "Pelan-pelan saja, hasilnya manis kalau sabar.",
        "Sue-kichi (beruntung nanti)" to "Hari ini biasa saja, tapi usahamu akan terasa beberapa hari lagi.",
        "Kyo (kurang beruntung)" to "Hati-hati dan jangan terburu-buru. Istirahat cukup, besok lebih baik!",
    )
    private val colors = listOf("ungu", "merah muda", "biru langit", "putih", "hijau mint", "kuning", "oranye")
    private val items = listOf("minuman hangat", "buku kecil", "earphone", "payung lipat", "camilan manis", "kaus kaki lucu", "bintang di langit malam")

    fun omikuji(nowMillis: Long, zone: ZoneId): Result {
        val seed = LumiSpecialDays.dayKey(nowMillis, zone).toInt()
        val (level, advice) = fortunes[Math.floorMod(seed, fortunes.size)]
        val color = colors[Math.floorMod(seed / 7, colors.size)]
        val item = items[Math.floorMod(seed / 13, items.size)]
        val expr = if (fortunes.indexOfFirst { it.first == level } <= 1) LumiAvatarExpression.EXCITED else LumiAvatarExpression.WINK
        return Result(
            "Omikuji hari ini: $level ✨\n$advice\nWarna keberuntungan: $color. Barang keberuntungan: $item.\n(Ini cuma hiburan ya~)",
            expr,
            status = "Omikuji Lumi",
        )
    }
}

internal object LumiNicknameStore {
    private const val PREFS = "lumi_nickname"

    fun load(context: Context): String? = runCatching {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("name", null)
    }.getOrNull()?.let(LumiFunCommands::sanitizeNickname)

    fun save(context: Context, name: String?) {
        runCatching {
            val e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            if (name == null) e.remove("name") else e.putString("name", name)
            e.apply()
        }
    }

    fun hint(name: String?): String? = name?.let { "Panggil pengguna dengan \"$it\" sesekali, secara natural sesuai tingkat kedekatan." }
}
