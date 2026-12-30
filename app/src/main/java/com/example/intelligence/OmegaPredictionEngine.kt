package com.example.intelligence

import com.example.data.MarketPrediction
import com.example.data.PredictionStatus
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Optional market-specific historical inputs.
 * Markets whose required historical inputs are null are strictly omitted rather
 * than inferred from unrelated goal expectations or constants.
 */
data class MarketInputs(
    val xGHome: Double,
    val xGAway: Double,
    val homeForm: List<String> = emptyList(),
    val awayForm: List<String> = emptyList(),
    val homeElo: Double? = null,
    val awayElo: Double? = null,
    val avgHomeCorners: Double? = null,
    val avgAwayCorners: Double? = null,
    val avgHomeCards: Double? = null,
    val avgAwayCards: Double? = null,
    val htXgHome: Double? = null,
    val htXgAway: Double? = null,
    val sourceProvenance: String = "ON_DEVICE_POISSON_DIXON_COLES"
)

data class EloRatingUpdate(
    val newHomeElo: Double,
    val newAwayElo: Double,
    val expectedHome: Double,
    val expectedAway: Double
)

object OmegaPredictionEngine {

    const val MODEL_VERSION = "Poisson-DixonColes-v3.0"
    const val ELO_MODEL_VERSION = "Dynamic-Elo-v1.0"
    const val DEFAULT_RHO = -0.11 // Empirical Dixon-Coles low-score dependency parameter
    const val DEFAULT_ELO_HOME_ADVANTAGE = 65.0
    const val DEFAULT_ELO_K = 24.0

    /**
     * Calculates factorial for non-negative integers with safe overflow handling via Double.
     */
    fun factorial(n: Int): Double {
        if (n <= 1) return 1.0
        var res = 1.0
        for (i in 2..n) {
            res *= i
        }
        return res
    }

    /**
     * Evaluates standard Poisson probability PMF: P(k; lambda) = (lambda^k * e^-lambda) / k!
     */
    fun poissonPmf(k: Int, lambda: Double): Double {
        if (k < 0) return 0.0
        if (lambda <= 0.0) return if (k == 0) 1.0 else 0.0
        return (lambda.pow(k) * exp(-lambda)) / factorial(k)
    }

    /**
     * Dixon-Coles correlation factor tau(x, y; lambda, mu, rho)
     */
    fun dixonColesTau(x: Int, y: Int, lambda: Double, mu: Double, rho: Double): Double {
        return when {
            x == 0 && y == 0 -> 1.0 - (lambda * mu * rho)
            x == 0 && y == 1 -> 1.0 + (mu * rho)
            x == 1 && y == 0 -> 1.0 + (lambda * rho)
            x == 1 && y == 1 -> 1.0 - rho
            else -> 1.0
        }
    }

    /**
     * Computes Dynamic Elo expected score for the home team.
     */
    fun computeEloExpectedScore(
        homeElo: Double,
        awayElo: Double,
        homeAdvantage: Double = DEFAULT_ELO_HOME_ADVANTAGE
    ): Double {
        val exponent = (awayElo - (homeElo + homeAdvantage)) / 400.0
        return 1.0 / (1.0 + 10.0.pow(exponent))
    }

    /**
     * Updates Dynamic Elo ratings after a completed match.
     * actualHomeScore: 1.0 (win), 0.5 (draw), 0.0 (loss).
     */
    fun updateEloRatings(
        homeElo: Double,
        awayElo: Double,
        homeGoals: Int,
        awayGoals: Int,
        kFactor: Double = DEFAULT_ELO_K,
        homeAdvantage: Double = DEFAULT_ELO_HOME_ADVANTAGE
    ): EloRatingUpdate {
        val expectedHome = computeEloExpectedScore(homeElo, awayElo, homeAdvantage)
        val expectedAway = 1.0 - expectedHome
        val actualHome = when {
            homeGoals > awayGoals -> 1.0
            homeGoals == awayGoals -> 0.5
            else -> 0.0
        }
        val goalDiff = kotlin.math.abs(homeGoals - awayGoals)
        val marginMultiplier = when {
            goalDiff <= 1 -> 1.0
            goalDiff == 2 -> 1.5
            else -> (11.0 + goalDiff) / 8.0
        }
        val delta = kFactor * marginMultiplier * (actualHome - expectedHome)
        return EloRatingUpdate(
            newHomeElo = round2(homeElo + delta),
            newAwayElo = round2(awayElo - delta),
            expectedHome = expectedHome,
            expectedAway = expectedAway
        )
    }

