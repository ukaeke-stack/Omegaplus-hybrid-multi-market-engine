package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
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
fun MatchDetailScreen(
    state: OmegaUiState,
    onBack: () -> Unit,
    onToggleSelection: (Fixture, MarketPrediction) -> Unit = { _, _ -> }
) {
    val fixture = state.selectedFixture
    val selectedKeys = state.selectedPredictionsBasket
        .map { "${it.first.id}::${it.second.marketName}::${it.second.selection}" }
        .toSet()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(fixture?.competition ?: "Match Analysis") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        if (fixture == null) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Fixture not found.")
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Match Header Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(fixture.kickoffTime, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fixture.homeTeam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Form: ${fixture.homeTeam.form.joinToString(" ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                            Text("vs", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.outline)
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fixture.awayTeam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Form: ${fixture.awayTeam.form.joinToString(" ")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Expected Goals (xG): Home ${fixture.xGHome}", style = MaterialTheme.typography.bodyMedium)
                            Text("Away ${fixture.xGAway}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            // Gemini AI Tactical Scouting Report
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Gemini AI Tactical Scouting & Value Insight", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        if (state.isAiLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text("Synthesizing tactical data and running ensemble models...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        } else {
                            Text(
                                text = state.aiReport,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            // Multi-Market Predictions Header
            item {
                Text("Multi-Market Intelligence Predictions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }

            items(fixture.predictions) { prediction ->
                val isSelected = selectedKeys.contains("${fixture.id}::${prediction.marketName}::${prediction.selection}")
                MarketPredictionRow(
                    prediction = prediction,
                    isSelected = isSelected,
                    onToggleSelection = { onToggleSelection(fixture, prediction) },
                    testTag = "detail_basket_toggle_${fixture.id}_${prediction.marketName}_${prediction.selection}"
                )
            }
        }
    }
}

@Composable
fun MarketPredictionRow(
    prediction: MarketPrediction,
    isSelected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    testTag: String = ""
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(prediction.marketName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                Text(prediction.selection, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text("Model: ${prediction.modelName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(horizontalAlignment = Alignment.End) {
                    Text("${(prediction.probability * 100).toInt()}% Prob", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("Odds: ${prediction.oddsDecimal}", style = MaterialTheme.typography.bodyMedium)
                    Badge(containerColor = MaterialTheme.colorScheme.tertiaryContainer) {
                        Text(prediction.confidence, fontSize = 10.sp)
                    }
                }
                IconButton(
                    onClick = onToggleSelection,
                    modifier = if (testTag.isNotBlank()) Modifier.testTag(testTag) else Modifier
                ) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = if (isSelected) "Remove ${prediction.selection} from basket" else "Add ${prediction.selection} to basket",
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                }
            }
        }
    }
}
