package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Fixture
import com.example.data.MarketPrediction
import com.example.viewmodel.OmegaUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BookingCentreScreen(
    state: OmegaUiState,
    onGenerateBookingCode: () -> Unit,
    onRefreshSportyBetStatus: () -> Unit = {},
    onValidateSelections: () -> Unit = {},
    onVerifyBookingCode: (String) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onClearBasket: () -> Unit = {},
    onRemoveSelection: (Fixture, MarketPrediction) -> Unit = { _, _ -> }
) {
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var copiedNotice by remember { mutableStateOf("") }

    val validationFailed = state.sportybetValidatedItems.isNotEmpty() && !state.sportybetValidationPassed
    val canCreateCode = state.selectedPredictionsBasket.isNotEmpty() &&
        state.backendBaseUrl.isNotBlank() &&
        state.sportybetAvailable &&
        state.sportybetAuthorized &&
        !state.sportybetWafBlocked &&
        !state.isGeneratingSportybetCode &&
        !state.isValidatingSportybet &&
        !validationFailed

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Bookmark, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("SportyBet Nigeria Booking Centre", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Text(
                "Generate genuine non-staking SportyBet Nigeria share booking codes via your authenticated HTTPS backend (no login, passwords, or wager placement).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }

        // SportyBet Availability Status Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sportybet_status_card"),
                colors = CardDefaults.cardColors(
                    containerColor = if (state.sportybetAvailable) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                )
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (state.sportybetAvailable) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null
                            )
                            Text(
                                text = if (state.sportybetAvailable) "SportyBet Nigeria: Online" else "SportyBet Nigeria: Unavailable",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Badge {
                            Text(state.sportybetAdminStatus, fontSize = 10.sp)
                        }
                    }

                    Text(
                        text = state.sportybetStatusMessage,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!state.sportybetAvailable && state.sportybetAuthorizationRequirements.isNotBlank()) {
                        Text(
                            text = state.sportybetAuthorizationRequirements,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }

                    OutlinedButton(
                        onClick = onRefreshSportyBetStatus,
                        enabled = !state.isCheckingSportybet,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sportybet_refresh_status_button")
                    ) {
                        if (state.isCheckingSportybet) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (state.isCheckingSportybet) "Checking SportyBet..." else "Refresh SportyBet Status")
                    }
                }
            }
        }

        // Selection Basket Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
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
                        Text("Selected Basket (${state.selectedPredictionsBasket.size} items)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = onSelectAll,
                                modifier = Modifier.testTag("basket_select_all_button")
                            ) {
                                Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Select All")
                            }
                            TextButton(
                                onClick = onClearBasket,
                                modifier = Modifier.testTag("basket_clear_button")
                            ) {
                                Icon(Icons.Default.ClearAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Clear")
                            }
                        }
                    }

                    if (state.selectedPredictionsBasket.isEmpty()) {
                        Text(
                            "No predictions selected yet. Browse Fixtures or the Prediction Centre and toggle selections into your basket.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    } else {
                        val localFairCombined = state.selectedPredictionsBasket.fold(1.0) { acc, pair -> acc * pair.second.oddsDecimal }
                        val liveVerifiedCombined = state.sportybetValidatedCombinedOdds
                        if (liveVerifiedCombined != null && state.sportybetValidationPassed) {
                            Text(
                                "Verified SportyBet Combined Odds: ${String.format(Locale.US, "%.2f", liveVerifiedCombined)}",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Text(
                                "Live SportyBet Combined Odds: Pending validation (Local fair model odds: ${String.format(Locale.US, "%.2f", localFairCombined)})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (state.sportybetLastError.isNotBlank()) {
                            Text(
                                text = state.sportybetLastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("sportybet_error_text")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onValidateSelections,
                                enabled = state.backendBaseUrl.isNotBlank() && state.sportybetAvailable && state.sportybetAuthorized && !state.sportybetWafBlocked && !state.isValidatingSportybet && !state.isGeneratingSportybetCode,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sportybet_validate_button")
                            ) {
                                if (state.isValidatingSportybet) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (state.isValidatingSportybet) "Validating..." else "Validate Live")
                            }
                            Button(
                                onClick = onGenerateBookingCode,
                                enabled = canCreateCode,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("basket_generate_code_button")
                            ) {
                                if (state.isGeneratingSportybetCode) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (state.isGeneratingSportybetCode) "Booking..." else "Generate SportyBet Code")
                            }
                        }

                        if (!state.sportybetAvailable) {
                            Text(
                                "Booking code creation is disabled until the HTTPS backend reaches SportyBet Nigeria live without a WAF block.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        if (state.selectedPredictionsBasket.isNotEmpty()) {
            item {
                Text("Basket Selections", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(state.selectedPredictionsBasket) { (fixture, prediction) ->
                val validated = state.sportybetValidatedItems.find {
                    it.fixtureId == fixture.id &&
                        it.marketName == prediction.marketName &&
                        it.selection == prediction.selection
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${fixture.homeTeam.name} vs ${fixture.awayTeam.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("${prediction.marketName}: ${prediction.selection} • Fair Odds ${prediction.oddsDecimal}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            if (validated != null) {
                                Text(
                                    text = if (validated.valid) {
                                        "SportyBet Verified (${validated.eventId} m${validated.marketId}/o${validated.outcomeId}) @ ${validated.liveOdds}"
                                    } else {
                                        "${validated.errorCode ?: "REJECTED"}: ${validated.errorMessage ?: "Unavailable on SportyBet"}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (validated.valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        IconButton(
                            onClick = { onRemoveSelection(fixture, prediction) },
                            modifier = Modifier.testTag("basket_remove_${fixture.id}_${prediction.marketName}_${prediction.selection}")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Remove ${prediction.selection} from basket", tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }

        if (copiedNotice.isNotBlank() || state.sportybetReadbackMessage.isNotBlank()) {
            item {
                Text(
                    text = state.sportybetReadbackMessage.ifBlank { copiedNotice },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("sportybet_feedback_banner")
                )
            }
        }

        item {
            Text("SportyBet Nigeria Booking Codes History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        if (state.bookingCodes.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Text(
                        "No SportyBet Nigeria booking codes created yet. Validated selections create genuine share codes stored here.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
        } else {
            items(state.bookingCodes, key = { it.id }) { booking ->
                val shareUrl = state.sportybetShareUrlByCode[booking.code]
                    ?: "https://www.sportybet.com/ng/sport/football/?shareCode=${booking.code}"
                val deadlineSec = state.sportybetDeadlineByCode[booking.code]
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
                            Text(booking.code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                                Text(booking.status, fontSize = 10.sp)
                            }
                        }
                        Text("${booking.bookmaker} | Selections: ${booking.selectionsCount} | Verified Odds: ${booking.combinedOdds}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        Text("Share Link: $shareUrl", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        if (deadlineSec != null) {
                            val dlFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(deadlineSec * 1000L))
                            Text("Expires: $dlFmt • Created: ${booking.timestamp}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        } else {
                            Text("Created: ${booking.timestamp}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(booking.code))
                                    copiedNotice = "Copied SportyBet code ${booking.code}."
                                },
                                modifier = Modifier.weight(1f).testTag("sportybet_copy_${booking.code}")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy")
                            }
                            OutlinedButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, "SportyBet Nigeria Code: ${booking.code}\n$shareUrl")
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share SportyBet Booking Code"))
                                },
                                modifier = Modifier.weight(1f).testTag("sportybet_share_${booking.code}")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share")
                            }
                            OutlinedButton(
                                onClick = { onVerifyBookingCode(booking.code) },
                                enabled = state.backendBaseUrl.isNotBlank(),
                                modifier = Modifier.weight(1f).testTag("sportybet_verify_${booking.code}")
                            ) {
                                Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Verify")
                            }
                        }
                    }
                }
            }
        }
    }
}
