package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.HistoricalMatchEntity
import com.example.viewmodel.OmegaUiState

@Composable
fun HistoricalImportScreen(
    state: OmegaUiState,
    recentMatches: List<HistoricalMatchEntity>,
    onImportUri: (Uri) -> Unit,
    onFetchFootballDataOpenCsv: (String, String) -> Unit
) {
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onImportUri(uri)
        }
    }

    var selectedSeason by remember { mutableStateOf("2425") }
    var selectedDiv by remember { mutableStateOf("E0") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Historical Data Import", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Import World Football Data (WFD) ZIP/CSV archives or Football-Data.co.uk CSVs. Missing kickoff times are never fabricated.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        // Dataset Classification Breakdown
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatChipCard(Modifier.weight(1f), "Total Stored", "${state.historicalTotalCount}")
                StatChipCard(Modifier.weight(1f), "Training Eligible", "${state.historicalTrainingEligibleCount}")
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatChipCard(Modifier.weight(1f), "Statistically Usable", "${state.historicalStatUsableCount}")
                StatChipCard(Modifier.weight(1f), "Imported Only", "${state.historicalImportedOnlyCount}")
            }
        }

        // WFD v1.0.0 Status Notice
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "WFD v1.0.0 (wfd-match-results-v1.0.0.zip) is not bundled in this repository. Use the device file picker below to import a verified WFD ZIP or CSV archive (SHA-256 checksum recorded automatically).",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        // SAF File Picker Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Import Local CSV or ZIP Archive", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Uses Android's zero-permission document picker. Supports WFD and Football-Data.co.uk column formats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Button(
                        onClick = { filePicker.launch(arrayOf("text/csv", "text/comma-separated-values", "application/zip", "application/octet-stream", "*/*")) },
                        enabled = !state.isImportingHistorical,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("import_csv_zip_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (state.isImportingHistorical) "Importing..." else "Select CSV / ZIP File")
                    }
                }
            }
        }

        // Football-Data.co.uk Open HTTPS Sync Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Fetch Football-Data.co.uk CSV", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = selectedDiv,
                            onValueChange = { selectedDiv = it.uppercase() },
                            label = { Text("Division (E0, SP1, D1)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = selectedSeason,
                            onValueChange = { selectedSeason = it },
                            label = { Text("Season (2425)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedButton(
                        onClick = { onFetchFootballDataOpenCsv(selectedDiv.trim(), selectedSeason.trim()) },
                        enabled = !state.isImportingHistorical,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("fetch_football_data_csv_button")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Download & Import Season CSV")
                    }
                }
            }
        }

        if (state.historicalImportStatus.isNotBlank()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Text(
                        state.historicalImportStatus,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        item {
            Text("Recent Imported Matches (${recentMatches.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (recentMatches.isEmpty()) {
            item {
                Text(
                    "No historical match records imported yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            items(recentMatches.take(40), key = { it.id }) { m ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${m.homeTeam} ${m.fullTimeHome}–${m.fullTimeAway} ${m.awayTeam}", fontWeight = FontWeight.SemiBold)
                            Text(
                                "${m.competition} • ${m.matchDate}${if (!m.kickoffTime.isNullOrBlank()) " ${m.kickoffTime}" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                        Badge(
                            containerColor = if (m.chronologyStatus == "TRAINING_ELIGIBLE")
                                MaterialTheme.colorScheme.primaryContainer
                            else
                                MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(m.chronologyStatus, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatChipCard(modifier: Modifier, label: String, value: String) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}
