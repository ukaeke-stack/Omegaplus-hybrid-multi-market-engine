package com.example.intelligence

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

data class HistoricalMatchRecord(
    val matchId: String,
    val dateEpoch: Long,
    val homeXg: Double,
    val awayXg: Double,
    val actualHomeGoals: Int,
    val actualAwayGoals: Int,
    val predictedHomeWinProb: Double,
    val predictedOver25Prob: Double
)

data class SplitDatasets(
    val trainSet: List<HistoricalMatchRecord>,
    val validationSet: List<HistoricalMatchRecord>,
    val testSet: List<HistoricalMatchRecord>
)

data class CalibrationBucket(
    val binStart: Double,
    val binEnd: Double,
    val count: Int,
    val avgPredicted: Double,
    val avgObserved: Double
)

data class EvaluationMetrics(
    val brierScore: Double,
    val logLoss: Double,
    val winRate: Double,
    val sampleSize: Int,
    val ece: Double = 0.0
)

object OmegaModelPipeline {

    /**
     * Splits matches strictly chronologically to prevent lookahead/future-data leakage.
     * Train: 70%, Validation: 15%, Out-of-sample Test: 15%.
     */
    fun splitChronologically(matches: List<HistoricalMatchRecord>): SplitDatasets {
        val sorted = matches.sortedBy { it.dateEpoch }
        val n = sorted.size
        val trainEnd = (n * 0.70).toInt()
        val valEnd = (n * 0.85).toInt()

        return SplitDatasets(
            trainSet = sorted.subList(0, trainEnd),
            validationSet = sorted.subList(trainEnd, valEnd),
            testSet = sorted.subList(valEnd, n)
        )
    }

    /**
     * Verifies that no future match timestamp leaks into an earlier split.
     */
    fun hasTemporalLeakage(split: SplitDatasets): Boolean {
        val maxTrain = split.trainSet.maxOfOrNull { it.dateEpoch } ?: Long.MIN_VALUE
        val minVal = split.validationSet.minOfOrNull { it.dateEpoch } ?: Long.MAX_VALUE
        val maxVal = split.validationSet.maxOfOrNull { it.dateEpoch } ?: maxTrain
        val minTest = split.testSet.minOfOrNull { it.dateEpoch } ?: Long.MAX_VALUE

        if (split.trainSet.isNotEmpty() && split.validationSet.isNotEmpty() && maxTrain > minVal) {
            return true
        }
        if (split.validationSet.isNotEmpty() && split.testSet.isNotEmpty() && maxVal > minTest) {
            return true
        }
        if (split.trainSet.isNotEmpty() && split.testSet.isNotEmpty() && maxTrain > minTest) {
            return true
        }
        return false
    }

    /**
     * Computes Brier Score: 1/N * sum((p_i - o_i)^2)
     */
    fun computeBrierScore(predictions: List<Double>, outcomes: List<Int>): Double {
        if (predictions.isEmpty() || predictions.size != outcomes.size) return 0.0
        var sum = 0.0
        for (i in predictions.indices) {
            val p = predictions[i].coerceIn(0.0, 1.0)
            val o = outcomes[i].toDouble()
            sum += (p - o).pow(2)
        }
        val score = sum / predictions.size
        return (score * 1000.0).roundToInt() / 1000.0
    }

    /**
     * Computes Log Loss (Cross-Entropy): -1/N * sum(o_i * ln(p_i) + (1 - o_i) * ln(1 - p_i))
     */
    fun computeLogLoss(predictions: List<Double>, outcomes: List<Int>): Double {
        if (predictions.isEmpty() || predictions.size != outcomes.size) return 0.0
        var sum = 0.0
        for (i in predictions.indices) {
            val p = predictions[i].coerceIn(0.001, 0.999)
            val o = outcomes[i]
            sum += if (o == 1) -ln(p) else -ln(1.0 - p)
        }
        val loss = sum / predictions.size
        return (loss * 1000.0).roundToInt() / 1000.0
    }

