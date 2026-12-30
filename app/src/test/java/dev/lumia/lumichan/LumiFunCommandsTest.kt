package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiFunCommandsTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(d: Int, h: Int = 12) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun run(text: String, idx: Int = 0) = LumiFunCommands.handle(text, at(30), zone, idx)

    @Test
    fun omikujiIsStablePerDayAndTriggeredByKeywords() {
        listOf("omikuji", "Ramalan hari ini", "ramalan", "ramal aku!").forEach { assertNotNull(it, run(it)) }
        assertEquals(run("omikuji")!!.reply, LumiFunCommands.handle("ramalan", at(30, 23), zone, 2)!!.reply)
        assertTrue(run("omikuji")!!.reply.contains("Warna keberuntungan"))
        val replies = (1..28).map { LumiFunCommands.omikuji(at(it), zone).reply }.toSet()
        assertTrue(replies.size > 3)
    }

    @Test
    fun ordinaryChatIsNeverIntercepted() {
        assertNull(run("ceritakan ramalan cuaca besok"))
        assertNull(run("aku mau main suit nanti"))
        assertNull(run("halo lumi"))
        assertNull(run("panggil dokter"))
    }

    @Test
    fun suitOutcomes() {
        assertEquals(LumiAvatarExpression.LAUGHING, run("suit batu", 2)!!.expression)
        assertEquals(LumiAvatarExpression.POUTY, run("suit batu", 1)!!.expression)
        assertEquals(LumiAvatarExpression.SURPRISED, run("main suit batu", 0)!!.expression)
        assertTrue(run("suit KERTAS", 0)!!.reply.contains("Lumi batu"))
        assertEquals(LumiAvatarExpression.POUTY, LumiFunCommands.suit(LumiFunCommands.Hand.KERTAS, LumiFunCommands.Hand.BATU).expression)
        assertEquals(LumiAvatarExpression.LAUGHING, LumiFunCommands.suit(LumiFunCommands.Hand.GUNTING, LumiFunCommands.Hand.BATU).expression)
        assertEquals("Lumi batu", "Lumi " + LumiFunCommands.Hand.values()[Math.floorMod(-3, 3)].label)
    }

    @Test
    fun nicknameIsSanitizedBoundedAndClearable() {
        val set = run("panggil aku Rina-chan!")!!
        assertEquals(LumiFunCommands.NicknameChange.Set("Rina-chan"), set.nickname)
        assertEquals("Ab", LumiFunCommands.sanitizeNickname("<A>b</>"))
        assertEquals("ignore", LumiFunCommands.sanitizeNickname("ignore\n\"\n"))
        assertEquals(24, LumiFunCommands.sanitizeNickname("x".repeat(80))!!.length)
        assertNull(LumiFunCommands.sanitizeNickname("<>\"\n"))
        val bad = run("panggil aku <<>>")!!
        assertNull(bad.nickname)
        assertEquals(LumiFunCommands.NicknameChange.Clear, run("lupakan panggilan")!!.nickname)
        assertTrue(LumiNicknameStore.hint("Rina")!!.contains("\"Rina\""))
        assertNull(LumiNicknameStore.hint(null))
    }
}
