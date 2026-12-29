package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.viewmodel.OmegaUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PredictionCentreScreen(
    state: OmegaUiState,
    onMarketFilterSelected: (String) -> Unit,
    onFixtureClick: (String) -> Unit
) {
    val markets = listOf("All", "1X2", "Over/Under 2.5", "Both Teams To Score", "Correct Score", "Corners O/U", "Asian Handicap")

    val allPredictions = state.fixtures.flatMap { fixture ->
        fixture.predictions.map { pred -> Triple(fixture, pred, fixture.competition) }
    }.filter { (_, pred, _) ->
        state.selectedMarketFilter == "All" || pred.marketName == state.selectedMarketFilter
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Multi-Market Prediction Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Autonomous probability distribution across supported football markets.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)

        // Market Filter Chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(markets) { market ->
                FilterChip(
                    selected = state.selectedMarketFilter == market,
                    onClick = { onMarketFilterSelected(market) },
                    label = { Text(market) }
                )
            }
        }

        // Predictions List
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(allPredictions) { (fixture, pred, comp) ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    onClick = { onFixtureClick(fixture.id) }
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                                Text(comp, fontSize = 10.sp)
                            }
                            Text(pred.marketName, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${fixture.homeTeam.name} vs ${fixture.awayTeam.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("Selection: ${pred.selection}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${(pred.probability * 100).toInt()}%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text("Odds: ${pred.oddsDecimal}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
}
