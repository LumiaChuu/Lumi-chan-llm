package dev.lumia.lumichan

enum class CloudApiProvider(val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
    PRIVATE_SERVER("Server pribadi (PC)", "http://192.168.1.10:8080/v1", "qwen2.5-vl-7b-instruct-abliterated"),
    CUSTOM("Custom API", "", "");

    /** Only the private-server provider may use plain http, and only toward local/private addresses. */
    val allowsPrivateHttp: Boolean get() = this == PRIVATE_SERVER

    /** A self-hosted llama-server usually runs without an API key. */
    val apiKeyOptional: Boolean get() = this == PRIVATE_SERVER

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
) {
    fun validate() {
        require(provider.apiKeyOptional || apiKey.isNotBlank()) { "API key wajib diisi." }
        require(model.isNotBlank()) { "Nama model wajib diisi." }
        val normalized = baseUrl.trim().trimEnd('/')
        val isHttps = normalized.startsWith("https://", ignoreCase = true)
        val isHttp = normalized.startsWith("http://", ignoreCase = true)
        require(isHttps || (provider.allowsPrivateHttp && isHttp)) {
            if (provider.allowsPrivateHttp) "Endpoint harus http:// atau https://." else "Endpoint harus menggunakan HTTPS."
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
        require(!endpoint.host.isNullOrBlank() && endpoint.userInfo == null) {
            "Endpoint harus memiliki host yang valid dan tidak boleh menyertakan kredensial."
        }
        if (endpoint.scheme.equals("http", ignoreCase = true)) {
            require(isPrivateNetworkHost(endpoint.host)) {
                "Server pribadi dengan http:// hanya boleh memakai alamat jaringan lokal " +
                    "(contoh 192.168.x.x, 10.x.x.x, 172.16–31.x.x, 100.64–127.x.x, atau localhost). " +
                    "Untuk alamat lain gunakan https://."
            }
        }
        require(normalized.length <= 500) { "Endpoint terlalu panjang." }
    }

    companion object {
        private val octet = Regex("0|[1-9][0-9]{0,2}")

        /**
         * True only for IP literals in private/loopback ranges (and "localhost"). DNS names are rejected on
         * purpose, so a plain-http request can never be steered to a public host by DNS tricks. Octets with
         * leading zeros are rejected because some resolvers read them as octal.
         */
        internal fun isPrivateNetworkHost(host: String?): Boolean {
            val value = host?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
            if (value == "localhost" || value == "[::1]") return true
            if (value.startsWith("[f") && value.endsWith("]") && value.contains(':')) {
                // Unique-local IPv6 (fc00::/7).
                return value.startsWith("[fc") || value.startsWith("[fd")
            }
            val parts = value.split('.')
            if (parts.size != 4 || parts.any { !octet.matches(it) }) return false
            val n = parts.map { it.toInt() }
            if (n.any { it > 255 }) return false
            return when {
                n[0] == 10 || n[0] == 127 -> true
                n[0] == 192 && n[1] == 168 -> true
                n[0] == 172 && n[1] in 16..31 -> true
                n[0] == 100 && n[1] in 64..127 -> true
                else -> false
            }
        }
    }

    override fun toString(): String =
        "CloudApiConfig(provider=$provider, baseUrl=$baseUrl, model=$model, apiKey=[REDACTED])"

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
        )
    }

    fun chatCompletionsUrl(): String {
        validate()
        val base = baseUrl.trim().trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }
}
