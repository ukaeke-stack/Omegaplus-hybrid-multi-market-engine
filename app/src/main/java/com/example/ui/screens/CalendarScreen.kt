package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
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
fun CalendarScreen(
    state: OmegaUiState,
    onDateSelected: (String) -> Unit,
    onFixtureClick: (String) -> Unit
) {
    val dates = listOf("All", "2026-12-29", "2026-12-30", "2026-12-31", "2027-01-01")

    val filteredFixtures = state.fixtures.filter { fixture ->
        state.selectedDateFilter == "All" || fixture.dateString == state.selectedDateFilter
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
                Text("Advanced Analysis Calendar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text("Select single or multiple dates to inspect historical fixtures, saved predictions, and outcomes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }

        // Date selection chips
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                dates.forEach { date ->
                    FilterChip(
                        selected = state.selectedDateFilter == date,
                        onClick = { onDateSelected(date) },
                        label = { Text(date) }
                    )
                }
            }
        }

        item {
            Text("Fixtures for Selected Date (${state.selectedDateFilter})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        items(filteredFixtures) { fixture ->
            FixtureCard(fixture = fixture, onClick = { onFixtureClick(fixture.id) })
        }
    }
}
