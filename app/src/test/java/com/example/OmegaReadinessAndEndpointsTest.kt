package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.network.ApiFootballClient
import com.example.security.ApiConnectionStatus
import com.example.security.ApiFootballReadiness
import com.example.security.SecureCredentialStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OmegaReadinessAndEndpointsTest {

    @Test
    fun testReadinessNotifiesWhenUnconfiguredAndStopsOnceConfigured() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        store.removeApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
        store.saveBackendProxyUrl("")

        val before = ApiFootballReadiness.evaluate(context)
        assertTrue(before.credentialScreenImplemented)
        assertTrue(before.credentialStoreOperational)
        assertTrue(before.apiClientConfigured)
        assertTrue(before.requiredEndpointsReady)
        assertTrue(before.safeStorageVerified)
        assertFalse(before.hasConfiguredCredentialOrProxy)
        assertTrue("Must notify user when ready & unconfigured", before.shouldNotifyUserForKey)
        assertEquals(ApiFootballReadiness.NOTIFICATION_TITLE, before.notificationTitle)
        assertTrue(before.setupInstructions.contains("Configure API Key"))

        assertTrue(store.saveBackendProxyUrl("https://omega-backend.example.com"))
        val after = ApiFootballReadiness.evaluate(context)
        assertTrue(after.hasConfiguredCredentialOrProxy)
        assertFalse("Notification must hide once HTTPS backend proxy is configured", after.shouldNotifyUserForKey)

        store.saveBackendProxyUrl("")
    }

    @Test
    fun testCanonicalHttpStatusClassification() {
        assertEquals(ApiConnectionStatus.AUTHENTICATION_FAILED, ApiFootballReadiness.classifyHttpStatus(401))
        assertEquals(ApiConnectionStatus.AUTHENTICATION_FAILED, ApiFootballReadiness.classifyHttpStatus(403))
        assertEquals(ApiConnectionStatus.QUOTA_EXCEEDED, ApiFootballReadiness.classifyHttpStatus(429))
        assertEquals(ApiConnectionStatus.CONNECTION_ERROR, ApiFootballReadiness.classifyHttpStatus(503))
        assertEquals(ApiConnectionStatus.CONNECTED, ApiFootballReadiness.classifyHttpStatus(200))
    }

    @Test
    fun testExpandedEndpointParsers() {
        val countries = ApiFootballClient.parseCountriesResponse(
            """{"response":[{"name":"England","code":"GB","flag":"https://f/gb.svg"}]}"""
        )
        assertEquals(1, countries.items.size)
        assertEquals("England", countries.items.first().name)

        val teams = ApiFootballClient.parseTeamsResponse(
            """{"response":[{"team":{"id":42,"name":"Arsenal","code":"ARS","country":"England"},"venue":{"name":"Emirates Stadium"}}]}"""
        )
        assertEquals("Arsenal", teams.items.first().name)
        assertEquals("Emirates Stadium", teams.items.first().venueName)

        val standings = ApiFootballClient.parseStandingsResponse(
            """{"response":[{"league":{"standings":[[{"rank":1,"team":{"name":"Arsenal"},"points":40,"goalsDiff":18,"all":{"played":18,"win":12,"draw":4,"lose":2}}]]}}]}"""
        )
        assertEquals(1, standings.items.first().rank)
        assertEquals(40, standings.items.first().points)

        val stats = ApiFootballClient.parseFixtureStatsResponse(
            """{"response":[{"team":{"name":"Arsenal"},"statistics":[{"type":"Corner Kicks","value":7}]}]}"""
        )
        assertEquals("7", stats.items.first().stats["Corner Kicks"])

        val events = ApiFootballClient.parseFixtureEventsResponse(
            """{"response":[{"time":{"elapsed":23},"team":{"name":"Arsenal"},"player":{"name":"Saka"},"type":"Goal","detail":"Normal Goal"}]}"""
        )
        assertEquals(23, events.items.first().minute)
        assertEquals("Goal", events.items.first().type)

        val odds = ApiFootballClient.parseOddsResponse(
            """{"response":[{"bookmakers":[{"name":"BookA","bets":[{"name":"Match Winner","values":[{"value":"Home","odd":"1.80"},{"value":"Draw","odd":"3.60"}]}]}]}]}"""
        )
        assertEquals("BookA", odds.items.first().bookmaker)
        assertEquals(1.80, odds.items.first().values.first().second, 0.001)
    }
}
