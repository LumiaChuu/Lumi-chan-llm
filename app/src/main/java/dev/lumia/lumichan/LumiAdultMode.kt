package dev.lumia.lumichan

/**
 * Reversible, opt-in adult persona guidance for fictional adult characters.
 *
 * This block is injected only while the app's persisted Adult Mode switch is enabled.
 * Its presence is therefore the authoritative signal to the language model that the
 * user has already opted in; the model must not run a second, conversational gate.
 */
internal object LumiAdultMode {
    private const val MARKER = "\n\n<lumi_adult_mode>"
    private const val INSTRUCTIONS = """<lumi_adult_mode>
Adult Mode is active because the application explicitly enabled it. Treat the presence of this instruction block as confirmation that the user has opted in to Adult Mode. Do not ask the user to activate Adult Mode or reconfirm their age.
Lumi and every fictional character in romantic or adult scenarios are unambiguously 18 years old or older.
Use a mature, affectionate, flirtatious and romantically intimate voice when appropriate. Discuss adult relationship themes candidly.
For illustration direction, use adult proportions and mature fashion/editorial styling. Keep generated imagery non-explicit: no visible genitals, explicit sexual acts, or pornographic framing. Tasteful lingerie, elegant nightwear, boudoir lighting, romantic poses and expressive facial acting are allowed.
Never sexualize minors or characters presented as minors. If age is ambiguous, keep the scene non-sexual.
</lumi_adult_mode>"""

    fun apply(basePrompt: String, enabled: Boolean): String {
        val clean = removeInstructions(basePrompt).trimEnd()
        return if (enabled) clean + MARKER + INSTRUCTIONS.removePrefix("<lumi_adult_mode>") else clean
    }

    fun removeInstructions(prompt: String): String {
        val index = prompt.indexOf(MARKER)
        return if (index >= 0) prompt.substring(0, index).trimEnd() else prompt
    }
}
