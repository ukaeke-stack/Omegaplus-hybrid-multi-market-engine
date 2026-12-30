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
    onToggleSelection: (Fixture, MarketPrediction) -> Unit = { _, _ -> }
) {
    val markets = listOf(
        "All",
        "1X2",
        "Double Chance",
        "Draw No Bet",
        "Over/Under 1.5",
        "Over/Under 2.5",
        "Over/Under 3.5",
        "Team Goals",
        "Both Teams To Score",
        "Correct Score",
        "Asian Handicap",
        "European Handicap",
        "Corners O/U",
        "Cards O/U",
        "First-Half Goals"
    )

    val allPredictions = state.fixtures.flatMap { fixture ->
        fixture.predictions.map { pred -> Triple(fixture, pred, fixture.competition) }
    }.filter { (_, pred, _) ->
        state.selectedMarketFilter == "All" || pred.marketName == state.selectedMarketFilter
    }

    val selectedKeys = state.selectedPredictionsBasket
        .map { "${it.first.id}::${it.second.marketName}::${it.second.selection}" }
        .toSet()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Multi-Market Prediction Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Exact bivariate score matrix markets. Corners, Cards, and First-Half Goals appear only when real market-specific inputs are available.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)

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

        if (allPredictions.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Text(
                    "No predictions generated for '${state.selectedMarketFilter}' because the required historical inputs (e.g., team corners, cards, or half-time xG) are not yet available for the loaded fixtures.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(allPredictions) { (fixture, pred, comp) ->
                    val isSelected = selectedKeys.contains("${fixture.id}::${pred.marketName}::${pred.selection}")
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
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                                        Text(comp, fontSize = 10.sp)
                                    }
                                    Badge(
                                        containerColor = if (fixture.isLiveData) MaterialTheme.colorScheme.tertiaryContainer
                                        else MaterialTheme.colorScheme.secondaryContainer
                                    ) {
                                        Text(if (fixture.isLiveData) "LIVE" else "SEED", fontSize = 9.sp)
                                    }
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
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${(pred.probability * 100).toInt()}%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                        Text("Fair Odds: ${pred.oddsDecimal}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                    IconButton(
                                        onClick = { onToggleSelection(fixture, pred) },
                                        modifier = Modifier.testTag("pred_basket_toggle_${fixture.id}_${pred.marketName}_${pred.selection}")
                                    ) {
                                        Icon(
                                            imageVector = if (isSelected) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                            contentDescription = if (isSelected) "Remove ${pred.selection} from basket" else "Add ${pred.selection} to basket",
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
    }
}
