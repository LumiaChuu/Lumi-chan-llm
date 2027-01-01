package dev.lumia.lumichan

enum class CloudApiProvider(val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    GEMINI("Google Gemini · free tier", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    GROQ("Groq · free tier", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b"),
    CUSTOM("Custom API", "", "");

    companion object {
        fun fromId(value: String): CloudApiProvider =
            entries.firstOrNull { it.name == value } ?: OPENAI
    }
}

/** API credentials are kept only in the encrypted local store, never in UI state or logs. */
data class CloudApiConfig(
    val provider: CloudApiProvider,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    /** Optional second model that is tried once when the main one is unavailable (404, quota, overload). */
    val fallbackModel: String = "",
) {
    fun validate() {
        require(fallbackModel.length <= 200) { "Nama model cadangan terlalu panjang." }
        require(apiKey.isNotBlank()) { "API key wajib diisi." }
        require(model.isNotBlank()) { "Nama model wajib diisi." }
        val normalized = baseUrl.trim().trimEnd('/')
        require(normalized.startsWith("https://", ignoreCase = true)) {
            "Endpoint harus menggunakan HTTPS."
        }
        require(!normalized.contains('?') && !normalized.contains('#')) {
            "Endpoint tidak boleh berisi query atau fragment."
        }
        // java.net.URI throws the checked URISyntaxException (not an
        // IllegalArgumentException) for input such as embedded spaces. Callers
        // report validation failures through IllegalArgumentException, so map it.
        val endpoint = try {
            java.net.URI(normalized)
        } catch (error: java.net.URISyntaxException) {
            throw IllegalArgumentException("Endpoint bukan URL yang valid.", error)
        }
        require(endpoint.scheme.equals("https", ignoreCase = true) &&
            !endpoint.host.isNullOrBlank() && endpoint.userInfo == null) {
            "Endpoint HTTPS harus memiliki host yang valid dan tidak boleh menyertakan kredensial."
        }
        require(normalized.length <= 500) { "Endpoint terlalu panjang." }
    }

    override fun toString(): String =
        "CloudApiConfig(provider=$provider, baseUrl=$baseUrl, model=$model, fallbackModel=$fallbackModel, apiKey=[REDACTED])"

    fun normalized(): CloudApiConfig {
        val trimmedModel = model.trim()
        // Defensive migration for one OpenRouter ID that was seen with an underscore.
        // OpenRouter uses "publisher/model". Note that diagnostic logs used to print
        // "/" as "_" for every model, so an underscore in an old log line does NOT
        // mean the saved ID was malformed; only this exact value is rewritten.
        val normalizedModel = if (
            provider == CloudApiProvider.OPENROUTER &&
            trimmedModel == "nvidia_nemotron-3-ultra-550b-a55b:free"
        ) {
            "nvidia/nemotron-3-ultra-550b-a55b:free"
        } else {
            trimmedModel
        }
        return copy(
            baseUrl = baseUrl.trim().trimEnd('/'),
            model = normalizedModel,
            apiKey = apiKey.trim(),
            fallbackModel = fallbackModel.trim().takeUnless { it == normalizedModel }.orEmpty(),
        )
    }

    fun chatCompletionsUrl(): String {
        validate()
        val base = baseUrl.trim().trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }
}
