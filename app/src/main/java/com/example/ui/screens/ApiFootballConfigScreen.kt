package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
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
    var apiKeyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var showRemoveBackendDialog by remember { mutableStateOf(false) }
    var showRemoveLegacyDialog by remember { mutableStateOf(false) }

    var proxyUrlInput by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl) }
    var proxyTokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    if (showRemoveBackendDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveBackendDialog = false },
            title = { Text("Remove Backend API-Football Key?") },
            text = { Text("This deletes the encrypted API-Football credential from your HTTPS backend vault. Live syncing will pause until a new key is submitted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveBackendApiKey()
                        showRemoveBackendDialog = false
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveBackendDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showRemoveLegacyDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveLegacyDialog = false },
            title = { Text("Delete Legacy Local Key?") },
            text = { Text("Removes the older local Keystore API-Football key from this device. Backend vault credentials are unaffected.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveLegacyLocalKey()
                        showRemoveLegacyDialog = false
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveLegacyDialog = false }) { Text("Cancel") }
            }
        )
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
                Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("API-Football Configuration", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Backend-first architecture: Android connects to your authenticated HTTPS backend, which owns and encrypts the API-Football v3 credential. Keys are never permanently stored on device or included in APK/AAB.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        // Current Status Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Provider Status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val badgeColor = when {
                            state.apiFootballStatus.startsWith("Connected") -> MaterialTheme.colorScheme.primaryContainer
                            state.apiFootballStatus.contains("Not Configured") -> MaterialTheme.colorScheme.secondaryContainer
                            else -> MaterialTheme.colorScheme.errorContainer
                        }
                        Badge(containerColor = badgeColor) {
                            Text(state.apiFootballStatus, fontSize = 10.sp)
                        }
                    }

                    Text(
                        "Backend Vault Key: ${if (state.backendProviderConfigured) state.maskedApiFootballKey.ifBlank { "Configured (Encrypted)" } else "Not configured"}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Last Success: ${state.apiFootballLastSuccess.ifBlank { "Never" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    if (state.apiFootballPlan.isNotBlank()) {
                        Text(
                            "Subscription Plan: ${state.apiFootballPlan}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (state.apiFootballRateLimitRemaining != null && state.apiFootballRateLimitLimit != null) {
                        Text(
                            "Daily Quota Remaining: ${state.apiFootballRateLimitRemaining} / ${state.apiFootballRateLimitLimit}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    if (state.apiFootballLastMessage.isNotBlank()) {
                        Text(
                            state.apiFootballLastMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Primary Step 1: HTTPS Backend Connection & Admin Bearer Token
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("1. Authenticated HTTPS Backend", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Backend Status: ${state.backendStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.backendReachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )

                    OutlinedTextField(
                        value = proxyUrlInput,
                        onValueChange = { proxyUrlInput = it },
                        label = { Text("Backend HTTPS Base URL") },
                        placeholder = { Text("https://omega-backend.example.com") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_url_input")
                    )

                    OutlinedTextField(
                        value = proxyTokenInput,
                        onValueChange = { proxyTokenInput = it },
                        label = { Text("Admin Bearer Token (Keystore Encrypted)") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showToken) "Hide token" else "Show token"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backend_token_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSaveBackendProxy(proxyUrlInput.trim(), proxyTokenInput.trim())
                                proxyTokenInput = ""
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_backend_proxy_button")
                        ) {
                            Text("Save Backend")
                        }
                        OutlinedButton(
                            onClick = onTestBackendHealth,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("test_backend_health_button")
                        ) {
                            Text("Check Health")
                        }
                    }
                }
            }
        }

        // Primary Step 2: Backend API-Football Credential Vault
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("2. Submit API-Football Key to Backend Vault", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        API_FOOTBALL_BACKEND_DISCLOSURE,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text(if (state.backendProviderConfigured) "Replace Backend API-Football Key" else "Enter API-Football Key") },
                        placeholder = { Text("x-apisports-key value") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showKey) "Hide API key" else "Show API key"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("api_football_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val key = apiKeyInput.trim()
                                apiKeyInput = ""
                                showKey = false
                                if (key.isNotEmpty()) {
                                    onSaveApiKeyToBackend(key)
                                }
                            },
                            enabled = !state.isSubmittingBackendCredential && apiKeyInput.trim().length >= 8,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_api_key_button")
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save to Backend")
                        }
                        OutlinedButton(
                            onClick = onTestConnection,
                            enabled = !state.isTestingApiFootball && state.backendBaseUrl.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("test_api_key_button")
                        ) {
                            if (state.isTestingApiFootball) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Test")
                            }
                        }
                    }

                    if (state.backendProviderConfigured) {
                        TextButton(
                            onClick = { showRemoveBackendDialog = true },
                            modifier = Modifier.testTag("remove_api_key_button")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Remove from Backend", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        // Legacy Local Key Migration Card (shown ONLY if a legacy key exists locally)
        if (state.hasLegacyLocalApiKey) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("legacy_local_key_card"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Legacy Local Key Detected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "An older local Keystore API-Football key (${state.maskedApiFootballKey}) exists on this device. Migrate it securely to your authenticated HTTPS backend vault; the local copy will be removed only after backend storage succeeds.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onMigrateLegacyLocalKey,
                                enabled = !state.isSubmittingBackendCredential,
                                modifier = Modifier.testTag("migrate_legacy_key_button")
                            ) {
                                Text("Migrate to Backend")
                            }
                            TextButton(
                                onClick = { showRemoveLegacyDialog = true },
                                modifier = Modifier.testTag("delete_legacy_key_button")
                            ) {
                                Text("Delete Local Copy", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}
