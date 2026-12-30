package com.example.intelligence

import com.example.data.room.AuditLogEntity
import com.example.data.room.OmegaDao
import com.example.data.room.PredictionEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MatchResultInput(
    val fixtureId: String,
    val scoreHome: Int,
    val scoreAway: Int,
    val htScoreHome: Int? = null,
    val htScoreAway: Int? = null,
    val totalCorners: Int? = null,
    val totalCards: Int? = null
)

data class SettlementDecision(
    val status: String, // SETTLED_WON, SETTLED_LOST, PUSH, VOID
    val outcomeSummary: String
)

data class SettlementReport(
    val inspectedCount: Int,
    val settledCount: Int,
    val skippedAlreadySettled: Int,
    val unresolvedCount: Int,
    val conflictCount: Int
)

/**
 * Append-only idempotent settlement engine.
 * Never overwrites original prediction fields; only transitions rows from PENDING
 * to a terminal settlement state when authoritative match results are available.
 */
object SettlementEngine {

    const val STATUS_PENDING = "PENDING"
    const val STATUS_WON = "SETTLED_WON"
    const val STATUS_LOST = "SETTLED_LOST"
    const val STATUS_PUSH = "PUSH"
    const val STATUS_VOID = "VOID"

    private val lineRegex = Regex("""(\d+(?:\.\d+)?)""")

