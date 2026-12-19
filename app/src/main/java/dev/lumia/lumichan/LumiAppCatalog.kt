package dev.lumia.lumichan

import java.util.Locale

/** Known apps and their likely package names for Indonesian/English commands. */
internal data class LumiAppTarget(
    val packages: List<String>,
    val labels: List<String>,
)

internal object LumiAppCatalog {
    private val targets: Map<String, LumiAppTarget> = mapOf(
        "whatsapp" to LumiAppTarget(listOf("com.whatsapp", "com.whatsapp.w4b"), listOf("whatsapp")),
        "wa" to LumiAppTarget(listOf("com.whatsapp", "com.whatsapp.w4b"), listOf("whatsapp")),
        "telegram" to LumiAppTarget(listOf("org.telegram.messenger"), listOf("telegram")),
        "instagram" to LumiAppTarget(listOf("com.instagram.android"), listOf("instagram")),
        "ig" to LumiAppTarget(listOf("com.instagram.android"), listOf("instagram")),
        "youtube" to LumiAppTarget(listOf("com.google.android.youtube"), listOf("youtube")),
        "yt" to LumiAppTarget(listOf("com.google.android.youtube"), listOf("youtube")),
        "spotify" to LumiAppTarget(listOf("com.spotify.music"), listOf("spotify")),
        "tiktok" to LumiAppTarget(
            listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            listOf("tiktok"),
        ),
        "chrome" to LumiAppTarget(listOf("com.android.chrome"), listOf("chrome")),
        "browser" to LumiAppTarget(listOf("com.android.chrome"), listOf("browser", "chrome", "internet")),
        "gmail" to LumiAppTarget(listOf("com.google.android.gm"), listOf("gmail")),
        "email" to LumiAppTarget(listOf("com.google.android.gm"), listOf("gmail", "email")),
        "maps" to LumiAppTarget(listOf("com.google.android.apps.maps"), listOf("maps")),
        "google maps" to LumiAppTarget(listOf("com.google.android.apps.maps"), listOf("maps")),
        "kamera" to LumiAppTarget(
            listOf("com.android.camera", "com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.miui.camera"),
            listOf("camera", "kamera"),
        ),
        "camera" to LumiAppTarget(
            listOf("com.android.camera", "com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.miui.camera"),
            listOf("camera", "kamera"),
        ),
        "galeri" to LumiAppTarget(
            listOf("com.google.android.apps.photos", "com.miui.gallery", "com.sec.android.gallery3d", "com.coloros.gallery3d"),
            listOf("gallery", "galeri", "photos"),
        ),
        "gallery" to LumiAppTarget(
            listOf("com.google.android.apps.photos", "com.miui.gallery", "com.sec.android.gallery3d", "com.coloros.gallery3d"),
            listOf("gallery", "galeri", "photos"),
        ),
        "kalkulator" to LumiAppTarget(
            listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator"),
            listOf("calculator", "kalkulator"),
        ),
        "calculator" to LumiAppTarget(
            listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator"),
            listOf("calculator", "kalkulator"),
        ),
        "jam" to LumiAppTarget(
            listOf("com.google.android.deskclock", "com.android.deskclock", "com.miui.clock"),
            listOf("clock", "jam"),
        ),
        "clock" to LumiAppTarget(
            listOf("com.google.android.deskclock", "com.android.deskclock", "com.miui.clock"),
            listOf("clock", "jam"),
        ),
        "alarm" to LumiAppTarget(
            listOf("com.google.android.deskclock", "com.android.deskclock", "com.miui.clock"),
            listOf("clock", "jam", "alarm"),
        ),
        "pengaturan" to LumiAppTarget(listOf("com.android.settings"), listOf("settings", "pengaturan", "setelan")),
        "setelan" to LumiAppTarget(listOf("com.android.settings"), listOf("settings", "pengaturan", "setelan")),
        "settings" to LumiAppTarget(listOf("com.android.settings"), listOf("settings", "pengaturan", "setelan")),
        "play store" to LumiAppTarget(listOf("com.android.vending"), listOf("play store", "playstore")),
        "playstore" to LumiAppTarget(listOf("com.android.vending"), listOf("play store", "playstore")),
        "discord" to LumiAppTarget(listOf("com.discord"), listOf("discord")),
        "facebook" to LumiAppTarget(listOf("com.facebook.katana"), listOf("facebook")),
        "fb" to LumiAppTarget(listOf("com.facebook.katana"), listOf("facebook")),
        "twitter" to LumiAppTarget(listOf("com.twitter.android"), listOf("twitter", "x")),
        "x" to LumiAppTarget(listOf("com.twitter.android"), listOf("twitter", "x")),
        "line" to LumiAppTarget(listOf("jp.naver.line.android"), listOf("line")),
        "shopee" to LumiAppTarget(listOf("com.shopee.id"), listOf("shopee")),
        "gojek" to LumiAppTarget(listOf("com.gojek.app"), listOf("gojek")),
        "grab" to LumiAppTarget(listOf("com.grab.pax"), listOf("grab")),
        "netflix" to LumiAppTarget(listOf("com.netflix.mediaclient"), listOf("netflix")),
        "zoom" to LumiAppTarget(listOf("us.zoom.videomeetings"), listOf("zoom")),
        "capcut" to LumiAppTarget(listOf("com.lemon.lvoverseas", "com.lemon.lv"), listOf("capcut")),
        "canva" to LumiAppTarget(listOf("com.canva.editor"), listOf("canva")),
        "files" to LumiAppTarget(
            listOf("com.google.android.documentsui", "com.android.documentsui", "com.miui.fileexplorer"),
            listOf("files", "berkas", "file manager"),
        ),
        "berkas" to LumiAppTarget(
            listOf("com.google.android.documentsui", "com.android.documentsui", "com.miui.fileexplorer"),
            listOf("files", "berkas", "file manager"),
        ),
        "file manager" to LumiAppTarget(
            listOf("com.google.android.documentsui", "com.android.documentsui", "com.miui.fileexplorer"),
            listOf("files", "berkas", "file manager"),
        ),
        "kalender" to LumiAppTarget(
            listOf("com.google.android.calendar", "com.android.calendar"),
            listOf("calendar", "kalender"),
        ),
        "calendar" to LumiAppTarget(
            listOf("com.google.android.calendar", "com.android.calendar"),
            listOf("calendar", "kalender"),
        ),
        "kontak" to LumiAppTarget(
            listOf("com.google.android.contacts", "com.android.contacts"),
            listOf("contacts", "kontak"),
        ),
        "contacts" to LumiAppTarget(
            listOf("com.google.android.contacts", "com.android.contacts"),
            listOf("contacts", "kontak"),
        ),
        "telepon" to LumiAppTarget(
            listOf("com.google.android.dialer", "com.android.dialer"),
            listOf("phone", "telepon", "dialer"),
        ),
        "phone" to LumiAppTarget(
            listOf("com.google.android.dialer", "com.android.dialer"),
            listOf("phone", "telepon", "dialer"),
        ),
    )

    fun lookup(query: String): LumiAppTarget? {
        val normalized = query.trim().lowercase(Locale.ROOT)
            .replace(Regex("""\s+"""), " ")
            .removePrefix("aplikasi ")
            .trim()
        if (normalized.isEmpty()) return null
        targets[normalized]?.let { return it }
        // Allow natural extra words such as "whatsapp bisnis" or "aplikasi youtube".
        return targets.entries
            .filter { (key, _) -> key.length >= 3 && (normalized.startsWith("$key ") || normalized.endsWith(" $key")) }
            .maxByOrNull { it.key.length }
            ?.value
    }

    fun isKnown(query: String): Boolean = lookup(query) != null
}
