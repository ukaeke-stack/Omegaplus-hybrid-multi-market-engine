package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.viewmodel.OmegaUiState

const val API_FOOTBALL_BACKEND_DISCLOSURE =
    "The API-Football key is server-side only. Configure API_FOOTBALL_KEY in the Render service environment variables; never enter it in this Android app."

@Composable
fun CommandCenterScreen(
    state: OmegaUiState,
    onExecuteCommand: (String) -> Unit,
    onSaveBackendApiKey: (String) -> Unit = {},
    onTestBackendApiKey: () -> Unit = {},
    onDismissConfigPanel: () -> Unit = {}
) {
    var commandInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Natural Language Command Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "Instruct OMEGAPLUS in ordinary language to analyse fixtures and markets, or say \"Configure API-Football\" to inspect provider connectivity.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        item {
            if (state.showCommandCentreConfigPanel) {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("cc_api_football_config_panel"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("SERVER-SIDE PROVIDER CONFIGURATION", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = onDismissConfigPanel, modifier = Modifier.testTag("cc_config_cancel_icon")) {
                                Icon(Icons.Default.Close, contentDescription = "Close configuration panel")
                            }
                        }
                        Text(API_FOOTBALL_BACKEND_DISCLOSURE, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Backend: ${state.backendStatus}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.backendReachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        Text(
                            "API-Football provider: ${state.apiFootballStatus}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Public fixture fallback sources can operate without an API-Football key. Provider-specific API-Football access requires the Render environment variable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.backendConfigPanelMessage.isNotBlank()) {
                            Text(state.backendConfigPanelMessage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cc_config_status_message"))
                        }
                        OutlinedButton(
                            onClick = onTestBackendApiKey,
                            enabled = !state.isTestingApiFootball,
                            modifier = Modifier.fillMaxWidth().testTag("cc_config_test_button")
                        ) {
                            Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isTestingApiFootball) "Testing..." else "Test Fixture Connection")
                        }
                        TextButton(onClick = onDismissConfigPanel, modifier = Modifier.align(Alignment.End).testTag("cc_config_cancel_button")) {
                            Text("Close")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = commandInput,
                        onValueChange = { commandInput = it },
                        modifier = Modifier.fillMaxWidth().testTag("cc_command_input"),
                        placeholder = { Text("e.g. Analyse today's Premier League fixtures") },
                        maxLines = 3,
                        shape = MaterialTheme.shapes.medium
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Local Secret-Safe Command Router Active", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Button(
                            onClick = {
                                val cmd = commandInput
                                commandInput = ""
                                onExecuteCommand(cmd)
                            },
                            enabled = !state.isCommandExecuting && commandInput.isNotBlank(),
                            modifier = Modifier.testTag("cc_execute_button")
                        ) {
                            if (state.isCommandExecuting) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("Execute Command")
                        }
                    }
                }
            }
        }

        item { Text("Command Execution History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(state.commandHistory) { cmd ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                onClick = { commandInput = cmd.commandText }
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(cmd.timestamp, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) { Text(cmd.status, fontSize = 10.sp) }
                    }
                    Text(cmd.commandText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(cmd.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}
