package com.example

import com.example.data.room.PredictionEntity
import com.example.intelligence.MatchResultInput
import com.example.intelligence.SettlementEngine
import org.junit.Assert.*
import org.junit.Test

class OmegaSettlementTest {

    private fun pred(market: String, selection: String) = PredictionEntity(
        id = "p-$market-$selection",
        fixtureId = "fx1",
        marketName = market,
        selection = selection,
        probability = 0.55,
        oddsDecimal = 1.85,
        modelName = "TestModel",
        confidence = "Medium",
        status = "PENDING"
    )

    @Test
    fun testMultiMarketSettlementOutcomes() {
        val result = MatchResultInput(
            fixtureId = "fx1",
            scoreHome = 2,
            scoreAway = 1,
            htScoreHome = 1,
            htScoreAway = 0,
            totalCorners = 11,
            totalCards = 3
        )
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("1X2", "Home Win"), result)?.status)
        assertEquals(SettlementEngine.STATUS_LOST, SettlementEngine.evaluatePrediction(pred("1X2", "Away Win"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Double Chance", "1X (Home or Draw)"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Over/Under 2.5", "Over 2.5 Goals"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Both Teams To Score", "BTTS Yes"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Correct Score", "2-1"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Asian Handicap", "Home -0.5"), result)?.status)
        assertEquals(SettlementEngine.STATUS_LOST, SettlementEngine.evaluatePrediction(pred("European Handicap", "Home -1"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("Corners O/U", "Over 9.5 Corners"), result)?.status)
        assertEquals(SettlementEngine.STATUS_LOST, SettlementEngine.evaluatePrediction(pred("Cards O/U", "Over 3.5 Cards"), result)?.status)
        assertEquals(SettlementEngine.STATUS_WON, SettlementEngine.evaluatePrediction(pred("First-Half Goals", "1H Over 0.5 Goals"), result)?.status)
    }

    @Test
    fun testDrawNoBetReturnsPushOnDraw() {
        val draw = MatchResultInput("fx1", scoreHome = 1, scoreAway = 1)
        assertEquals(SettlementEngine.STATUS_PUSH, SettlementEngine.evaluatePrediction(pred("Draw No Bet", "Home DNB"), draw)?.status)
    }

    @Test
    fun testMissingCornerDataLeavesUnresolved() {
        val noCorners = MatchResultInput("fx1", scoreHome = 2, scoreAway = 1, totalCorners = null)
        assertNull(SettlementEngine.evaluatePrediction(pred("Corners O/U", "Over 9.5 Corners"), noCorners))
    }

    @Test
    fun testConflictDetection() {
        assertFalse(SettlementEngine.hasScoreConflict(null, null, 2, 1))
        assertFalse(SettlementEngine.hasScoreConflict(2, 1, 2, 1))
        assertTrue(SettlementEngine.hasScoreConflict(2, 1, 2, 2))
    }
}
