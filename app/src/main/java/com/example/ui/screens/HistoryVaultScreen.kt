package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.PredictionEntity
import com.example.viewmodel.OmegaUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryVaultScreen(
    state: OmegaUiState,
    historicalPredictions: List<PredictionEntity>
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedStatus by remember { mutableStateOf("ALL") }

    val statusFilters = listOf("ALL", "SETTLED_WON", "SETTLED_LOST", "PUSH", "VOID", "PENDING")

    val filteredRecords = historicalPredictions.filter { item ->
        val matchesSearch = item.homeTeam.contains(searchQuery, ignoreCase = true) ||
                item.awayTeam.contains(searchQuery, ignoreCase = true) ||
                item.competition.contains(searchQuery, ignoreCase = true) ||
                item.marketName.contains(searchQuery, ignoreCase = true) ||
                item.selection.contains(searchQuery, ignoreCase = true)

        val matchesStatus = selectedStatus == "ALL" || item.settlementStatus == selectedStatus
        matchesSearch && matchesStatus
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Permanent Prediction History Vault", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Immutable, append-only ledger of published predictions, model provenance, and verified settlement outcomes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }

        // Search Bar
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search by team, market, or competition...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium
            )
        }

        // Status Filter Chips
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(statusFilters) { status ->
                    FilterChip(
                        selected = selectedStatus == status,
                        onClick = { selectedStatus = status },
                        label = { Text(status) }
                    )
                }
            }
        }

        item {
            Text("Historical Records (${filteredRecords.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (filteredRecords.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("No prediction records matching current filter.", color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        } else {
            items(filteredRecords) { record ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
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
                            Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                                Text(record.competition, fontSize = 10.sp)
                            }
                            val badgeColor = when (record.settlementStatus) {
                                "SETTLED_WON" -> MaterialTheme.colorScheme.primary
                                "SETTLED_LOST" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.secondary
                            }
                            Badge(containerColor = badgeColor) {
                                Text(record.settlementStatus, fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${record.homeTeam} vs ${record.awayTeam}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Market: ${record.marketName} | Pick: ${record.selection}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${(record.probability * 100).toInt()}% Prob", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("Odds: ${record.oddsDecimal}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Model: ${record.modelName} (${record.modelVersion})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            Text("Provenance: ${record.sourceProvenance}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }

                        if (!record.actualOutcome.isNullOrBlank()) {
                            Text("Verified Outcome: ${record.actualOutcome}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Created: ${record.creationTimestamp}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            if (record.trainingEligibility) {
                                Text("✓ Training Eligible", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                }
            }
        }
    }
}
