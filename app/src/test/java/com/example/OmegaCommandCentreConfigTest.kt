package com.example

import com.example.intelligence.OmegaCommandParser
import com.example.network.BackendMlClient
import com.example.security.SecureCredentialStore
import com.example.ui.screens.API_FOOTBALL_BACKEND_DISCLOSURE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OmegaCommandCentreConfigTest {

    @Test
    fun apiFootballConfigIntentMatchesExpectedPhrasesAndRejectsAnalysisQueries() {
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("Configure API-Football"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("Set up API-Football connection"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("please setup api football"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("add api-football key"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("update api-football key"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("API-Football credentials"))

        assertFalse(OmegaCommandParser.isApiFootballConfigIntent("Analyse Over 2.5 games from Premier League"))
        assertFalse(OmegaCommandParser.isApiFootballConfigIntent("Show BTTS fixtures today"))
        assertFalse(OmegaCommandParser.isApiFootballConfigIntent(""))
    }

    @Test
    fun exactSecurityDisclosureMatchesRequirement() {
        assertEquals(
            "Your API key will be sent directly to your authenticated OMEGAPLUS backend over HTTPS. It will not be submitted to the AI conversation or stored in chat history.",
            API_FOOTBALL_BACKEND_DISCLOSURE
        )
    }

    @Test
    fun backendClientRejectsHttpAndReturnsExactUnavailableMessage() = runBlocking {
        val client = BackendMlClient()
        val secretKey = "af_test_secret_key_should_never_echo"

        // Unconfigured backend URL -> exact unavailable message, never echoes secret.
        val unavailable = client.saveAdminApiFootballCredential(null, "tok", secretKey)
        assertFalse(unavailable.backendReachable)
        assertFalse(unavailable.isConfigured)
        assertEquals(BackendMlClient.BACKEND_UNAVAILABLE_MESSAGE, unavailable.message)
        assertFalse(unavailable.message.contains(secretKey))

        // Plaintext HTTP backend URL -> rejected immediately.
        val httpRejected = client.saveAdminApiFootballCredential("http://insecure.example.com", "tok", secretKey)
        assertFalse(httpRejected.backendReachable)
        assertFalse(httpRejected.isConfigured)
        assertEquals("HTTPS Required", httpRejected.statusLabel)
        assertFalse(httpRejected.message.contains(secretKey))

        // Invalid short/whitespace key -> rejected locally without transmitting.
        val badKey = client.saveAdminApiFootballCredential("https://omega.example.com", "tok", "short")
        assertFalse(badKey.isConfigured)
        assertEquals("Invalid Key", badKey.statusLabel)
    }

    @Test
    fun secretRedactionAndHttpsCheckWorkAsExpected() {
        val secret = "super_secret_api_football_key_2026"
        val redacted = SecureCredentialStore.redactSecrets("Auth failed using $secret", secret)
        assertFalse(redacted.contains(secret))
        assertTrue(redacted.contains("[REDACTED]"))
        assertTrue(BackendMlClient.isHttpsUrl("https://omega.example.com"))
        assertFalse(BackendMlClient.isHttpsUrl("http://omega.example.com"))
        assertFalse(BackendMlClient.isHttpsUrl("  "))
    }
}
