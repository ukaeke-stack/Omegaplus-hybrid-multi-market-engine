package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.room.PredictionEntity
import com.example.intelligence.OmegaModelPipeline
import com.example.viewmodel.OmegaUiState
import kotlin.math.roundToInt

private data class MarketAnalyticsSummary(
    val marketName: String,
    val settledCount: Int,
    val wonCount: Int,
    val accuracyPct: Double,
    val logLoss: Double,
    val brierScore: Double
)

@Composable
fun AnalyticsScreen(
    state: OmegaUiState,
    historicalPredictions: List<PredictionEntity> = emptyList()
) {
    val settledRecords = remember(historicalPredictions) {
        historicalPredictions.filter {
            it.settlementStatus == "SETTLED_WON" || it.settlementStatus == "SETTLED_LOST"
        }
    }

    val marketBreakdown = remember(settledRecords) {
        settledRecords
            .groupBy { it.marketName }
            .map { (market, items) ->
                val outcomes = items.map { if (it.settlementStatus == "SETTLED_WON") 1 else 0 }
                val probs = items.map { it.probability }
                val won = outcomes.sum()
                val acc = ((won.toDouble() / items.size) * 1000.0).roundToInt() / 10.0
                val ll = OmegaModelPipeline.computeLogLoss(probs, outcomes)
                val brier = OmegaModelPipeline.computeBrierScore(probs, outcomes)
                MarketAnalyticsSummary(
                    marketName = market,
                    settledCount = items.size,
                    wonCount = won,
                    accuracyPct = acc,
                    logLoss = ll,
                    brierScore = brier
                )
            }
            .sortedByDescending { it.settledCount }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Permanent Performance Ledger", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Independently verifiable settlement ledger and calibration analytics derived strictly from settled Room records.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = "Total Settled",
                    value = "${state.settledPredictionsCount}",
                    subtitle = "${state.pendingPredictionsCount} pending in vault",
                    icon = Icons.Default.Assessment
                )
                MetricCard(
                    modifier = Modifier.weight(1f),
                    title = "Win Rate",
                    value = state.overallWinRate?.let { "$it%" } ?: "N/A",
                    subtitle = if (state.settledPredictionsCount == 0) "Awaiting settled results" else "Chronological Audit",
                    icon = Icons.Default.CheckCircle
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Model Calibration & Brier Score", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val brier = state.brierScoreAverage
                    if (brier == null || settledRecords.isEmpty()) {
                        Text(
                            "Brier Score Average: N/A (target < 0.20)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "No settled predictions recorded yet. Calibration progress will appear automatically once fixtures finish and settle.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "Brier Score Average: $brier (Lower is better, target < 0.20)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        val qualityBar = (1.0 - (brier / 0.5).coerceIn(0.0, 1.0)).toFloat()
                        LinearProgressIndicator(progress = { qualityBar }, modifier = Modifier.fillMaxWidth())
                        Text(
                            "Computed from ${settledRecords.size} settled prediction(s) stored locally in the immutable History Vault.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Text("Market Performance Breakdown", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (marketBreakdown.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Text(
                        "No market-level performance metrics available yet. Sync live fixtures and run settlement after matches complete.",
                        modifier = Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(marketBreakdown, key = { it.marketName }) { row ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        MarketPerfRow(
                            market = "${row.marketName} (n=${row.settledCount})",
                            accuracy = "${row.accuracyPct}% (${row.wonCount}/${row.settledCount})",
                            logLoss = "Log Loss: ${row.logLoss} • Brier: ${row.brierScore}"
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MarketPerfRow(market: String, accuracy: String, logLoss: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(market, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(accuracy, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(logLoss, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
