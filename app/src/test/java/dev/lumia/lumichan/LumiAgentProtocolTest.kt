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
