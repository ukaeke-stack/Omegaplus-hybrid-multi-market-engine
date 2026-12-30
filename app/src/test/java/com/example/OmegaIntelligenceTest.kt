package com.example

import com.example.intelligence.HistoricalMatchRecord
import com.example.intelligence.MarketInputs
import com.example.intelligence.OmegaModelPipeline
import com.example.intelligence.OmegaPredictionEngine
import org.junit.Assert.*
import org.junit.Test

class OmegaIntelligenceTest {

    @Test
    fun testPoissonPmfValues() {
        val p0 = OmegaPredictionEngine.poissonPmf(0, 1.5)
        val p1 = OmegaPredictionEngine.poissonPmf(1, 1.5)
        val p2 = OmegaPredictionEngine.poissonPmf(2, 1.5)

        assertTrue("Poisson P(0) should be > 0.20", p0 > 0.20)
        assertTrue("Poisson P(1) should be > 0.30", p1 > 0.30)
        assertTrue("Poisson P(2) should be > 0.20", p2 > 0.20)
    }

    @Test
    fun testBivariateScoreMatrixNormalization() {
        val matrix = OmegaPredictionEngine.computeBivariateScoreMatrix(1.8, 1.2)
        var totalProb = 0.0
        for (h in matrix.indices) {
            for (a in matrix[h].indices) {
                totalProb += matrix[h][a]
            }
        }
        assertEquals("Matrix sum must normalize to 1.0", 1.0, totalProb, 0.001)
    }

    @Test
    fun testMarketSpecificGatingWhenStatsMissing() {
        val predictions = OmegaPredictionEngine.generatePredictions(
            xGHome = 2.1,
            xGAway = 1.0,
            homeForm = listOf("W", "W", "D"),
            awayForm = listOf("L", "D", "L")
        )
        val markets = predictions.map { it.marketName }
        assertTrue(markets.contains("1X2"))
        assertTrue(markets.contains("Double Chance"))
        assertTrue(markets.contains("Draw No Bet"))
        assertTrue(markets.contains("Over/Under 2.5"))
        assertTrue(markets.contains("Both Teams To Score"))
        assertTrue(markets.contains("Correct Score"))
        assertTrue(markets.contains("Asian Handicap"))
        assertTrue(markets.contains("European Handicap"))
        assertFalse("Corners must be omitted without corner history", markets.contains("Corners O/U"))
        assertFalse("Cards must be omitted without card history", markets.contains("Cards O/U"))
        assertFalse("First-Half Goals must be omitted without HT xG", markets.contains("First-Half Goals"))
    }

    @Test
    fun testMarketSpecificMarketsAppearWhenInputsProvided() {
        val predictions = OmegaPredictionEngine.generatePredictions(
            MarketInputs(
                xGHome = 1.8,
                xGAway = 1.2,
                homeElo = 1650.0,
                awayElo = 1520.0,
                avgHomeCorners = 5.6,
                avgAwayCorners = 4.9,
                avgHomeCards = 2.1,
                avgAwayCards = 2.3,
                htXgHome = 0.85,
                htXgAway = 0.55
            )
        )
        val markets = predictions.map { it.marketName }
        assertTrue(markets.contains("Corners O/U"))
        assertTrue(markets.contains("Cards O/U"))
        assertTrue(markets.contains("First-Half Goals"))
    }

    @Test
    fun testDynamicEloUpdate() {
        val update = OmegaPredictionEngine.updateEloRatings(1500.0, 1500.0, 2, 0)
        assertTrue(update.newHomeElo > 1500.0)
        assertTrue(update.newAwayElo < 1500.0)
        assertEquals(3000.0, update.newHomeElo + update.newAwayElo, 0.05)
    }

    @Test
    fun testChronologicalSplitAndLeakageCheck() {
        val records = listOf(
            HistoricalMatchRecord("m4", 400L, 1.1, 1.1, 1, 1, 0.33, 0.40),
            HistoricalMatchRecord("m2", 200L, 1.2, 1.8, 0, 2, 0.30, 0.60),
            HistoricalMatchRecord("m1", 100L, 1.5, 1.0, 1, 0, 0.55, 0.45),
            HistoricalMatchRecord("m3", 300L, 2.0, 0.8, 2, 0, 0.65, 0.50)
        )
        val split = OmegaModelPipeline.splitChronologically(records)
        assertEquals(100L, split.trainSet.first().dateEpoch)
        assertEquals(400L, split.testSet.last().dateEpoch)
        assertFalse(OmegaModelPipeline.hasTemporalLeakage(split))
    }

    @Test
    fun testEmptyTestSplitReturnsZeroSampleSizeNoFabrication() {
        val metrics = OmegaModelPipeline.evaluateModelOnTestSplit(emptyList())
        assertEquals(0, metrics.sampleSize)
        assertEquals(0.0, metrics.brierScore, 0.0)
        assertEquals(0.0, metrics.winRate, 0.0)
    }

    @Test
    fun testBrierLogLossAndEce() {
        val probs = listOf(0.8, 0.2, 0.9, 0.1)
        val outcomes = listOf(1, 0, 1, 0)
        assertTrue(OmegaModelPipeline.computeBrierScore(probs, outcomes) < 0.10)
        assertTrue(OmegaModelPipeline.computeLogLoss(probs, outcomes) in 0.01..0.40)
        assertTrue(OmegaModelPipeline.computeEce(probs, outcomes) < 0.25)
    }
}
