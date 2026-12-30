package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.OmegaRepository
import com.example.viewmodel.OmegaUiState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    state: OmegaUiState,
    onDateSelected: (String) -> Unit,
    onFixtureClick: (String) -> Unit
) {
    val todayIso = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
    val dates = remember(state.fixtures, todayIso) {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val rollingDates = (-1..3).map { offset ->
            Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time.let { sdf.format(it) }
        }
        (listOf("All") + rollingDates +
            state.fixtures.map { it.dateString }.filter { it.isNotBlank() })
            .distinct()
            .sortedWith(compareBy({ it != "All" }, { it }))
    }
    val competitions = remember(state.fixtures) {
        (state.fixtures.map { it.competition } + OmegaRepository.competitions)
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    var selectedCompetition by remember { mutableStateOf("All") }

    val filteredFixtures = state.fixtures.filter { fixture ->
        val matchesDate = state.selectedDateFilter == "All" || fixture.dateString == state.selectedDateFilter
        val matchesComp = selectedCompetition == "All" || fixture.competition == selectedCompetition
        matchesDate && matchesComp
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
                Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Analysis Calendar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Select match dates and competition filters to retrieve scheduled fixtures and historical records without re-generating predictions.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }

        // Date selection chips
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Match Date Filter", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(dates) { date ->
                        FilterChip(
                            selected = state.selectedDateFilter == date,
                            onClick = { onDateSelected(date) },
                            label = { Text(if (date == todayIso) "Today ($date)" else date) }
                        )
                    }
                }
            }
        }

        // Competition filter chips
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Competition Filter", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedCompetition == "All",
                            onClick = { selectedCompetition = "All" },
                            label = { Text("All Competitions") }
                        )
                    }
                    items(competitions) { comp ->
                        FilterChip(
                            selected = selectedCompetition == comp,
                            onClick = { selectedCompetition = comp },
                            label = { Text(comp) }
                        )
                    }
                }
            }
        }

        item {
            Text("Fixtures for ${state.selectedDateFilter} (${filteredFixtures.size} found)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (filteredFixtures.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("No fixtures matching the selected date and competition filter.", color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        } else {
            items(filteredFixtures) { fixture ->
                FixtureCard(fixture = fixture, onClick = { onFixtureClick(fixture.id) })
            }
        }
    }
}
