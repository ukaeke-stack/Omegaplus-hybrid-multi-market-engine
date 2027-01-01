package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.security.SecureCredentialStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OmegaCredentialStoreTest {

    @Test
    fun testApiFootballKeyRejectedLocallyAndBackendTokenStoredSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        val afSecret = "test-api-football-key-9876"
        val bearerToken = "omega_backend_bearer_token_4321"

        // API-Football API keys must NEVER be stored locally on Android.
        assertFalse(store.saveApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL, afSecret))
        assertFalse(store.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL))
        assertNull(store.getApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL))

        // Backend bearer token may be stored in local secure store.
        assertTrue(store.saveBackendAuthToken(bearerToken))
        assertEquals(bearerToken, store.getBackendAuthToken())
        assertEquals("••••••••4321", store.getMaskedPreview(SecureCredentialStore.PROVIDER_BACKEND_TOKEN))

        val redacted = SecureCredentialStore.redactSecrets("Failed with header $afSecret", afSecret)
        assertFalse(redacted.contains(afSecret))
        assertTrue(redacted.contains("[REDACTED]"))

        store.saveBackendAuthToken("")
        assertNull(store.getBackendAuthToken())
    }

    @Test
    fun testBackendProxyRequiresHttps() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)

        assertFalse("HTTP proxy URL must be rejected", store.saveBackendProxyUrl("http://insecure.example.com"))
        assertTrue("HTTPS proxy URL must be accepted", store.saveBackendProxyUrl("https://secure.example.com/"))
        assertEquals("https://secure.example.com", store.getBackendProxyUrl())
        assertTrue(store.saveBackendProxyUrl(""))
        assertEquals(SecureCredentialStore.DEFAULT_BACKEND_BASE_URL, store.getBackendProxyUrl())
    }
}
