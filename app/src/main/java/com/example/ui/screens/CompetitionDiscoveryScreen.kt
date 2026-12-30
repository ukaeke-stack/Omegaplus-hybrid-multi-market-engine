package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.CompetitionEntity
import com.example.viewmodel.OmegaUiState

@Composable
fun CompetitionDiscoveryScreen(
    state: OmegaUiState,
    competitions: List<CompetitionEntity>,
    onDiscoverLeagues: (String) -> Unit,
    onToggleCompetition: (String, Boolean) -> Unit,
    onSyncEnabled: () -> Unit,
    onNavigateToConfig: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var countryQuery by remember { mutableStateOf("") }
    var onlyEnabled by remember { mutableStateOf(false) }

    val filtered = remember(competitions, search, onlyEnabled) {
        competitions.filter { comp ->
            val matchesText = search.isBlank() ||
                comp.name.contains(search, true) ||
                comp.country.contains(search, true)
            val matchesEnabled = !onlyEnabled || comp.syncEnabled
            matchesText && matchesEnabled
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Competition Registry", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Discover leagues, cups, women's, and youth competitions from API-Football without hardcoded caps. Discovered competitions are not counted as synchronized until fixtures are pulled.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Actual Coverage Statistics", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Countries: ${state.countriesDiscoveredCount} • Discovered: ${state.competitionsCount} • Synchronized: ${state.synchronizedCompetitionsCount}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Live Fixtures: ${state.liveFixturesCount} • Historical Imported: ${state.historicalTotalCount} • Last Sync: ${state.apiFootballLastSuccess.ifBlank { "Never" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        }

        if (!state.hasApiFootballKey && state.backendBaseUrl.isBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("API-Football Not Configured", fontWeight = FontWeight.Bold)
                        Text(
                            "Add an API-Football key or HTTPS backend proxy to discover competitions and pull live fixtures.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(onClick = onNavigateToConfig, modifier = Modifier.testTag("go_to_api_config_button")) {
                            Text("Configure API-Football")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = countryQuery,
                        onValueChange = { countryQuery = it },
                        label = { Text("Country Filter (blank = all supported)") },
                        placeholder = { Text("e.g. England, Spain, Nigeria") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onDiscoverLeagues(countryQuery.trim()) },
                            enabled = !state.isSyncing && (state.hasApiFootballKey || state.backendBaseUrl.isNotBlank()),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("discover_leagues_button")
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Discover")
                        }
                        OutlinedButton(
                            onClick = onSyncEnabled,
                            enabled = !state.isSyncing && competitions.any { it.syncEnabled },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sync_enabled_leagues_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Enabled")
                        }
                    }
                    if (state.syncStatusMessage.isNotBlank()) {
                        Text(state.syncStatusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search discovered competitions (${filtered.size})") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            FilterChip(
                selected = onlyEnabled,
                onClick = { onlyEnabled = !onlyEnabled },
                label = { Text("Enabled for Sync Only (${competitions.count { it.syncEnabled }})") }
            )
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    "No competitions stored yet. Configure API-Football and tap Discover to load competitions.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            items(filtered, key = { it.id }) { comp ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(comp.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "${comp.country} • ${comp.type} • Season ${comp.season.ifBlank { "N/A" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (comp.isWomen) {
                                    Badge { Text("Women", fontSize = 9.sp) }
                                }
                                if (comp.isYouth) {
                                    Badge(containerColor = MaterialTheme.colorScheme.tertiaryContainer) { Text("Youth", fontSize = 9.sp) }
                                }
                                if (comp.lastSyncedTimestamp.isNotBlank()) {
                                    Text("Synced: ${comp.lastSyncedTimestamp}", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                        Switch(
                            checked = comp.syncEnabled,
                            onCheckedChange = { onToggleCompetition(comp.id, it) }
                        )
                    }
                }
            }
        }
    }
}