    /**
     * Computes reliability buckets and Expected Calibration Error (ECE).
     */
    fun computeCalibrationBuckets(
        predictions: List<Double>,
        outcomes: List<Int>,
        numBins: Int = 5
    ): List<CalibrationBucket> {
        if (predictions.isEmpty() || predictions.size != outcomes.size || numBins <= 0) return emptyList()
        val buckets = mutableListOf<CalibrationBucket>()
        for (b in 0 until numBins) {
            val start = b.toDouble() / numBins
            val end = (b + 1).toDouble() / numBins
            val indices = predictions.indices.filter { idx ->
                val p = predictions[idx].coerceIn(0.0, 1.0)
                if (b == numBins - 1) p in start..end else p >= start && p < end
            }
            if (indices.isNotEmpty()) {
                val avgP = indices.map { predictions[it] }.average()
                val avgO = indices.map { outcomes[it].toDouble() }.average()
                buckets.add(
                    CalibrationBucket(
                        binStart = start,
                        binEnd = end,
                        count = indices.size,
                        avgPredicted = (avgP * 1000.0).roundToInt() / 1000.0,
                        avgObserved = (avgO * 1000.0).roundToInt() / 1000.0
                    )
                )
            }
        }
        return buckets
    }

    fun computeEce(predictions: List<Double>, outcomes: List<Int>, numBins: Int = 5): Double {
        if (predictions.isEmpty() || predictions.size != outcomes.size) return 0.0
        val buckets = computeCalibrationBuckets(predictions, outcomes, numBins)
        val n = predictions.size.toDouble()
        val ece = buckets.sumOf { (it.count / n) * abs(it.avgPredicted - it.avgObserved) }
        return (ece * 1000.0).roundToInt() / 1000.0
    }

    /**
     * Evaluates a model against an out-of-sample test split.
     * Returns sampleSize = 0 with zeroed metrics when empty (never fabricated metrics).
     */
    fun evaluateModelOnTestSplit(testMatches: List<HistoricalMatchRecord>): EvaluationMetrics {
        if (testMatches.isEmpty()) {
            return EvaluationMetrics(
                brierScore = 0.0,
                logLoss = 0.0,
                winRate = 0.0,
                sampleSize = 0,
                ece = 0.0
            )
        }
        val probs = testMatches.map { it.predictedHomeWinProb }
        val outcomes = testMatches.map { if (it.actualHomeGoals > it.actualAwayGoals) 1 else 0 }

        val brier = computeBrierScore(probs, outcomes)
        val logLoss = computeLogLoss(probs, outcomes)
        val ece = computeEce(probs, outcomes)

        var correctCount = 0
        for (i in probs.indices) {
            val predSuccess = probs[i] >= 0.50
            val actualSuccess = outcomes[i] == 1
            if (predSuccess == actualSuccess) correctCount++
        }
        val winRate = (correctCount.toDouble() / testMatches.size) * 100.0

        return EvaluationMetrics(
            brierScore = brier,
            logLoss = logLoss,
            winRate = (winRate * 10.0).roundToInt() / 10.0,
            sampleSize = testMatches.size,
            ece = ece
        )
    }

    /**
     * Checks if a challenger model qualifies to be promoted to Champion based on
     * minimum sample size, Brier score improvement, and non-degrading log loss.
     */
    fun shouldPromoteChallenger(
        championMetrics: EvaluationMetrics,
        challengerMetrics: EvaluationMetrics,
        minSampleSize: Int = 10
    ): Boolean {
        if (championMetrics.sampleSize < minSampleSize || challengerMetrics.sampleSize < minSampleSize) {
            return false
        }
        val brierImprovement = championMetrics.brierScore - challengerMetrics.brierScore
        return brierImprovement >= 0.005 && challengerMetrics.logLoss <= championMetrics.logLoss
    }
}
