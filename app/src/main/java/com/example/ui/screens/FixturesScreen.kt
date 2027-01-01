package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.OmegaRepository
import com.example.viewmodel.OmegaUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FixturesScreen(
    state: OmegaUiState,
    onSearchQueryChanged: (String) -> Unit,
    onCompetitionSelected: (String) -> Unit,
    onFixtureClick: (String) -> Unit,
    onSyncFixtures: () -> Unit
) {
    val filteredFixtures = state.fixtures.filter { fixture ->
        val matchesSearch = fixture.homeTeam.name.contains(state.searchQuery, ignoreCase = true) ||
                fixture.awayTeam.name.contains(state.searchQuery, ignoreCase = true) ||
                fixture.competition.contains(state.searchQuery, ignoreCase = true)
        val matchesComp = state.selectedCompetition == "All" || fixture.competition == state.selectedCompetition
        matchesSearch && matchesComp
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Fixture Centre & Intelligence", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        // Search Bar
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchQueryChanged,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search teams, competitions...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium
        )

        val dynamicCompetitions = (state.fixtures.map { it.competition } + OmegaRepository.competitions)
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

        // Competition Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                FilterChip(
                    selected = state.selectedCompetition == "All",
                    onClick = { onCompetitionSelected("All") },
                    label = { Text("All Leagues") }
                )
            }
            items(dynamicCompetitions) { comp ->
                FilterChip(
                    selected = state.selectedCompetition == comp,
                    onClick = { onCompetitionSelected(comp) },
                    label = { Text(comp) }
                )
            }
        }

        // Sync is available directly where the user expects to see fixtures.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onSyncFixtures,
                enabled = !state.isSyncing,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (state.isSyncing) "Refreshing..." else "Refresh Public Fixtures")
            }
            Text(
                "${filteredFixtures.size} shown / ${state.fixtures.size} loaded",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
        }
        if (state.syncStatusMessage.isNotBlank()) {
            Text(state.syncStatusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        // Fixtures List
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            if (filteredFixtures.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No public fixtures loaded", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                if (state.isSyncing) "The app is retrieving fixtures from the central public data service."
                                else "Tap Refresh Public Fixtures. If the result remains empty, the sync status above will show the provider or storage error.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            } else {
                items(filteredFixtures, key = { it.id }) { fixture ->
                    FixtureCard(fixture = fixture, onClick = { onFixtureClick(fixture.id) })
                }
            }
        }
    }
}
