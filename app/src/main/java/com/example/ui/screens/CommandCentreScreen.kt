package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.viewmodel.OmegaUiState

const val API_FOOTBALL_BACKEND_DISCLOSURE =
    "Your API key will be sent directly to your authenticated OMEGAPLUS backend over HTTPS. It will not be submitted to the AI conversation or stored in chat history."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandCenterScreen(
    state: OmegaUiState,
    onExecuteCommand: (String) -> Unit,
    onSaveBackendApiKey: (String) -> Unit = {},
    onTestBackendApiKey: () -> Unit = {},
    onDismissConfigPanel: () -> Unit = {}
) {
    var commandInput by remember { mutableStateOf("") }
    var secretKeyInput by remember { mutableStateOf("") }
    var showSecretKey by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Natural Language Command Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "Instruct OMEGAPLUS in ordinary language to analyse fixtures, markets, or say \"Configure API-Football\".",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        // Dedicated Backend-First Configuration Panel (Never sends key to AI or chat history)
        item {
            AnimatedVisibility(visible = state.showCommandCentreConfigPanel) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cc_api_football_config_panel"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = "Secure configuration", tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    "API-FOOTBALL BACKEND CONFIGURATION",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(
                                onClick = {
                                    secretKeyInput = ""
                                    showSecretKey = false
                                    onDismissConfigPanel()
                                },
                                modifier = Modifier.testTag("cc_config_cancel_icon")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close configuration panel")
                            }
                        }

                        // Exact required security disclosure
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = API_FOOTBALL_BACKEND_DISCLOSURE,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }

                        // Live Status Rows
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Backend Status", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                Text(
                                    state.backendStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (state.backendReachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Provider Status", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                Text(
                                    state.apiFootballStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        OutlinedTextField(
                            value = secretKeyInput,
                            onValueChange = { secretKeyInput = it },
                            label = { Text("API-Football v3 Key (Backend Vault)") },
                            placeholder = { Text("Enter key — never saved in chat history") },
                            singleLine = true,
                            visualTransformation = if (showSecretKey) VisualTransformation.None else PasswordVisualTransformation(),
                            leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showSecretKey = !showSecretKey },
                                    modifier = Modifier.testTag("cc_config_toggle_visibility")
                                ) {
                                    Icon(
                                        imageVector = if (showSecretKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showSecretKey) "Hide API key" else "Show API key"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cc_api_football_key_input")
                        )

                        if (state.backendConfigPanelMessage.isNotBlank()) {
                            Text(
                                text = state.backendConfigPanelMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.backendConfigPanelMessage.contains("unavailable", ignoreCase = true) ||
                                    state.backendConfigPanelMessage.contains("Rejected", ignoreCase = true) ||
                                    state.backendConfigPanelMessage.contains("Failed", ignoreCase = true)
                                ) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("cc_config_status_message")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val keyToSubmit = secretKeyInput.trim()
                                    secretKeyInput = ""
                                    showSecretKey = false
                                    onSaveBackendApiKey(keyToSubmit)
                                },
                                enabled = !state.isSubmittingBackendCredential && secretKeyInput.trim().length >= 8,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cc_config_save_button")
                            ) {
                                if (state.isSubmittingBackendCredential) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text("Save and Apply")
                            }
                            OutlinedButton(
                                onClick = onTestBackendApiKey,
                                enabled = !state.isSubmittingBackendCredential && !state.isTestingApiFootball,
                                modifier = Modifier.testTag("cc_config_test_button")
                            ) {
                                Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Test Connection")
                            }
                        }

                        TextButton(
                            onClick = {
                                secretKeyInput = ""
                                showSecretKey = false
                                onDismissConfigPanel()
                            },
                            modifier = Modifier
                                .align(Alignment.End)
                                .testTag("cc_config_cancel_button")
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        // Command Input Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = commandInput,
                        onValueChange = { commandInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cc_command_input"),
                        placeholder = { Text("e.g. Analyse Over 2.5 games from Premier League, or Configure API-Football") },
                        maxLines = 3,
                        shape = MaterialTheme.shapes.medium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("Execute Command")
                        }
                    }
                }
            }
        }

        item {
            Text("Command Execution History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        items(state.commandHistory) { cmd ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                onClick = { commandInput = cmd.commandText }
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(cmd.timestamp, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                            Text(cmd.status, fontSize = 10.sp)
                        }
                    }
                    Text(cmd.commandText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(cmd.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }
    }
}
