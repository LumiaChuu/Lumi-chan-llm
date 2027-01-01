package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAdultModeTest {
    @Test
    fun enabledPromptTreatsInjectedModeAsConfirmedAndDoesNotAskAgain() {
        val prompt = LumiAdultMode.apply("base persona", enabled = true)

        assertTrue(prompt.contains("Adult Mode is active because the application explicitly enabled it."))
        assertTrue(prompt.contains("Do not ask the user to activate Adult Mode or reconfirm their age."))
        assertFalse(prompt.contains("only after the user explicitly opts in and confirms"))
    }

    @Test
    fun disabledPromptRemovesAdultInstructions() {
        val prompt = LumiAdultMode.apply(
            "base persona\n\n<lumi_adult_mode>old instructions</lumi_adult_mode>",
            enabled = false,
        )

        assertEquals("base persona", prompt)
        assertFalse(prompt.contains("<lumi_adult_mode>"))
    }
}
