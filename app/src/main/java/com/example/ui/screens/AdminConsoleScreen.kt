package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.ProviderStateEntity
import com.example.data.room.TrainingJobEntity
import com.example.viewmodel.OmegaUiState

@Composable
fun AdminConsoleScreen(
    state: OmegaUiState,
    providerStates: List<ProviderStateEntity> = emptyList(),
    trainingJobs: List<TrainingJobEntity> = emptyList(),
    onTestProvider: (String) -> Unit,
    onToggleProviderPause: (String, Boolean) -> Unit = { _, _ -> },
    onSyncNow: () -> Unit = {},
    onRunSettlement: () -> Unit = {},
    onRunDatasetValidation: () -> Unit = {},
    onStartEligibleTraining: () -> Unit = {},
    onRefreshBackendOverview: () -> Unit = {},
    onRunBackendJob: (String) -> Unit = {},
    onRefreshSportyBetStatus: () -> Unit = {}
) {
    var showFailedOnly by remember { mutableStateOf(false) }

    val displayedLogs = remember(state.auditLogs, showFailedOnly) {
        if (!showFailedOnly) state.auditLogs
        else state.auditLogs.filter {
            it.status.contains("Error", true) ||
                it.status.contains("Fail", true) ||
                it.status.contains("Retry", true) ||
                it.status.contains("Warning", true) ||
                it.status.contains("Insufficient", true)
        }
    }

    val failedJobs = remember(trainingJobs) {
        trainingJobs.filter {
            it.status.contains("Fail", true) ||
                it.status.contains("Unreachable", true) ||
                it.status.contains("Not Deployed", true) ||
                it.status.contains("Insufficient", true)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Administrator Console", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Live provider status, coverage stats, dataset validation, training jobs, WorkManager health, and audit logs.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
        }

        // System Overview, Coverage & DB Row Counts
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Database & Operational Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("API-Football Status: ${state.apiFootballStatus} • Last Success: ${state.apiFootballLastSuccess.ifBlank { "Never" }}", style = MaterialTheme.typography.bodySmall)
                    Text("Coverage: ${state.countriesDiscoveredCount} countries • ${state.competitionsCount} discovered • ${state.synchronizedCompetitionsCount} synced", style = MaterialTheme.typography.bodySmall)
                    Text("Fixtures: ${state.fixtures.size} (${state.liveFixturesCount} live, ${state.seededFixturesCount} seed)", style = MaterialTheme.typography.bodySmall)
                    Text("Predictions Vault: ${state.totalPredictionsCount} (${state.pendingPredictionsCount} pending, ${state.settledPredictionsCount} settled)", style = MaterialTheme.typography.bodySmall)
                    Text("Historical Matches: ${state.historicalTotalCount} (${state.historicalTrainingEligibleCount} training-eligible)", style = MaterialTheme.typography.bodySmall)
                    Text("Training Jobs: ${trainingJobs.size} (${failedJobs.size} failed/insufficient)", style = MaterialTheme.typography.bodySmall)
                    Text("Commands: ${state.commandHistoryCount} • SportyBet Codes: ${state.bookingCodesCount} • Audit Logs: ${state.auditLogCount}", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("WorkManager: ${state.workManagerStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text("Backend ML Service: ${state.backendStatus}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)

                    // Row 1: Sync Now & Run Settlement
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onSyncNow,
                            enabled = !state.isSyncing,
                            modifier = Modifier.weight(1f).testTag("admin_sync_now_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Now")
                        }
                        OutlinedButton(
                            onClick = onRunSettlement,
                            modifier = Modifier.weight(1f).testTag("admin_settle_button")
                        ) {
                            Text("Run Settlement")
                        }
                    }
                    // Row 2: Run Dataset Validation & Start Eligible Training
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = onRunDatasetValidation,
                            modifier = Modifier.weight(1f).testTag("admin_validate_dataset_button")
                        ) {
                            Text("Validate Data")
                        }
                        OutlinedButton(
                            onClick = onStartEligibleTraining,
                            modifier = Modifier.weight(1f).testTag("admin_start_training_button")
                        ) {
                            Text("Start Training")
                        }
                    }

                    if (state.adminStatusMessage.isNotBlank()) {
                        Text(state.adminStatusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    } else if (state.syncStatusMessage.isNotBlank()) {
                        Text(state.syncStatusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Live Backend Service & Truth Engine Telemetry Card
        item {
            val ov = state.backendOverview
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_backend_overview_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Backend Service & Truth Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        TextButton(
                            onClick = onRefreshBackendOverview,
                            enabled = !state.isLoadingBackendOverview,
                            modifier = Modifier.testTag("admin_refresh_backend_button")
                        ) {
                            Text(if (state.isLoadingBackendOverview) "Loading..." else "Refresh")
                        }
                    }
                    if (ov == null || !ov.reachable) {
                        Text(
                            ov?.message?.ifBlank { "Backend not configured / unreachable. Configure HTTPS Backend URL & Bearer Token in API-Football Configuration." }
                                ?: "Backend not configured / unreachable. No simulated metrics displayed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    } else {
                        Text("Backend v${ov.backendVersion} • DB: ${ov.databaseEngine} (${if (ov.databaseHealthy) "Healthy" else "Degraded"})", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "API-Football: ${if (ov.apiFootballConfigured) "Configured" else "Not Set"}" +
                                (if (ov.apiFootballPlan.isNotBlank()) " • Plan: ${ov.apiFootballPlan}" else "") +
                                (if (ov.apiFootballQuotaRemaining != null && ov.apiFootballQuotaLimit != null) " • Quota: ${ov.apiFootballQuotaRemaining}/${ov.apiFootballQuotaLimit}" else ""),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("Discovery: ${ov.countriesCount} countries • ${ov.competitionsCount} competitions", style = MaterialTheme.typography.bodySmall)
                        Text("Truth Engine: raw=${ov.rawImportedCount} • canonical=${ov.validatedCanonicalCount} • eligible=${ov.trainingEligibleCount}", style = MaterialTheme.typography.bodySmall)
                        Text("Vault: ${ov.predictionCount} predictions • ${ov.settledCount} settled" + (ov.roiPct?.let { " • ROI: $it%" } ?: ""), style = MaterialTheme.typography.bodySmall)
                        Text("Models: ${ov.modelVersionsCount} versions • Last Training: ${ov.lastTrainingSummary}", style = MaterialTheme.typography.bodySmall)
                        Text("Recent Jobs: ${ov.recentJobsCount} • Errors/Warnings: ${ov.recentErrorsCount}", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { onRunBackendJob("validate") }, modifier = Modifier.weight(1f)) { Text("Validate") }
                            OutlinedButton(onClick = { onRunBackendJob("settle") }, modifier = Modifier.weight(1f)) { Text("Settle") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { onRunBackendJob("evaluate_retrain") }, modifier = Modifier.weight(1f)) { Text("Auto-Retrain") }
                            OutlinedButton(onClick = { onRunBackendJob("provider_health") }, modifier = Modifier.weight(1f)) { Text("API Health") }
                        }
                    }
                }
            }
        }

        // SportyBet Nigeria Integration Status Card
        item {
            val isConnected = state.sportybetAdminStatus == "Connected"
            val isRestrictedOrAuth = state.sportybetAdminStatus == "Access restricted" ||
                state.sportybetAdminStatus == "Authentication required"
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_sportybet_status_card"),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isConnected -> MaterialTheme.colorScheme.primaryContainer
                        isRestrictedOrAuth -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                )
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "SportyBet Integration Status",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Badge(
                            modifier = Modifier.testTag("admin_sportybet_status_badge"),
                            containerColor = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        ) {
                            Text(
                                text = state.sportybetAdminStatus,
                                color = if (isConnected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onError,
                                fontSize = 10.sp
                            )
                        }
                    }
                    Text(
                        text = state.sportybetStatusMessage,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!isConnected) {
                        Text(
                            text = "Partner Requirements: ${state.sportybetAuthorizationRequirements}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onRefreshSportyBetStatus,
                        enabled = !state.isCheckingSportybet,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_refresh_sportybet_button")
                    ) {
                        Text(if (state.isCheckingSportybet) "Checking SportyBet..." else "Refresh SportyBet Status")
                    }
                }
            }
        }

        // Live Room-backed Provider States
        item {
            Text("Provider Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (providerStates.isNotEmpty()) {
            items(providerStates, key = { it.providerName }) { ps ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(ps.providerName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Badge(
                                containerColor = when {
                                    ps.isPaused -> MaterialTheme.colorScheme.secondaryContainer
                                    ps.status.startsWith("Connected") -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.errorContainer
                                }
                            ) {
                                Text(if (ps.isPaused) "Paused" else ps.status, fontSize = 10.sp)
                            }
                        }
                        Text(
                            "Requests: ${ps.requestCount} • Last Success: ${ps.lastSuccessTimestamp.ifBlank { "Never" }}" +
                                if (ps.rateLimitRemaining != null && ps.rateLimitLimit != null) " • Quota: ${ps.rateLimitRemaining}/${ps.rateLimitLimit}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        if (ps.lastError.isNotBlank()) {
                            Text("Last Error: ${ps.lastError}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { onTestProvider(ps.providerName) }, modifier = Modifier.weight(1f)) {
                                Text("Test")
                            }
                            OutlinedButton(onClick = { onToggleProviderPause(ps.providerName, !ps.isPaused) }, modifier = Modifier.weight(1f)) {
                                Icon(if (ps.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (ps.isPaused) "Resume" else "Pause")
                            }
                        }
                    }
                }
            }
        }

        // Static reference provider entries (fallback diagnostic list)
        items(state.providers) { provider ->
            if (providerStates.none { it.providerName.equals(provider.name, true) }) {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(provider.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                                Text(provider.status, fontSize = 10.sp)
                            }
                        }
                        Text("Last Success: ${provider.lastSuccess} | Latency: ${provider.latencyMs}ms", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        OutlinedButton(onClick = { onTestProvider(provider.name) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Test Connection")
                        }
                    }
                }
            }
        }

        // Failed / Warning Jobs Filter Toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("System Audit Logs (${displayedLogs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FilterChip(
                    selected = showFailedOnly,
                    onClick = { showFailedOnly = !showFailedOnly },
                    label = { Text(if (showFailedOnly) "Showing Issues" else "View Failed Jobs") },
                    modifier = Modifier.testTag("admin_view_failed_jobs_chip")
                )
            }
        }

        if (showFailedOnly && failedJobs.isNotEmpty()) {
            items(failedJobs, key = { it.id }) { job ->
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${job.modelName} — ${job.status}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(job.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text("Started: ${job.startedAt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        if (displayedLogs.isEmpty()) {
            item {
                Text(
                    if (showFailedOnly) "No failed jobs or error logs recorded." else "No audit entries recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        } else {
            items(displayedLogs, key = { it.id }) { log ->
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(log.category, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(log.timestamp, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        Text(log.action, style = MaterialTheme.typography.bodyMedium)
                        Text("Operator: ${log.operator} | Status: ${log.status}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}
