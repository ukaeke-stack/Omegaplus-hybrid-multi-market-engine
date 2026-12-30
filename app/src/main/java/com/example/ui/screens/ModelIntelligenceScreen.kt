package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.room.ModelVersionEntity
import com.example.data.room.TrainingJobEntity
import com.example.viewmodel.OmegaUiState

@Composable
fun ModelIntelligenceScreen(
    state: OmegaUiState,
    modelVersions: List<ModelVersionEntity> = emptyList(),
    trainingJobs: List<TrainingJobEntity> = emptyList(),
    onRetrainModel: (String) -> Unit,
    onTriggerRemoteTraining: (String) -> Unit = {}
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Psychology, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Model Laboratory", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "Strict separation of on-device mathematical inference, chronological evaluation, and remote backend training.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        // Honest 3-Tier Execution Architecture Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Execution Separation Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text("• On-Device Inference: Active (Poisson / Dixon-Coles / Dynamic Elo)", style = MaterialTheme.typography.bodySmall)
                    Text("• On-Device Evaluation: Active (${state.settledPredictionsCount} settled predictions; ${state.historicalTrainingEligibleCount} training-eligible historical rows)", style = MaterialTheme.typography.bodySmall)
                    Text("• Remote Training Backend: ${state.backendStatus}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { onTriggerRemoteTraining("Omega-Hybrid-Elo-DC") },
                        modifier = Modifier.fillMaxWidth().testTag("trigger_remote_train_button")
                    ) {
                        Text("Request Remote Backend Training")
                    }
                }
            }
        }

        // Active Configured Models
        items(state.models) { model ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(model.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Family: ${model.family}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                            Text(model.status, fontSize = 10.sp)
                        }
                    }

                    Text("Markets: ${model.marketSupported}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    Button(
                        onClick = { onRetrainModel(model.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Evaluate On Real Settled Data")
                    }
                }
            }
        }

        // Database-Backed Evaluated Model Versions
        if (modelVersions.isNotEmpty()) {
            item {
                Text("Evaluated Model Registry (${modelVersions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(modelVersions, key = { it.id }) { mv ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${mv.name} (${mv.version}) — ${mv.status}", fontWeight = FontWeight.Bold)
                        Text(
                            "Brier: ${mv.brierScore ?: "N/A"} • Log Loss: ${mv.logLoss ?: "N/A"} • ECE: ${mv.calibrationError ?: "N/A"} • Samples: ${mv.datasetSize}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Text("Source: ${mv.source} • ${mv.trainedAt}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }

        // Training / Evaluation Job History
        item {
            Text("Evaluation & Training Jobs (${trainingJobs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (trainingJobs.isEmpty()) {
            item {
                Text("No training or evaluation jobs recorded yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            }
        } else {
            items(trainingJobs, key = { it.id }) { job ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(job.modelName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                            Badge { Text(job.status, fontSize = 9.sp) }
                        }
                        if (job.notes.isNotBlank()) {
                            Text(job.notes, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Started: ${job.startedAt} • Samples: ${job.sampleCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }
}
