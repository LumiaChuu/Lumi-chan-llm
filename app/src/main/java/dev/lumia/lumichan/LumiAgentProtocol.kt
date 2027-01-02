package dev.lumia.lumichan

/**
 * A deliberately small, allow-listed protocol for model-proposed Android actions.
 * Models can suggest an action, but the app never executes it until the user approves.
 *
 * Wire format:
 * <lumi_action>{"tool":"web_search","query":"weather in Depok"}</lumi_action>
 */
data class LumiAgentAction(
    val title: String,
    val description: String,
    val command: LumiCommand,
)

internal data class LumiAgentProposal(
    val visibleText: String,
    val action: LumiAgentAction?,
)

internal object LumiAgentProtocol {
    val MODEL_INSTRUCTIONS = """
        You may request one supported Android action only when it directly helps fulfill the user's request.
        Never claim an action was completed before the user approves it and Android reports success.
        To propose an action, append exactly one final marker with compact JSON:
        <lumi_action>{"tool":"web_search","query":"..."}</lumi_action>
        Allowed tools and fields:
        - web_search: query
        - open_app: app
        - map_search: place
        - navigate: place
        - email_draft: to, subject, body (draft only; never send)
        - set_timer: seconds (1..86400), optional label; opens the Android Clock timer
        - set_reminder: seconds (1..86400), message; saves a one-shot reminder in Lumi's Pengingat list
        Use set_reminder whenever the user asks Lumi to remind/ingatkan them or says "pengingat".
        Use set_timer only when the user explicitly asks for a timer/jalankan timer.
        Do not invent tools, permissions, or results. If an action is unnecessary, answer normally without a marker.
    """.trimIndent()
    private const val OPEN = "<lumi_action>"
    private const val CLOSE = "</lumi_action>"
    private const val MAX_ARGUMENT_CHARS = 500

    fun parseResponse(response: String): LumiAgentProposal {
        val start = response.lastIndexOf(OPEN)
        if (start < 0) return LumiAgentProposal(response.trim(), null)
        val end = response.indexOf(CLOSE, start + OPEN.length)
        if (end < 0) return LumiAgentProposal(response.trim(), null)
        val payload = response.substring(start + OPEN.length, end).trim()
        val action = runCatching { parseAction(payload) }.getOrNull()
        val visible = (response.substring(0, start) + response.substring(end + CLOSE.length)).trim()
        return LumiAgentProposal(visible, action)
    }

 
    private fun parseSeconds(raw: Any?): Int? =
        when (raw) {
            is Number -> raw.toLong().takeIf { raw.toDouble() == it.toDouble() }?.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }?.takeIf { it in 1..86_400 }

    private fun parseAction(payload: String): LumiAgentAction? {
        if (payload.length > 2_048) return null
        val root = CloudSseParser.MiniJsonParser(payload).parse() as? Map<*, *> ?: return null
        fun arg(name: String): String? = (root[name] as? String)
            ?.trim()
            ?.takeIf { it.isNotBlank() && it.length <= MAX_ARGUMENT_CHARS }
        val tool = arg("tool") ?: return null
        val command: LumiCommand
        val title: String
        val description: String
        when (tool) {
            "web_search" -> {
                val query = arg("query") ?: return null
                command = LumiCommand.WebSearch(query)
                title = "Cari di web"
                description = "Buka pencarian web untuk: $query"
            }
            "open_app" -> {
                val app = arg("app") ?: return null
                command = LumiCommand.OpenApp(app)
                title = "Buka aplikasi"
                description = "Buka aplikasi: $app"
            }
            "map_search" -> {
                val place = arg("place") ?: return null
                command = LumiCommand.MapSearch(place, navigate = false)
                title = "Cari lokasi"
                description = "Cari lokasi di peta: $place"
            }
            "navigate" -> {
                val place = arg("place") ?: return null
                command = LumiCommand.MapSearch(place, navigate = true)
                title = "Mulai navigasi"
                description = "Buka navigasi menuju: $place"
            }
            "email_draft" -> {
                val address = arg("to") ?: return null
                val subject = (arg("subject") ?: "").take(160)
                val body = (arg("body") ?: "").take(2_000)
                if (!address.matches(Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE))) return null
                command = LumiCommand.EmailDraft(address, subject, body)
                title = "Siapkan draft email"
                description = "Buka draft email ke $address. Email tidak akan dikirim otomatis."
            }
            "set_timer" -> {
                // JSON models normally emit numeric fields as numbers, not strings.
                // Accept both representations while rejecting fractional/out-of-range values.
                val seconds = parseSeconds(root["seconds"]) ?: return null
                command = LumiCommand.SetTimer(seconds, arg("label"))
                title = "Pasang timer"
                description = "Pasang timer selama $seconds detik."
            }
            "set_reminder" -> {
                val seconds = parseSeconds(root["seconds"]) ?: return null
                val message = arg("message") ?: return null
                command = LumiCommand.Reminder(
                    triggerAtMillis = System.currentTimeMillis() + seconds * 1_000L,
                    message = message,
                )
                title = "Simpan pengingat Lumi"
                description = "Ingatkan setelah $seconds detik: $message"
            }
            "save_note" -> {
                val note = arg("text") ?: return null
                command = LumiCommand.Note(note)
                title = "Simpan catatan"
                description = "Simpan catatan: $note"
            }
            else -> return null
        }
        return LumiAgentAction(title, description, command)
    }
}
