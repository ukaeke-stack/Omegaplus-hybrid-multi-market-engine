package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.viewmodel.OmegaUiState

@Composable
fun ApiFootballConfigScreen(
    state: OmegaUiState,
    onSaveApiKeyToBackend: (String) -> Unit,
    onRemoveBackendApiKey: () -> Unit,
    onTestConnection: () -> Unit,
    onSaveBackendProxy: (String, String) -> Unit,
    onTestBackendHealth: () -> Unit,
    onMigrateLegacyLocalKey: () -> Unit = {},
    onRemoveLegacyLocalKey: () -> Unit = {}
) {
    var proxyUrlInput by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl) }
    var proxyTokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Backend & Data Provider", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "The Android app stores only the backend HTTPS URL and its bearer token. The API-Football provider key belongs in Render environment variables and is never entered or stored on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Connection Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Backend: ${state.backendStatus}", color = if (state.backendReachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text("API-Football: ${state.apiFootballStatus}")
                    Text("Provider key on server: ${if (state.backendProviderConfigured) "Configured" else "Not detected"}")
                    if (state.apiFootballLastMessage.isNotBlank()) Text(state.apiFootballLastMessage, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Authenticated HTTPS Backend", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = proxyUrlInput,
                        onValueChange = { proxyUrlInput = it },
                        label = { Text("Backend HTTPS Base URL") },
                        placeholder = { Text("https://your-service.onrender.com") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("backend_url_input")
                    )
                    OutlinedTextField(
                        value = proxyTokenInput,
                        onValueChange = { proxyTokenInput = it },
                        label = { Text("Backend Bearer Token") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = if (showToken) "Hide token" else "Show token")
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("backend_token_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onSaveBackendProxy(proxyUrlInput.trim(), proxyTokenInput.trim())
                                proxyTokenInput = ""
                                showToken = false
                            },
                            modifier = Modifier.weight(1f).testTag("save_backend_proxy_button")
                        ) { Text("Save Backend") }
                        OutlinedButton(
                            onClick = onTestBackendHealth,
                            modifier = Modifier.weight(1f).testTag("test_backend_health_button")
                        ) { Text("Check Health") }
                    }
                    OutlinedButton(
                        onClick = onTestConnection,
                        enabled = !state.isTestingApiFootball,
                        modifier = Modifier.fillMaxWidth().testTag("test_api_key_button")
                    ) {
                        Icon(Icons.Default.NetworkCheck, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isTestingApiFootball) "Testing..." else "Test Fixture Retrieval")
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("API-Football Provider Key", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "If API-Football access is required, add API_FOOTBALL_KEY to the Render service's Environment settings, then redeploy. Do not paste the key into this app, GitHub, or chat. The public OpenLigaDB/OpenFootball fallback can still supply fixtures without this key.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "A missing provider key does not mean the backend is offline. Use Test Fixture Retrieval to verify the authenticated fixture endpoint and its active source.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