    /**
     * Computes the full (maxGoals+1) x (maxGoals+1) bivariate probability score matrix
     * adjusted by Dixon-Coles low-score dependency.
     */
    fun computeBivariateScoreMatrix(
        xGHome: Double,
        xGAway: Double,
        rho: Double = DEFAULT_RHO,
        maxGoals: Int = 8
    ): Array<DoubleArray> {
        val matrix = Array(maxGoals + 1) { DoubleArray(maxGoals + 1) }
        var sum = 0.0

        for (h in 0..maxGoals) {
            val pHome = poissonPmf(h, xGHome)
            for (a in 0..maxGoals) {
                val pAway = poissonPmf(a, xGAway)
                val tau = dixonColesTau(h, a, xGHome, xGAway, rho)
                val prob = (pHome * pAway * tau).coerceAtLeast(0.0)
                matrix[h][a] = prob
                sum += prob
            }
        }

        // Normalize matrix so probabilities sum exactly to 1.0
        if (sum > 0.0) {
            for (h in 0..maxGoals) {
                for (a in 0..maxGoals) {
                    matrix[h][a] /= sum
                }
            }
        }
        return matrix
    }

    /**
     * Backwards-compatible multi-market prediction generator.
     * Note: Corners, Cards, and First-Half Goals are NOT emitted unless real
     * historical inputs for those markets are supplied via [generatePredictions(MarketInputs)].
     */
    fun generatePredictions(
        xGHome: Double,
        xGAway: Double,
        homeForm: List<String> = emptyList(),
        awayForm: List<String> = emptyList(),
        avgHomeCorners: Double? = null,
        avgAwayCorners: Double? = null,
        avgHomeCards: Double? = null,
        avgAwayCards: Double? = null,
        htXgHome: Double? = null,
        htXgAway: Double? = null,
        homeElo: Double? = null,
        awayElo: Double? = null
    ): List<MarketPrediction> {
        return generatePredictions(
            MarketInputs(
                xGHome = xGHome,
                xGAway = xGAway,
                homeForm = homeForm,
                awayForm = awayForm,
                homeElo = homeElo,
                awayElo = awayElo,
                avgHomeCorners = avgHomeCorners,
                avgAwayCorners = avgAwayCorners,
                avgHomeCards = avgHomeCards,
                avgAwayCards = avgAwayCards,
                htXgHome = htXgHome,
                htXgAway = htXgAway
            )
        )
    }

