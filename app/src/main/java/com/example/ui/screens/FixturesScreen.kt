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
    onFixtureClick: (String) -> Unit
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

        // Fixtures List
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(filteredFixtures) { fixture ->
                FixtureCard(fixture = fixture, onClick = { onFixtureClick(fixture.id) })
            }
        }
    }
}
