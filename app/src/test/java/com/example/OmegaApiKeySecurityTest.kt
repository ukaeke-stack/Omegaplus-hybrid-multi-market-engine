package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.intelligence.OmegaCommandParser
import com.example.network.ApiFootballClient
import com.example.network.BackendMlClient
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Automated Android security tests verifying the API-Football backend-only architecture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OmegaApiKeySecurityTest {

    @Test
    fun apiFootballKeyCannotBeStoredLocallyInPrefsOrKeystore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        val rawKey = "af_prod_secret_should_never_persist_9999"

        val saved = store.saveApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL, rawKey)
        assertFalse("Android must refuse local persistence of API-Football keys", saved)
        assertFalse(store.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL))
        assertNull(store.getApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL))

        // Confirm raw key does not appear anywhere in SharedPreferences dump
        val prefs = context.getSharedPreferences("omegaplus_secure_prefs", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.joinToString(" ").contains(rawKey))
    }

    @Test
    fun apiFootballClientNeverCallsDirectHostOrSendsHttpProxy() = runTest {
        val client = ApiFootballClient()
        val key = "af_must_not_leave_directly_1234"

        // Blank proxy -> blocked (never falls back to v3.football.api-sports.io)
        val noProxyStatus = client.testStatus(apiKey = key, proxyBaseUrl = null, proxyBearerToken = null)
        assertFalse(noProxyStatus.isSuccess)
        assertTrue(noProxyStatus.message.contains("fixture service", ignoreCase = true))

        // Plain HTTP proxy -> blocked
        val httpProxyStatus = client.testStatus(apiKey = key, proxyBaseUrl = "http://insecure.example.com", proxyBearerToken = "tok")
        assertFalse(httpProxyStatus.isSuccess)

        // Direct league fetch without HTTPS backend proxy -> blocked, never leaks secret
        val leagues = client.fetchLeagues(apiKey = key, country = "England", proxyBaseUrl = "http://insecure.example.com")
        assertFalse(leagues.isSuccess)
        assertFalse(leagues.errorMessage.orEmpty().contains(key))
    }

    @Test
    fun failedBackendCredentialSubmissionNeverFallsBackLocally() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        val mlClient = BackendMlClient()
        val secret = "af_never_fallback_on_failure_5555"

        val res1 = mlClient.saveAdminApiFootballCredential(null, "tok", secret)
        assertFalse(res1.isConfigured)
        assertFalse(res1.message.contains(secret))

        val res2 = mlClient.saveAdminApiFootballCredential("http://insecure.example.com", "tok", secret)
        assertFalse(res2.isConfigured)
        assertFalse(res2.message.contains(secret))

        assertFalse("Local store must remain empty after failed upload", store.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL))
    }

    @Test
    fun commandCentreDetectsConfigureApiFootballIntent() {
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("Configure API-Football"))
        assertTrue(OmegaCommandParser.isApiFootballConfigIntent("please set up my api-football key"))
        assertFalse(OmegaCommandParser.isApiFootballConfigIntent("Analyse Over 2.5 games in Premier League"))
    }
}
