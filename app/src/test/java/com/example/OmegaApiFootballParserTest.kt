package com.example

import com.example.network.ApiFootballClient
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OmegaApiFootballParserTest {

    @Test
    fun testParseStatusSuccess() {
        val json = """
            {
              "errors": {},
              "response": {
                "subscription": {"plan": "Pro", "active": true},
                "requests": {"current": 42, "limit_day": 7500}
              }
            }
        """.trimIndent()
        val res = ApiFootballClient.parseStatusResponse(json, 200, 120, 7458, 7500)
        assertTrue(res.isSuccess)
        assertEquals("Pro", res.planName)
        assertEquals(42, res.requestsCurrent)
        assertEquals(7458, res.rateLimitRemaining)
    }

    @Test
    fun testParseLeaguesDetectsWomenAndYouth() {
        val json = """
            {
              "paging": {"current": 1, "total": 2},
              "response": [
                {
                  "league": {"id": 39, "name": "Premier League", "type": "League", "logo": "https://img/39.png"},
                  "country": {"name": "England"},
                  "seasons": [{"year": 2025, "current": true}]
                },
                {
                  "league": {"id": 44, "name": "FA WSL Women U21", "type": "League", "logo": ""},
                  "country": {"name": "England"},
                  "seasons": [{"year": 2025, "current": true}]
                }
              ]
            }
        """.trimIndent()
        val res = ApiFootballClient.parseLeaguesResponse(json)
        assertTrue(res.isSuccess)
        assertEquals(2, res.totalPages)
        assertEquals(2, res.items.size)
        assertFalse(res.items[0].isWomen)
        assertTrue(res.items[1].isWomen)
        assertTrue(res.items[1].isYouth)
    }

    @Test
    fun testParsePublicScheduleFixtureKeepsSourceAndTbdKickoff() {
        val json = """
            {
              "response": [
                {
                  "fixture": {"id": 1234567, "date": "2027-01-02", "status": {"short": "NS"}},
                  "league": {"name": "Premier League", "season": 2026},
                  "teams": {"home": {"name": "Home FC"}, "away": {"name": "Away FC"}},
                  "goals": {"home": null, "away": null},
                  "_source": "OpenFootball",
                  "_time_precision": "date_only"
                }
              ]
            }
        """.trimIndent()
        val result = ApiFootballClient.parseFixturesResponse(json, "2027-01-01 00:00:00")
        val fixture = result.items.single()
        assertEquals("OpenFootball", fixture.providerSource)
        assertEquals("TBD", fixture.kickoffTime)
        assertTrue(fixture.isLiveData)
    }

    @Test
    fun testParsePublicFixtureArrayWhenResponseEnvelopeIsEmpty() {
        val json = """
            {
              "response": [],
              "fixtures": [
                {
                  "fixture": {"id": 7654321, "date": "2027-01-01T18:00:00+00:00", "status": {"short": "1H"}},
                  "league": {"name": "Premier League", "season": 2026},
                  "teams": {"home": {"name": "Home FC"}, "away": {"name": "Away FC"}},
                  "goals": {"home": 1, "away": 0},
                  "_source": "SportScore"
                }
              ]
            }
        """.trimIndent()
        val result = ApiFootballClient.parseFixturesResponse(json, "2027-01-01 18:05:00")
        assertEquals(1, result.items.size)
        assertEquals("SportScore", result.items.single().providerSource)
        assertEquals("LIVE", result.items.single().status)
        assertEquals(1, result.items.single().scoreHome)
    }

    @Test
    fun testParseFixturesWithScoresAndPaging() {
        val json = """
            {
              "paging": {"current": 2, "total": 5},
              "response": [
                {
                  "fixture": {
                    "id": 99123,
                    "date": "2026-12-29T19:45:00+00:00",
                    "venue": {"name": "Emirates Stadium"},
                    "status": {"short": "FT"}
                  },
                  "league": {"name": "Premier League", "country": "England", "season": 2026},
                  "teams": {"home": {"name": "Arsenal"}, "away": {"name": "Liverpool"}},
                  "goals": {"home": 2, "away": 1},
                  "score": {"halftime": {"home": 1, "away": 0}}
                }
              ]
            }
        """.trimIndent()
        val res = ApiFootballClient.parseFixturesResponse(json, "2026-12-29 22:00:00")
        assertTrue(res.isSuccess)
        assertEquals(2, res.currentPage)
        assertEquals(5, res.totalPages)
        val fx = res.items.first()
        assertEquals("FINISHED", fx.status)
        assertEquals(2, fx.scoreHome)
        assertEquals(1, fx.scoreAway)
        assertEquals(1, fx.htScoreHome)
        assertEquals(0, fx.htScoreAway)
        assertTrue(fx.isLiveData)
        assertEquals(0.0, fx.xGHome, 0.0)
        assertEquals(0.0, fx.xGAway, 0.0)
    }
}
