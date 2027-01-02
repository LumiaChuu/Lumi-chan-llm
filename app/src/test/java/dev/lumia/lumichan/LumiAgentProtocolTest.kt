package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LumiAgentProtocolTest {
    @Test
    fun extractsAllowedWebSearchProposalAndHidesProtocolPayload() {
        val result = LumiAgentProtocol.parseResponse(
            """Aku bisa mencari itu. <lumi_action>{"tool":"web_search","query":"harga beras hari ini"}</lumi_action>""",
        )
        assertEquals("Aku bisa mencari itu.", result.visibleText)
        assertEquals(LumiCommand.WebSearch("harga beras hari ini"), result.action?.command)
    }

    @Test
    fun parsesNavigationAndEmailDraftAsApprovalOnlyActions() {
        val navigation = LumiAgentProtocol.parseResponse(
            """<lumi_action>{"tool":"navigate","place":"Stasiun Depok Baru"}</lumi_action>""",
        )
        assertEquals(LumiCommand.MapSearch("Stasiun Depok Baru", true), navigation.action?.command)

        val email = LumiAgentProtocol.parseResponse(
            """<lumi_action>{"tool":"email_draft","to":"test@example.com","subject":"Halo","body":"Tes"}</lumi_action>""",
        )
        assertEquals(
            LumiCommand.EmailDraft("test@example.com", "Halo", "Tes"),
            email.action?.command,
        )
    }


    @Test
    fun parsesTimerSecondsAsJsonNumberAndString() {
        val numeric = LumiAgentProtocol.parseResponse(
            """<lumi_action>{"tool":"set_timer","seconds":60,"label":"Pengingat ngerokok"}</lumi_action>""",
        )
        assertEquals(
            LumiCommand.SetTimer(60, "Pengingat ngerokok"),
            numeric.action?.command,
        )

        val stringValue = LumiAgentProtocol.parseResponse(
            """<lumi_action>{"tool":"set_timer","seconds":"60","label":"Tes"}</lumi_action>""",
        )
        assertEquals(LumiCommand.SetTimer(60, "Tes"), stringValue.action?.command)
    }


    @Test
    fun parsesReminderActionIntoLumiPengingat() {
        val result = LumiAgentProtocol.parseResponse(
            """<lumi_action>{"tool":"set_reminder","seconds":60,"message":"Aku akan ngerokok"}</lumi_action>""",
        )
        val reminder = result.action?.command as? LumiCommand.Reminder
        assertEquals("Aku akan ngerokok", reminder?.message)
        assertEquals(true, reminder != null && reminder.triggerAtMillis > System.currentTimeMillis())
    }

    @Test
    fun rejectsFractionalAndOutOfRangeTimerSeconds() {
        listOf("0", "86401", "60.5", "\"60 detik\"").forEach { seconds ->
            val result = LumiAgentProtocol.parseResponse(
                """<lumi_action>{"tool":"set_timer","seconds":$seconds}</lumi_action>""",
            )
            assertNull(result.action)
        }
    }

    @Test
    fun rejectsUnknownToolsMalformedPayloadAndOversizedArguments() {
        assertNull(
            LumiAgentProtocol.parseResponse(
                """<lumi_action>{"tool":"delete_files","path":"/"}</lumi_action>""",
            ).action,
        )
        assertNull(
            LumiAgentProtocol.parseResponse(
                """<lumi_action>{"tool":"web_search","query":</lumi_action>""",
            ).action,
        )
        assertNull(
            LumiAgentProtocol.parseResponse(
                """<lumi_action>{"tool":"web_search","query":"${"x".repeat(501)}"}</lumi_action>""",
            ).action,
        )
    }

    @Test
    fun leavesOrdinaryTextUntouched() {
        val result = LumiAgentProtocol.parseResponse("Jawaban biasa tanpa pemanggilan alat.")
        assertEquals("Jawaban biasa tanpa pemanggilan alat.", result.visibleText)
        assertNull(result.action)
    }
}
