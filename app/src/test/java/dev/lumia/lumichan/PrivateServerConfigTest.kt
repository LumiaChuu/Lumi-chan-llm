package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PrivateServerConfigTest {
    private fun server(url: String, key: String = "") =
        CloudApiConfig(CloudApiProvider.PRIVATE_SERVER, url, "qwen2.5-vl-7b-instruct-abliterated", key)

    private fun assertRejected(config: CloudApiConfig, expectedPart: String? = null) {
        try {
            config.validate()
            fail("expected rejection of ${config.baseUrl}")
        } catch (error: IllegalArgumentException) {
            if (expectedPart != null) assertTrue(error.message, error.message!!.contains(expectedPart))
        }
    }

    @Test
    fun presetIsValidWithoutApiKey() {
        val config = server(CloudApiProvider.PRIVATE_SERVER.defaultBaseUrl)
        config.validate()
        assertEquals("http://192.168.1.10:8080/v1/chat/completions", config.chatCompletionsUrl())
    }

    @Test
    fun privateAddressesAreAllowedOverHttp() {
        listOf(
            "http://10.0.0.5:8080/v1",
            "http://127.0.0.1:8080/v1",
            "http://localhost:8080/v1",
            "http://172.16.0.1/v1",
            "http://172.31.255.254/v1",
            "http://192.168.0.20:11434/v1",
            "http://100.64.0.1:8080/v1",
            "http://100.127.1.2:8080/v1",
            "http://[::1]:8080/v1",
            "http://[fd12:3456::1]:8080/v1",
        ).forEach { server(it).validate() }
    }

    @Test
    fun publicOrNamedHostsAreRejectedOverHttp() {
        listOf(
            "http://8.8.8.8/v1",
            "http://example.com/v1",
            "http://192.168.1.10.evil.com/v1",
            "http://172.32.0.1/v1",
            "http://172.15.0.1/v1",
            "http://100.128.0.1/v1",
            "http://192.169.1.1/v1",
            "http://010.0.0.1/v1",
            "http://192.168.001.010/v1",
            "http://300.1.1.1/v1",
            "http://[2001:db8::1]/v1",
        ).forEach { assertRejected(server(it), "jaringan lokal") }
    }

    @Test
    fun httpsToAnyHostStillWorksForPrivateServer() {
        server("https://my-server.example.com/v1").validate()
    }

    @Test
    fun credentialsInUrlAreRejected() {
        assertRejected(server("http://user:pw@192.168.1.10/v1"), "kredensial")
    }

    @Test
    fun otherProvidersStillRequireHttpsAndKey() {
        assertRejected(
            CloudApiConfig(CloudApiProvider.OPENAI, "http://192.168.1.10/v1", "gpt-4o-mini", "k"),
            "HTTPS",
        )
        assertRejected(CloudApiConfig(CloudApiProvider.OPENAI, "https://api.openai.com/v1", "gpt-4o-mini", ""), "API key")
        assertRejected(CloudApiConfig(CloudApiProvider.CUSTOM, "http://localhost/v1", "m", "k"), "HTTPS")
    }

    @Test
    fun hostCheckHandlesGarbage() {
        assertFalse(CloudApiConfig.isPrivateNetworkHost(null))
        assertFalse(CloudApiConfig.isPrivateNetworkHost(""))
        assertFalse(CloudApiConfig.isPrivateNetworkHost("1.2.3"))
        assertFalse(CloudApiConfig.isPrivateNetworkHost("10.0.0.1.5"))
        assertTrue(CloudApiConfig.isPrivateNetworkHost("LOCALHOST"))
    }
}
