package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Fixture
import com.example.data.MarketPrediction
import com.example.viewmodel.OmegaUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PredictionCentreScreen(
    state: OmegaUiState,
    onMarketFilterSelected: (String) -> Unit,
    onFixtureClick: (String) -> Unit,
    onToggleSelection: (Fixture, MarketPrediction) -> Unit = { _, _ -> },
    onGenerateBackendPredictions: (Fixture) -> Unit = {}
) {
    val markets = listOf(
        "All", "1X2", "Double Chance", "Draw No Bet", "Over/Under 1.5",
        "Over/Under 2.5", "Over/Under 3.5", "Team Goals", "Both Teams To Score",
        "Correct Score", "Asian Handicap", "European Handicap", "Corners O/U",
        "Cards O/U", "First-Half Goals"
    )
    val allPredictions = state.fixtures.flatMap { fixture ->
        fixture.predictions.map { pred -> Triple(fixture, pred, fixture.competition) }
    }.filter { (_, pred, _) ->
        state.selectedMarketFilter == "All" || pred.marketName == state.selectedMarketFilter
    }
    val selectedKeys = state.selectedPredictionsBasket
        .map { "${it.first.id}::${it.second.marketName}::${it.second.selection}" }.toSet()
    // The public feed includes SportScore and OpenFootball as well as API-Football.
    // Show every genuine provider fixture; only API-Football records are eligible for
    // the current Champion prediction endpoint.
    val providerFixtures = state.fixtures
    val championEligibleFixtures = providerFixtures.filter {
        it.providerSource.contains("API-Football", ignoreCase = true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Multi-Market Prediction Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                "Production predictions are requested from the backend Champion model. Local reference estimates are not treated as backend predictions.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(markets) { market ->
                    FilterChip(
                        selected = state.selectedMarketFilter == market,
                        onClick = { onMarketFilterSelected(market) },
                        label = { Text(market) }
                    )
                }
            }
        }
        if (providerFixtures.isNotEmpty()) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Backend Champion", fontWeight = FontWeight.Bold)
                    if (state.isGeneratingBackendPredictions) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(
                        state.backendPredictionStatus.ifBlank {
                            "Champion generation currently requires an API-Football-sourced fixture. Other public-source fixtures are listed below."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    state.backendPredictionRows.forEachIndexed { index, row ->
                        Text(
                            "${row.optString("market", "Market")} — ${row.optString("selection", "Selection")} | ${row.optString("probability", "—")}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
        item {
            Text("Available public fixtures (${providerFixtures.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (providerFixtures.isEmpty()) {
            item {
                Text("No API-Football fixtures are loaded. Sync provider fixtures before requesting backend predictions.", color = MaterialTheme.colorScheme.outline)
            }
        } else {
            items(providerFixtures, key = { "backend-${it.id}" }) { fixture ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(fixture.competition, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("${fixture.homeTeam.name} vs ${fixture.awayTeam.name}", fontWeight = FontWeight.SemiBold)
                        Text("Kick-off: ${fixture.kickoffTime}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (fixture.providerSource.contains("API-Football", ignoreCase = true)) {
                                Button(
                                    onClick = { onGenerateBackendPredictions(fixture) },
                                    enabled = !state.isGeneratingBackendPredictions,
                                    modifier = Modifier.testTag("backend_generate_${fixture.id}")
                                ) { Text("Generate with Champion") }
                            } else {
                                Text("Source: ${fixture.providerSource} • Champion endpoint not enabled for this source", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                            OutlinedButton(onClick = { onFixtureClick(fixture.id) }) { Text("Details") }
                        }
                    }
                }
            }
        }
        }
        if (providerFixtures.isEmpty()) {
            item {
                Text("No public fixtures are loaded. Open Fixture Centre and use Refresh Public Fixtures to retry the central feed.", color = MaterialTheme.colorScheme.outline)
            }
        }
        item {
            Text("Existing local predictions (${allPredictions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (allPredictions.isEmpty()) {
            item {
                Text(
                    "No local reference predictions match '${state.selectedMarketFilter}'. Backend-generated predictions are shown separately above.",
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            items(allPredictions, key = { "${it.first.id}::${it.second.marketName}::${it.second.selection}" }) { (fixture, pred, comp) ->
                val isSelected = selectedKeys.contains("${fixture.id}::${pred.marketName}::${pred.selection}")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(comp, fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
                            Text(pred.marketName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${fixture.homeTeam.name} vs ${fixture.awayTeam.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("Selection: ${pred.selection}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${(pred.probability * 100).toInt()}%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text("Fair odds: ${pred.oddsDecimal}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                            IconButton(
                                onClick = { onToggleSelection(fixture, pred) },
                                modifier = Modifier.testTag("pred_basket_toggle_${fixture.id}_${pred.marketName}_${pred.selection}")
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                    contentDescription = if (isSelected) "Remove from basket" else "Add to basket",
                                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