    /**
     * Generates statistically grounded multi-market predictions from the exact score matrix
     * and optional market-specific historical rates.
     */
    fun generatePredictions(inputs: MarketInputs): List<MarketPrediction> {
        val homeWinRatio = if (inputs.homeForm.isEmpty()) 0.5 else inputs.homeForm.count { it == "W" }.toDouble() / inputs.homeForm.size
        val awayWinRatio = if (inputs.awayForm.isEmpty()) 0.5 else inputs.awayForm.count { it == "W" }.toDouble() / inputs.awayForm.size

        // Mild form adjustment (+/- 5%)
        var adjHomeXg = (inputs.xGHome * (0.95 + 0.10 * homeWinRatio)).coerceAtLeast(0.20)
        var adjAwayXg = (inputs.xGAway * (0.95 + 0.10 * awayWinRatio)).coerceAtLeast(0.20)

        // Optional Elo tilt when both ratings are supplied
        if (inputs.homeElo != null && inputs.awayElo != null) {
            val eloDiff = (inputs.homeElo + DEFAULT_ELO_HOME_ADVANTAGE - inputs.awayElo) / 400.0
            val tilt = 10.0.pow(eloDiff * 0.12).coerceIn(0.75, 1.35)
            adjHomeXg = (adjHomeXg * tilt).coerceAtLeast(0.20)
            adjAwayXg = (adjAwayXg / tilt).coerceAtLeast(0.20)
        }

        val modelLabel = if (inputs.homeElo != null && inputs.awayElo != null) {
            "$MODEL_VERSION+$ELO_MODEL_VERSION"
        } else {
            MODEL_VERSION
        }

        val matrix = computeBivariateScoreMatrix(adjHomeXg, adjAwayXg)
        val maxGoals = matrix.size - 1

        var pHomeWin = 0.0
        var pDraw = 0.0
        var pAwayWin = 0.0
        var pOver15 = 0.0
        var pOver25 = 0.0
        var pOver35 = 0.0
        var pHomeOver05 = 0.0
        var pHomeOver15 = 0.0
        var pAwayOver05 = 0.0
        var pAwayOver15 = 0.0
        var pBttsYes = 0.0
        var pHomeMinus15 = 0.0
        var pAwayMinus15 = 0.0
        var pHomeEuMinus1 = 0.0

        var topScoreH = 1
        var topScoreA = 0
        var topScoreProb = 0.0

        for (h in 0..maxGoals) {
            for (a in 0..maxGoals) {
                val prob = matrix[h][a]
                when {
                    h > a -> pHomeWin += prob
                    h == a -> pDraw += prob
                    else -> pAwayWin += prob
                }
                if (h + a > 1.5) pOver15 += prob
                if (h + a > 2.5) pOver25 += prob
                if (h + a > 3.5) pOver35 += prob

                if (h >= 1) pHomeOver05 += prob
                if (h >= 2) pHomeOver15 += prob
                if (a >= 1) pAwayOver05 += prob
                if (a >= 2) pAwayOver15 += prob

                if (h >= 1 && a >= 1) pBttsYes += prob
                if (h - a >= 2) pHomeMinus15 += prob
                if (a - h >= 2) pAwayMinus15 += prob
                if (h - 1 > a) pHomeEuMinus1 += prob

                if (prob > topScoreProb) {
                    topScoreProb = prob
                    topScoreH = h
                    topScoreA = a
                }
            }
        }

        val pBttsNo = (1.0 - pBttsYes).coerceIn(0.0, 1.0)
        val pUnder15 = (1.0 - pOver15).coerceIn(0.0, 1.0)
        val pUnder25 = (1.0 - pOver25).coerceIn(0.0, 1.0)
        val pUnder35 = (1.0 - pOver35).coerceIn(0.0, 1.0)

        // Double Chance
        val p1X = (pHomeWin + pDraw).coerceIn(0.0, 1.0)
        val pX2 = (pAwayWin + pDraw).coerceIn(0.0, 1.0)
        val p12 = (pHomeWin + pAwayWin).coerceIn(0.0, 1.0)

        // Draw No Bet (conditional excluding draws)
        val nonDrawTotal = (pHomeWin + pAwayWin).coerceAtLeast(0.0001)
        val pDnbHome = (pHomeWin / nonDrawTotal).coerceIn(0.0, 1.0)
        val pDnbAway = (pAwayWin / nonDrawTotal).coerceIn(0.0, 1.0)

        // Best 1X2
        val best1X2 = when {
            pHomeWin >= pDraw && pHomeWin >= pAwayWin -> Triple("Home Win", pHomeWin, fairOdds(pHomeWin))
            pAwayWin >= pHomeWin && pAwayWin >= pDraw -> Triple("Away Win", pAwayWin, fairOdds(pAwayWin))
            else -> Triple("Draw", pDraw, fairOdds(pDraw))
        }

        // Best Double Chance
        val bestDc = when {
            p1X >= pX2 && p1X >= p12 -> Triple("1X (Home or Draw)", p1X, fairOdds(p1X))
            pX2 >= p1X && pX2 >= p12 -> Triple("X2 (Draw or Away)", pX2, fairOdds(pX2))
            else -> Triple("12 (Home or Away)", p12, fairOdds(p12))
        }

        // Best DNB
        val bestDnb = if (pDnbHome >= pDnbAway) {
            Triple("Home DNB", pDnbHome, fairOdds(pDnbHome))
        } else {
            Triple("Away DNB", pDnbAway, fairOdds(pDnbAway))
        }

        // O/U lines
        val bestOu15 = if (pOver15 >= 0.50) Triple("Over 1.5 Goals", pOver15, fairOdds(pOver15))
        else Triple("Under 1.5 Goals", pUnder15, fairOdds(pUnder15))

        val bestOu25 = if (pOver25 >= 0.50) Triple("Over 2.5 Goals", pOver25, fairOdds(pOver25))
        else Triple("Under 2.5 Goals", pUnder25, fairOdds(pUnder25))

        val bestOu35 = if (pOver35 >= 0.50) Triple("Over 3.5 Goals", pOver35, fairOdds(pOver35))
        else Triple("Under 3.5 Goals", pUnder35, fairOdds(pUnder35))

        val bestBtts = if (pBttsYes >= 0.50) Triple("BTTS Yes", pBttsYes, fairOdds(pBttsYes))
        else Triple("BTTS No", pBttsNo, fairOdds(pBttsNo))

        val bestTeamGoals = when {
            pHomeOver15 >= 0.50 -> Triple("Home Over 1.5 Goals", pHomeOver15, fairOdds(pHomeOver15))
            pAwayOver15 >= 0.50 -> Triple("Away Over 1.5 Goals", pAwayOver15, fairOdds(pAwayOver15))
            pHomeOver05 >= pAwayOver05 -> Triple("Home Over 0.5 Goals", pHomeOver05, fairOdds(pHomeOver05))
            else -> Triple("Away Over 0.5 Goals", pAwayOver05, fairOdds(pAwayOver05))
        }

        // Asian Handicap derived strictly from bivariate score matrix
        val bestAsianHandicap = when {
            pHomeMinus15 >= 0.45 -> Triple("Home -1.5", pHomeMinus15, fairOdds(pHomeMinus15))
            pAwayMinus15 >= 0.45 -> Triple("Away -1.5", pAwayMinus15, fairOdds(pAwayMinus15))
            pHomeWin >= pAwayWin -> Triple("Home -0.5", pHomeWin, fairOdds(pHomeWin))
            else -> Triple("Away +0.5", pX2, fairOdds(pX2))
        }

        val predictions = mutableListOf(
            buildPrediction("1X2", best1X2.first, best1X2.second, best1X2.third, modelLabel),
            buildPrediction("Double Chance", bestDc.first, bestDc.second, bestDc.third, modelLabel),
            buildPrediction("Draw No Bet", bestDnb.first, bestDnb.second, bestDnb.third, modelLabel),
            buildPrediction("Over/Under 1.5", bestOu15.first, bestOu15.second, bestOu15.third, modelLabel),
            buildPrediction("Over/Under 2.5", bestOu25.first, bestOu25.second, bestOu25.third, modelLabel),
            buildPrediction("Over/Under 3.5", bestOu35.first, bestOu35.second, bestOu35.third, modelLabel),
            buildPrediction("Team Goals", bestTeamGoals.first, bestTeamGoals.second, bestTeamGoals.third, modelLabel),
            buildPrediction("Both Teams To Score", bestBtts.first, bestBtts.second, bestBtts.third, modelLabel),
            buildPrediction("Correct Score", "$topScoreH-$topScoreA", topScoreProb, fairOdds(topScoreProb), modelLabel),
            buildPrediction("Asian Handicap", bestAsianHandicap.first, bestAsianHandicap.second, bestAsianHandicap.third, "Handicap-Matrix-v3.0"),
            buildPrediction("European Handicap", "Home -1", pHomeEuMinus1, fairOdds(pHomeEuMinus1), "Handicap-Matrix-v3.0")
        )

        // Corners: STRICTLY gated on actual historical corner averages
        if (inputs.avgHomeCorners != null && inputs.avgAwayCorners != null &&
            inputs.avgHomeCorners >= 0.0 && inputs.avgAwayCorners >= 0.0
        ) {
            val expectedCorners = inputs.avgHomeCorners + inputs.avgAwayCorners
            var pOver95Corners = 0.0
            for (c in 10..26) {
                pOver95Corners += poissonPmf(c, expectedCorners)
            }
            pOver95Corners = pOver95Corners.coerceIn(0.0, 1.0)
            val pUnder95Corners = (1.0 - pOver95Corners).coerceIn(0.0, 1.0)
            val bestCorners = if (pOver95Corners >= 0.50) {
                Triple("Over 9.5 Corners", pOver95Corners, fairOdds(pOver95Corners))
            } else {
                Triple("Under 9.5 Corners", pUnder95Corners, fairOdds(pUnder95Corners))
            }
            predictions.add(
                buildPrediction("Corners O/U", bestCorners.first, bestCorners.second, bestCorners.third, "Corner-Poisson-v3.0")
            )
        }

        // Cards: STRICTLY gated on actual historical card averages
        if (inputs.avgHomeCards != null && inputs.avgAwayCards != null &&
            inputs.avgHomeCards >= 0.0 && inputs.avgAwayCards >= 0.0
        ) {
            val expectedCards = inputs.avgHomeCards + inputs.avgAwayCards
            var pOver35Cards = 0.0
            for (cd in 4..16) {
                pOver35Cards += poissonPmf(cd, expectedCards)
            }
            pOver35Cards = pOver35Cards.coerceIn(0.0, 1.0)
            val pUnder35Cards = (1.0 - pOver35Cards).coerceIn(0.0, 1.0)
            val bestCards = if (pOver35Cards >= 0.50) {
                Triple("Over 3.5 Cards", pOver35Cards, fairOdds(pOver35Cards))
            } else {
                Triple("Under 3.5 Cards", pUnder35Cards, fairOdds(pUnder35Cards))
            }
            predictions.add(
                buildPrediction("Cards O/U", bestCards.first, bestCards.second, bestCards.third, "Card-Poisson-v3.0")
            )
        }

        // First-Half Goals: STRICTLY gated on actual half-time xG inputs
        if (inputs.htXgHome != null && inputs.htXgAway != null &&
            inputs.htXgHome >= 0.0 && inputs.htXgAway >= 0.0
        ) {
            val htMatrix = computeBivariateScoreMatrix(
                inputs.htXgHome.coerceAtLeast(0.05),
                inputs.htXgAway.coerceAtLeast(0.05),
                rho = -0.06,
                maxGoals = 5
            )
            var pHtOver05 = 0.0
            var pHtOver15 = 0.0
            for (h in htMatrix.indices) {
                for (a in htMatrix[h].indices) {
                    val p = htMatrix[h][a]
                    if (h + a > 0.5) pHtOver05 += p
                    if (h + a > 1.5) pHtOver15 += p
                }
            }
            val pHtUnder15 = (1.0 - pHtOver15).coerceIn(0.0, 1.0)
            val pick = if (pHtOver05 >= 0.58) {
                Triple("1H Over 0.5 Goals", pHtOver05, fairOdds(pHtOver05))
            } else {
                Triple("1H Under 1.5 Goals", pHtUnder15, fairOdds(pHtUnder15))
            }
            predictions.add(
                buildPrediction("First-Half Goals", pick.first, pick.second, pick.third, "HT-Poisson-v3.0")
            )
        }

        return predictions
    }

    private fun buildPrediction(
        marketName: String,
        selection: String,
        probability: Double,
        odds: Double,
        modelName: String
    ): MarketPrediction {
        val clamped = probability.coerceIn(0.0, 1.0)
        return MarketPrediction(
            marketName = marketName,
            selection = selection,
            probability = round2(clamped),
            oddsDecimal = odds,
            modelName = modelName,
            confidence = confidenceLabel(clamped),
            status = PredictionStatus.PENDING
        )
    }

    private fun fairOdds(p: Double): Double {
        val safeP = p.coerceIn(0.01, 0.99)
        val odds = (1.0 / safeP) * 0.95 // 5% fair margin
        return round2(odds)
    }

    private fun confidenceLabel(p: Double): String {
        return when {
            p >= 0.65 -> "High"
            p >= 0.48 -> "Medium"
            else -> "Calculated Value"
        }
    }

    private fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0
}