    fun evaluatePrediction(prediction: PredictionEntity, result: MatchResultInput): SettlementDecision? {
        val h = result.scoreHome
        val a = result.scoreAway
        val total = h + a
        val sel = prediction.selection.trim()
        val market = prediction.marketName.trim().lowercase(Locale.US)
        val fullTimeSummary = "FT $h-$a"

        return when {
            market == "1x2" -> {
                val won = when {
                    sel.equals("Home Win", true) || sel == "1" -> h > a
                    sel.equals("Draw", true) || sel.equals("X", true) -> h == a
                    sel.equals("Away Win", true) || sel == "2" -> a > h
                    else -> return null
                }
                SettlementDecision(if (won) STATUS_WON else STATUS_LOST, fullTimeSummary)
            }

            market == "double chance" -> {
                val won = when {
                    sel.startsWith("1X", true) -> h >= a
                    sel.startsWith("X2", true) -> a >= h
                    sel.startsWith("12", true) -> h != a
                    else -> return null
                }
                SettlementDecision(if (won) STATUS_WON else STATUS_LOST, fullTimeSummary)
            }

            market == "draw no bet" -> {
                if (h == a) {
                    SettlementDecision(STATUS_PUSH, "$fullTimeSummary (Draw refunded)")
                } else {
                    val won = when {
                        sel.contains("Home", true) -> h > a
                        sel.contains("Away", true) -> a > h
                        else -> return null
                    }
                    SettlementDecision(if (won) STATUS_WON else STATUS_LOST, fullTimeSummary)
                }
            }

            market.startsWith("over/under") -> {
                val line = lineRegex.find(sel)?.groupValues?.get(1)?.toDoubleOrNull()
                    ?: lineRegex.find(market)?.groupValues?.get(1)?.toDoubleOrNull()
                    ?: return null
                val isOver = sel.startsWith("Over", true)
                val isUnder = sel.startsWith("Under", true)
                if (!isOver && !isUnder) return null
                val status = when {
                    total.toDouble() == line -> STATUS_PUSH
                    isOver && total > line -> STATUS_WON
                    isUnder && total < line -> STATUS_WON
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "$fullTimeSummary (Total $total)")
            }

            market == "team goals" -> {
                val line = lineRegex.find(sel)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
                val teamGoals = when {
                    sel.startsWith("Home", true) -> h
                    sel.startsWith("Away", true) -> a
                    else -> return null
                }
                val isOver = sel.contains("Over", true)
                val isUnder = sel.contains("Under", true)
                if (!isOver && !isUnder) return null
                val status = when {
                    teamGoals.toDouble() == line -> STATUS_PUSH
                    isOver && teamGoals > line -> STATUS_WON
                    isUnder && teamGoals < line -> STATUS_WON
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "$fullTimeSummary (Team goals $teamGoals)")
            }

            market.contains("both teams") || market == "btts" -> {
                val bothScored = h >= 1 && a >= 1
                val won = when {
                    sel.contains("Yes", true) -> bothScored
                    sel.contains("No", true) -> !bothScored
                    else -> return null
                }
                SettlementDecision(if (won) STATUS_WON else STATUS_LOST, fullTimeSummary)
            }

            market == "correct score" -> {
                val expected = "$h-$a"
                val won = sel.replace(" ", "") == expected
                SettlementDecision(if (won) STATUS_WON else STATUS_LOST, fullTimeSummary)
            }

            market == "asian handicap" -> {
                val isHome = sel.startsWith("Home", true)
                val isAway = sel.startsWith("Away", true)
                if (!isHome && !isAway) return null
                val handicapMatch = Regex("""([+-]\d+(?:\.\d+)?)""").find(sel) ?: return null
                val handicap = handicapMatch.groupValues[1].toDoubleOrNull() ?: return null
                val adjustedDiff = if (isHome) (h + handicap) - a else (a + handicap) - h
                val status = when {
                    adjustedDiff > 0.0 -> STATUS_WON
                    adjustedDiff == 0.0 -> STATUS_PUSH
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "$fullTimeSummary (AH adj $adjustedDiff)")
            }

            market == "european handicap" -> {
                val isHome = sel.startsWith("Home", true)
                val isAway = sel.startsWith("Away", true)
                if (!isHome && !isAway) return null
                val handicapMatch = Regex("""([+-]\d+)""").find(sel) ?: return null
                val handicap = handicapMatch.groupValues[1].toIntOrNull() ?: return null
                val won = if (isHome) (h + handicap) > a else (a + handicap) > h
                SettlementDecision(if (won) STATUS_WON else STATUS_LOST, "$fullTimeSummary (EH $handicap)")
            }

            market.contains("corner") -> {
                val totalCorners = result.totalCorners ?: return null
                val line = lineRegex.find(sel)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
                val isOver = sel.startsWith("Over", true)
                val isUnder = sel.startsWith("Under", true)
                if (!isOver && !isUnder) return null
                val status = when {
                    totalCorners.toDouble() == line -> STATUS_PUSH
                    isOver && totalCorners > line -> STATUS_WON
                    isUnder && totalCorners < line -> STATUS_WON
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "Corners $totalCorners")
            }

            market.contains("card") -> {
                val totalCards = result.totalCards ?: return null
                val line = lineRegex.find(sel)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
                val isOver = sel.startsWith("Over", true)
                val isUnder = sel.startsWith("Under", true)
                if (!isOver && !isUnder) return null
                val status = when {
                    totalCards.toDouble() == line -> STATUS_PUSH
                    isOver && totalCards > line -> STATUS_WON
                    isUnder && totalCards < line -> STATUS_WON
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "Cards $totalCards")
            }

            market.contains("first-half") || market.contains("1h") -> {
                val htH = result.htScoreHome ?: return null
                val htA = result.htScoreAway ?: return null
                val htTotal = htH + htA
                val overUnderLineRegex = Regex("""(?:over|under)\s+(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
                val line = overUnderLineRegex.find(sel)?.groupValues?.get(1)?.toDoubleOrNull()
                    ?: lineRegex.find(sel.replace("1H", "", ignoreCase = true))?.groupValues?.get(1)?.toDoubleOrNull()
                    ?: return null
                val isOver = sel.contains("Over", true)
                val isUnder = sel.contains("Under", true)
                if (!isOver && !isUnder) return null
                val status = when {
                    htTotal.toDouble() == line -> STATUS_PUSH
                    isOver && htTotal > line -> STATUS_WON
                    isUnder && htTotal < line -> STATUS_WON
                    else -> STATUS_LOST
                }
                SettlementDecision(status, "HT $htH-$htA (Total $htTotal)")
            }

            else -> null
        }
    }

    /**
     * Reconciles finished fixtures in the database against pending predictions in an idempotent,
     * append-only pass and logs the summary into audit_logs.
     */
    suspend fun settleFinishedFixtures(
        dao: OmegaDao,
        results: List<MatchResultInput>,
        operator: String = "settlement_engine"
    ): SettlementReport {
        val resultMap = results.associateBy { it.fixtureId }
        val pending = dao.getPendingPredictionsOnce()
        var settledCount = 0
        var unresolvedCount = 0
        var conflictCount = 0

        for (pred in pending) {
            val res = resultMap[pred.fixtureId] ?: continue
            val decision = evaluatePrediction(pred, res)
            if (decision == null) {
                unresolvedCount++
                continue
            }
            val updatedRows = dao.settlePrediction(
                predictionId = pred.id,
                outcome = decision.outcomeSummary,
                status = decision.status
            )
            if (updatedRows > 0) {
                settledCount++
            } else {
                conflictCount++
            }
        }

        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        dao.insertAuditLog(
            AuditLogEntity(
                id = "settle-${System.currentTimeMillis()}",
                timestamp = nowStr,
                category = "Prediction Settlement",
                action = "Checked ${pending.size} pending predictions against ${results.size} finished fixtures: $settledCount settled, $unresolvedCount unresolved, $conflictCount skipped/conflict.",
                operator = operator,
                status = if (conflictCount > 0) "Warning" else "Success"
            )
        )

        return SettlementReport(
            inspectedCount = pending.size,
            settledCount = settledCount,
            skippedAlreadySettled = 0,
            unresolvedCount = unresolvedCount,
            conflictCount = conflictCount
        )
    }

    /**
     * Detects whether a newly fetched score conflicts with an existing stored score.
     */
    fun hasScoreConflict(
        existingHome: Int?,
        existingAway: Int?,
        incomingHome: Int,
        incomingAway: Int
    ): Boolean {
        if (existingHome == null || existingAway == null) return false
        return existingHome != incomingHome || existingAway != incomingAway
    }
}
