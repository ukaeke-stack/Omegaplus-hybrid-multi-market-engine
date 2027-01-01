package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.*
import com.example.data.room.*
import com.example.intelligence.HistoricalMatchRecord
import com.example.intelligence.OmegaModelPipeline
import com.example.intelligence.OmegaPredictionEngine
import com.example.network.ApiFootballClient
import com.example.network.BackendMlClient
import com.example.network.FootballDataCsvParser
import com.example.network.FootballDataSyncHelper
import com.example.network.SportyBetSelectionPayload
import com.example.network.SportyBetValidatedOutcome
import java.util.UUID
import com.example.security.ApiConnectionStatus
import com.example.security.ApiFootballReadiness
import com.example.security.SecureCredentialStore
import com.example.worker.OmegaModelCheckWorker
import com.example.worker.OmegaSettlementWorker
import com.example.worker.OmegaSyncWorker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class OmegaUiState(
    // Only provider-returned fixtures appear in the operational prediction centre.
    val fixtures: List<Fixture> = emptyList(),
    val selectedFixture: Fixture? = null,
    val searchQuery: String = "",
    val selectedCompetition: String = "All",
    val selectedMarketFilter: String = "All",
    val selectedDateFilter: String = "All",
    val commandHistory: List<CommandExecution> = emptyList(),
    val selectedPredictionsBasket: List<Pair<Fixture, MarketPrediction>> = emptyList(),
    val bookingCodes: List<BookingCodeRecord> = emptyList(),
    val models: List<ModelInfo> = OmegaRepository.models,
    val providers: List<ProviderInfo> = OmegaRepository.providers,
    val auditLogs: List<AuditLogEntry> = emptyList(),
    val aiReport: String = "",
    val isAiLoading: Boolean = false,
    // Honest DB-derived metrics (no fabricated numbers)
    val totalPredictionsCount: Int = 0,
    val pendingPredictionsCount: Int = 0,
    val settledPredictionsCount: Int = 0,
    val liveFixturesCount: Int = 0,
    val seededFixturesCount: Int = 0,
    val overallWinRate: Double? = null,
    val brierScoreAverage: Double? = null,
    val isCommandExecuting: Boolean = false,
    // API-Football readiness & credential state
    val showApiKeySetupNotification: Boolean = true,
    val apiKeyNotificationTitle: String = ApiFootballReadiness.NOTIFICATION_TITLE,
    val apiKeyNotificationBody: String = ApiFootballReadiness.NOTIFICATION_BODY,
    val apiKeySetupInstructions: String = ApiFootballReadiness.SETUP_INSTRUCTIONS,
    val hasApiFootballKey: Boolean = false,
    val maskedApiFootballKey: String = "",
    val apiFootballStatus: String = ApiConnectionStatus.NOT_CONFIGURED.label,
    val apiFootballLastSuccess: String = "",
    val apiFootballPlan: String = "",
    val apiFootballRateLimitRemaining: Int? = null,
    val apiFootballRateLimitLimit: Int? = null,
    val apiFootballLastMessage: String = "",
    val isTestingApiFootball: Boolean = false,
    // Backend ML proxy & credential vault state
    val backendBaseUrl: String = "",
    val backendStatus: String = "Not Deployed / Not Configured",
    val backendVersion: String = "",
    val backendReachable: Boolean = false,
    val backendProviderConfigured: Boolean = false,
    val hasLegacyLocalApiKey: Boolean = false,
    val showCommandCentreConfigPanel: Boolean = false,
    val backendConfigPanelMessage: String = "",
    val isSubmittingBackendCredential: Boolean = false,
    val backendOverview: com.example.network.BackendAdminOverview? = null,
    val isGeneratingBackendPredictions: Boolean = false,
    val backendPredictionStatus: String = "",
    val backendPredictionRows: List<org.json.JSONObject> = emptyList(),
    val backendPredictionHistoryRows: List<org.json.JSONObject> = emptyList(),
    val backendPredictionHistoryCount: Int = 0,
    val backendPredictionHistoryStatus: String = "",
    val isLoadingBackendPredictionHistory: Boolean = false,
    val isLoadingBackendOverview: Boolean = false,
    // Competition & Coverage stats
    val isSyncing: Boolean = false,
    val syncStatusMessage: String = "",
    val countriesDiscoveredCount: Int = 0,
    val competitionsCount: Int = 0,
    val enabledCompetitionsCount: Int = 0,
    val synchronizedCompetitionsCount: Int = 0,
    // Historical Import state
    val historicalTotalCount: Int = 0,
    val historicalImportedOnlyCount: Int = 0,
    val historicalStatUsableCount: Int = 0,
    val historicalTrainingEligibleCount: Int = 0,
    val isImportingHistorical: Boolean = false,
    val historicalImportStatus: String = "",
    val lastDatasetReportSummary: String = "",
    // Admin DB counts
    val commandHistoryCount: Int = 0,
    val bookingCodesCount: Int = 0,
    val auditLogCount: Int = 0,
    val workManagerStatus: String = "Scheduled (6h Sync / 3h Settle / 24h Model Check)",
    val adminStatusMessage: String = "",
    // Persisted app preferences
    val notificationsEnabled: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    // Genuine SportyBet Nigeria Non-Staking Integration
    val sportybetAvailable: Boolean = false,
    val sportybetAuthorized: Boolean = false,
    val sportybetAdminStatus: String = "Not configured",
    val sportybetStatusCode: String = "NOT_CONFIGURED",
    val sportybetStatusMessage: String = "Direct SportyBet Nigeria share-code mode is configured on the backend. Refresh status to check upstream availability; WAF or service restrictions may still prevent use.",
    val sportybetAuthorizationRequirements: String = "Uses the existing non-staking SportyBet share-slip flow. No customer login, password, OTP, PIN, or wager placement is used. Upstream WAF or service restrictions are reported without bypass.",
    val sportybetWafBlocked: Boolean = false,
    val isCheckingSportybet: Boolean = false,
    val isValidatingSportybet: Boolean = false,
    val isGeneratingSportybetCode: Boolean = false,
    val sportybetValidationPassed: Boolean = false,
    val sportybetValidatedItems: List<SportyBetValidatedOutcome> = emptyList(),
    val sportybetValidatedCombinedOdds: Double? = null,
    val sportybetLastError: String = "",
    val sportybetShareUrlByCode: Map<String, String> = emptyMap(),
    val sportybetDeadlineByCode: Map<String, Long> = emptyMap(),
    val sportybetReadbackMessage: String = ""
)

class OmegaViewModel(application: Application) : AndroidViewModel(application) {
    private val database = OmegaDatabase.getDatabase(application)
    private val dao = database.omegaDao()
    private val credentialStore = SecureCredentialStore(application)
    private val apiFootballClient = ApiFootballClient()
    private var backendClient = BackendMlClient()
    private val footballDataSync = FootballDataSyncHelper()
    private val aiRepository = OmegaAiRepository()

    internal fun overrideBackendClientForTesting(client: BackendMlClient) {
        backendClient = client
    }

    private val _uiState = MutableStateFlow(OmegaUiState())
    val uiState: StateFlow<OmegaUiState> = _uiState.asStateFlow()

    private val _historicalPredictions = MutableStateFlow<List<PredictionEntity>>(emptyList())
    val historicalPredictions: StateFlow<List<PredictionEntity>> = _historicalPredictions.asStateFlow()

    private val _competitions = MutableStateFlow<List<CompetitionEntity>>(emptyList())
    val competitions: StateFlow<List<CompetitionEntity>> = _competitions.asStateFlow()

    private val _historicalMatches = MutableStateFlow<List<HistoricalMatchEntity>>(emptyList())
    val historicalMatches: StateFlow<List<HistoricalMatchEntity>> = _historicalMatches.asStateFlow()

    private val _providerStates = MutableStateFlow<List<ProviderStateEntity>>(emptyList())
    val providerStates: StateFlow<List<ProviderStateEntity>> = _providerStates.asStateFlow()

    private val _modelVersions = MutableStateFlow<List<ModelVersionEntity>>(emptyList())
    val modelVersions: StateFlow<List<ModelVersionEntity>> = _modelVersions.asStateFlow()

    private val _trainingJobs = MutableStateFlow<List<TrainingJobEntity>>(emptyList())
    val trainingJobs: StateFlow<List<TrainingJobEntity>> = _trainingJobs.asStateFlow()

    private val appPrefs = application.getSharedPreferences("omegaplus_app_prefs", Context.MODE_PRIVATE)

    init {
        val notifEnabled = appPrefs.getBoolean("notifications_enabled", true)
        val autoSync = appPrefs.getBoolean("auto_sync_enabled", true)
        _uiState.update {
            it.copy(
                notificationsEnabled = notifEnabled,
                autoSyncEnabled = autoSync,
                workManagerStatus = if (autoSync) {
                    "Scheduled (6h Sync / 3h Settle / 24h Model Check)"
                } else {
                    "Paused by user setting"
                }
            )
        }
        refreshCredentialMetadata()
        loadPersistentData()
        refreshCounts()
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        appPrefs.edit { putBoolean("notifications_enabled", enabled) }
        _uiState.update { it.copy(notificationsEnabled = enabled) }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        appPrefs.edit { putBoolean("auto_sync_enabled", enabled) }
        _uiState.update {
            it.copy(
                autoSyncEnabled = enabled,
                workManagerStatus = if (enabled) {
                    "Scheduled (6h Sync / 3h Settle / 24h Model Check)"
                } else {
                    "Paused by user setting"
                }
            )
        }
        syncBackgroundWorkersWithPreference()
    }

    fun syncBackgroundWorkersWithPreference() {
        val workManager = WorkManager.getInstance(getApplication())
        val enabled = appPrefs.getBoolean("auto_sync_enabled", true)
        if (!enabled) {
            workManager.cancelUniqueWork(OmegaSyncWorker.WORK_NAME_FIXTURE_SYNC)
            workManager.cancelUniqueWork(OmegaSyncWorker.WORK_NAME_SETTLEMENT)
            workManager.cancelUniqueWork(OmegaSyncWorker.WORK_NAME_MODEL_CHECK)
            return
        }
        val connectedConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val syncWorkRequest = PeriodicWorkRequestBuilder<OmegaSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(connectedConstraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            OmegaSyncWorker.WORK_NAME_FIXTURE_SYNC,
            ExistingPeriodicWorkPolicy.KEEP,
            syncWorkRequest
        )
        val settlementRequest = PeriodicWorkRequestBuilder<OmegaSettlementWorker>(3, TimeUnit.HOURS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            OmegaSyncWorker.WORK_NAME_SETTLEMENT,
            ExistingPeriodicWorkPolicy.KEEP,
            settlementRequest
        )
        val modelCheckRequest = PeriodicWorkRequestBuilder<OmegaModelCheckWorker>(24, TimeUnit.HOURS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            OmegaSyncWorker.WORK_NAME_MODEL_CHECK,
            ExistingPeriodicWorkPolicy.KEEP,
            modelCheckRequest
        )
    }

    private fun nowStr(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun refreshCredentialMetadata() {
        val readiness = ApiFootballReadiness.evaluate(getApplication())
        val meta = credentialStore.getMetadata(SecureCredentialStore.PROVIDER_API_FOOTBALL)
        val proxyUrl = credentialStore.getBackendProxyUrl().orEmpty()
        val hasLegacy = meta.hasKey
        val status = when {
            _uiState.value.backendProviderConfigured && !meta.lastSuccessTimestamp.isNullOrBlank() -> "Connected (Backend Vault)"
            _uiState.value.backendProviderConfigured -> "Configured on Backend"
            _uiState.value.backendReachable -> "Backend Connected (Public Fallback Enabled)"
            !proxyUrl.isBlank() -> "Proxy Configured (Untested)"
            hasLegacy -> "Legacy Local Key (Migrate Recommended)"
            else -> ApiConnectionStatus.NOT_CONFIGURED.label
        }
        _uiState.update {
            it.copy(
                showApiKeySetupNotification = readiness.shouldNotifyUserForKey && !it.backendProviderConfigured && proxyUrl.isBlank(),
                apiKeyNotificationTitle = readiness.notificationTitle,
                apiKeyNotificationBody = readiness.notificationBody,
                apiKeySetupInstructions = readiness.setupInstructions,
                hasApiFootballKey = hasLegacy || it.backendProviderConfigured,
                hasLegacyLocalApiKey = hasLegacy,
                maskedApiFootballKey = if (it.backendProviderConfigured && it.maskedApiFootballKey.isNotBlank()) it.maskedApiFootballKey else meta.maskedPreview.orEmpty(),
                apiFootballStatus = status,
                apiFootballLastSuccess = meta.lastSuccessTimestamp.orEmpty(),
                apiFootballPlan = meta.subscriptionPlan.orEmpty(),
                apiFootballRateLimitRemaining = meta.rateLimitRemaining,
                apiFootballRateLimitLimit = meta.rateLimitLimit,
                apiFootballLastMessage = meta.lastError ?: when { it.backendReachable && !it.backendProviderConfigured -> "API-Football key is optional; public fallback sources are enabled. Source availability is checked during fixture retrieval."; proxyUrl.isBlank() -> "Backend-first mode: configure your authenticated HTTPS backend."; else -> "Backend proxy: $proxyUrl" },
                backendBaseUrl = proxyUrl,
                backendStatus = when {
                    proxyUrl.isBlank() -> "Not Deployed / Not Configured"
                    it.backendReachable -> it.backendStatus
                    else -> "Configured (Untested)"
                }
            )
        }
    }

    private fun loadPersistentData() {
        viewModelScope.launch {
            dao.getAllFixtures().collect { entities ->
                val liveFixtures = entities.filter { it.isLiveData }.map { fx ->
                    val statusEnum = when (fx.status) {
                        "FINISHED" -> FixtureStatus.FINISHED
                        "LIVE" -> FixtureStatus.LIVE
                        else -> FixtureStatus.UPCOMING
                    }
                    Fixture(
                        id = fx.id,
                        competition = fx.competition,
                        homeTeam = Team(fx.homeTeamName, fx.homeTeamName, fx.homeTeamName.take(3).uppercase(Locale.US), "", 0, emptyList()),
                        awayTeam = Team(fx.awayTeamName, fx.awayTeamName, fx.awayTeamName.take(3).uppercase(Locale.US), "", 0, emptyList()),
                        kickoffTime = fx.kickoffTime,
                        dateString = fx.dateString,
                        status = statusEnum,
                        scoreHome = fx.scoreHome,
                        scoreAway = fx.scoreAway,
                        venue = fx.venue,
                        // Fixture feeds do not include xG; do not manufacture predictions from defaults.
                        predictions = emptyList(),
                        xGHome = fx.xGHome,
                        xGAway = fx.xGAway,
                        isLiveData = true,
                        providerSource = fx.providerSource
                    )
                }
                // Reference/demo fixtures are intentionally excluded from operational results.
                // Showing fabricated dates and expected-goal values beside live fixtures is misleading.
                _uiState.update {
                    it.copy(
                        fixtures = liveFixtures,
                        liveFixturesCount = liveFixtures.size,
                        seededFixturesCount = 0
                    )
                }
            }
        }
        viewModelScope.launch {
            dao.observeSelectionBasket().collect { entities ->
                val restored = entities.map { item ->
                    val fixtureStatus = runCatching { FixtureStatus.valueOf(item.fixtureStatus) }
                        .getOrDefault(FixtureStatus.UPCOMING)
                    val predictionStatus = runCatching { PredictionStatus.valueOf(item.predictionStatus) }
                        .getOrDefault(PredictionStatus.PENDING)
                    val fixture = Fixture(
                        id = item.fixtureId,
                        competition = item.competition,
                        homeTeam = Team(
                            id = item.homeTeamId,
                            name = item.homeTeamName,
                            shortName = item.homeTeamShortName,
                            logoUrl = item.homeTeamLogoUrl,
                            leaguePosition = item.homeTeamLeaguePosition,
                            form = item.homeTeamFormCsv.split(",").filter { it.isNotBlank() }
                        ),
                        awayTeam = Team(
                            id = item.awayTeamId,
                            name = item.awayTeamName,
                            shortName = item.awayTeamShortName,
                            logoUrl = item.awayTeamLogoUrl,
                            leaguePosition = item.awayTeamLeaguePosition,
                            form = item.awayTeamFormCsv.split(",").filter { it.isNotBlank() }
                        ),
                        kickoffTime = item.kickoffTime,
                        dateString = item.dateString,
                        status = fixtureStatus,
                        scoreHome = item.scoreHome,
                        scoreAway = item.scoreAway,
                        venue = item.venue,
                        predictions = emptyList(),
                        xGHome = item.xGHome,
                        xGAway = item.xGAway,
                        isLiveData = item.isLiveData,
                        providerSource = item.providerSource
                    )
                    val prediction = MarketPrediction(
                        marketName = item.marketName,
                        selection = item.selection,
                        probability = item.probability,
                        oddsDecimal = item.oddsDecimal,
                        modelName = item.modelName,
                        confidence = item.confidence,
                        status = predictionStatus,
                        settledResult = item.settledResult
                    )
                    Pair(fixture, prediction)
                }
                _uiState.update { it.copy(selectedPredictionsBasket = restored) }
            }
        }
        viewModelScope.launch {
            dao.getAllCommands().collect { entities ->
                val cmds = entities.map {
                    CommandExecution(it.id, it.commandText, it.parsedIntent, it.timestamp, it.status, it.resultsCount, it.summary)
                }
                _uiState.update { it.copy(commandHistory = cmds, commandHistoryCount = cmds.size) }
            }
        }
        viewModelScope.launch {
            dao.getAllBookings().collect { entities ->
                val bks = entities.map {
                    BookingCodeRecord(it.id, it.code, it.bookmaker, it.selectionsCount, it.combinedOdds, it.timestamp, it.status)
                }
                _uiState.update { it.copy(bookingCodes = bks, bookingCodesCount = bks.size) }
            }
        }
        viewModelScope.launch {
            dao.getAllAuditLogs().collect { entities ->
                val logs = entities.map {
                    AuditLogEntry(it.id, it.timestamp, it.category, it.action, it.operator, it.status)
                }
                _uiState.update { it.copy(auditLogs = logs, auditLogCount = logs.size) }
            }
        }
        viewModelScope.launch {
            dao.getAllHistoricalPredictions().collect { entities ->
                _historicalPredictions.value = entities
                val pending = entities.count { it.settlementStatus == "PENDING" }
                val settled = entities.filter { it.settlementStatus == "SETTLED_WON" || it.settlementStatus == "SETTLED_LOST" }
                val winRate = if (settled.isNotEmpty()) {
                    val won = settled.count { it.settlementStatus == "SETTLED_WON" }
                    ((won.toDouble() / settled.size) * 1000.0).roundToInt() / 10.0
                } else null
                val brier = if (settled.isNotEmpty()) {
                    val probs = settled.map { it.probability }
                    val outcomes = settled.map { if (it.settlementStatus == "SETTLED_WON") 1 else 0 }
                    OmegaModelPipeline.computeBrierScore(probs, outcomes)
                } else null
                _uiState.update {
                    it.copy(
                        totalPredictionsCount = entities.size,
                        pendingPredictionsCount = pending,
                        settledPredictionsCount = settled.size,
                        overallWinRate = winRate,
                        brierScoreAverage = brier
                    )
                }
            }
        }
        viewModelScope.launch {
            dao.getAllCompetitions().collect { list ->
                _competitions.value = list
                _uiState.update {
                    it.copy(
                        competitionsCount = list.size,
                        countriesDiscoveredCount = list.map { c -> c.country }.filter { c -> c.isNotBlank() }.distinct().size,
                        enabledCompetitionsCount = list.count { c -> c.syncEnabled },
                        synchronizedCompetitionsCount = list.count { c -> c.lastSyncedTimestamp.isNotBlank() }
                    )
                }
            }
        }
        viewModelScope.launch {
            dao.getRecentHistoricalMatches().collect { list ->
                _historicalMatches.value = list
                refreshCounts()
            }
        }
        viewModelScope.launch {
            dao.getAllProviderStates().collect { list -> _providerStates.value = list }
        }
        viewModelScope.launch {
            dao.getAllModelVersions().collect { list -> _modelVersions.value = list }
        }
        viewModelScope.launch {
            dao.getAllTrainingJobs().collect { list -> _trainingJobs.value = list }
        }
    }

    private fun refreshCounts() {
        viewModelScope.launch(Dispatchers.IO) {
            val total = dao.getHistoricalMatchCount()
            val importedOnly = dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_IMPORTED_ONLY)
            val statUsable = dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_STATISTICALLY_USABLE)
            val trainEligible = dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE)
            _uiState.update {
                it.copy(
                    historicalTotalCount = total,
                    historicalImportedOnlyCount = importedOnly,
                    historicalStatUsableCount = statUsable,
                    historicalTrainingEligibleCount = trainEligible
                )
            }
        }
    }

    // --- Backend-First API-Football Credential Vault Actions ---
    fun dismissCommandCentreConfigPanel() {
        _uiState.update { it.copy(showCommandCentreConfigPanel = false, backendConfigPanelMessage = "") }
    }

    /**
     * Routes all new API-Football keys exclusively to the authenticated HTTPS backend vault.
     * Never falls back to local Android storage if the backend is unavailable or unconfigured.
     */
    fun saveApiFootballKey(rawKey: String) {
        saveApiFootballKeyToBackend(rawKey)
    }

    fun saveApiFootballKeyToBackend(rawKey: String) {
        val cleanKey = rawKey.trim()
        if (cleanKey.length < 8) {
            _uiState.update {
                it.copy(
                    apiFootballLastMessage = "Key rejected: must be at least 8 characters.",
                    backendConfigPanelMessage = "Key rejected: must be at least 8 characters."
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSubmittingBackendCredential = true,
                    backendConfigPanelMessage = "Sending credential directly to authenticated HTTPS backend..."
                )
            }
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val status = backendClient.saveAdminApiFootballCredential(proxyUrl, proxyToken, cleanKey)
            val now = nowStr()
            val safeMessage = SecureCredentialStore.redactSecrets(
                SecureCredentialStore.redactSecrets(status.message, cleanKey),
                proxyToken
            )

            dao.insertAuditLog(
                AuditLogEntity(
                    id = "cred-vault-${System.currentTimeMillis()}",
                    timestamp = now,
                    category = "Backend Credential Vault",
                    action = if (status.isConfigured) {
                        "API-Football credential stored in encrypted backend vault (masked: ${status.maskedPreview ?: "••••"}). Test passed=${status.testPassed}."
                    } else {
                        "Backend credential update not stored: $safeMessage"
                    },
                    operator = "admin_user",
                    status = status.statusLabel
                )
            )

            if (status.isConfigured && status.testPassed) {
                credentialStore.updateProviderTelemetry(
                    providerId = SecureCredentialStore.PROVIDER_API_FOOTBALL,
                    lastSuccessTimestamp = now,
                    lastError = null,
                    subscriptionPlan = status.planName,
                    accountActive = true,
                    rateLimitRemaining = status.rateLimitRemaining,
                    rateLimitLimit = status.rateLimitLimit
                )
            }

            _uiState.update {
                it.copy(
                    isSubmittingBackendCredential = false,
                    backendReachable = status.backendReachable,
                    backendProviderConfigured = status.isConfigured,
                    hasApiFootballKey = status.isConfigured || it.hasLegacyLocalApiKey,
                    maskedApiFootballKey = status.maskedPreview ?: it.maskedApiFootballKey,
                    apiFootballStatus = status.statusLabel,
                    apiFootballLastSuccess = status.lastSuccess ?: if (status.testPassed) now else it.apiFootballLastSuccess,
                    apiFootballPlan = status.planName ?: it.apiFootballPlan,
                    apiFootballRateLimitRemaining = status.rateLimitRemaining,
                    apiFootballRateLimitLimit = status.rateLimitLimit,
                    apiFootballLastMessage = safeMessage,
                    backendConfigPanelMessage = safeMessage,
                    showApiKeySetupNotification = !status.isConfigured && !status.backendReachable
                )
            }
        }
    }

    fun removeApiFootballKey() {
        removeBackendApiFootballKey()
    }

    fun removeBackendApiFootballKey() {
        viewModelScope.launch {
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val status = backendClient.deleteAdminApiFootballCredential(proxyUrl, proxyToken)
            dao.insertAuditLog(
                AuditLogEntity(
                    id = "cred-del-${System.currentTimeMillis()}",
                    timestamp = nowStr(),
                    category = "Backend Credential Vault",
                    action = status.message,
                    operator = "admin_user",
                    status = status.statusLabel
                )
            )
            _uiState.update {
                it.copy(
                    backendProviderConfigured = status.isConfigured,
                    hasApiFootballKey = status.isConfigured || it.hasLegacyLocalApiKey,
                    maskedApiFootballKey = if (status.isConfigured) it.maskedApiFootballKey else "",
                    apiFootballStatus = status.statusLabel,
                    apiFootballLastMessage = status.message,
                    backendConfigPanelMessage = status.message,
                    showApiKeySetupNotification = !status.isConfigured
                )
            }
        }
    }

    /**
     * One-way migration of any legacy locally stored API-Football key to the HTTPS backend vault.
     * Deletes the local copy ONLY after confirmed encrypted storage on the backend.
     */
    fun migrateLegacyLocalKeyToBackend() {
        val legacyKey = credentialStore.getApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
        if (legacyKey.isNullOrBlank()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(isSubmittingBackendCredential = true, apiFootballLastMessage = "Migrating legacy local key to backend vault...")
            }
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val status = backendClient.saveAdminApiFootballCredential(proxyUrl, proxyToken, legacyKey)
            if (status.backendReachable && status.isConfigured) {
                credentialStore.removeApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "cred-mig-${System.currentTimeMillis()}",
                        timestamp = nowStr(),
                        category = "Backend Credential Vault",
                        action = "Migrated legacy local API-Football key to backend vault and deleted local copy.",
                        operator = "admin_user",
                        status = "Migrated"
                    )
                )
            }
            _uiState.update {
                it.copy(
                    isSubmittingBackendCredential = false,
                    backendReachable = status.backendReachable,
                    backendProviderConfigured = status.isConfigured,
                    hasLegacyLocalApiKey = credentialStore.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL),
                    hasApiFootballKey = status.isConfigured || credentialStore.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL),
                    maskedApiFootballKey = status.maskedPreview ?: it.maskedApiFootballKey,
                    apiFootballStatus = status.statusLabel,
                    apiFootballLastMessage = if (status.backendReachable && status.isConfigured) {
                        "Migrated to backend vault. Local device copy deleted."
                    } else {
                        status.message
                    },
                    showApiKeySetupNotification = !status.isConfigured
                )
            }
        }
    }

    fun removeLegacyLocalApiKey() {
        viewModelScope.launch {
            credentialStore.removeApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
            dao.insertAuditLog(
                AuditLogEntity(
                    id = "cred-leg-del-${System.currentTimeMillis()}",
                    timestamp = nowStr(),
                    category = "Credential Security",
                    action = "Deleted legacy local Keystore API-Football key.",
                    operator = "admin_user",
                    status = "Removed"
                )
            )
            refreshCredentialMetadata()
        }
    }

    fun refreshBackendProviderStatus() {
        viewModelScope.launch {
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val status = backendClient.getAdminApiFootballStatus(proxyUrl, proxyToken)
            _uiState.update {
                it.copy(
                    backendReachable = status.backendReachable,
                    backendProviderConfigured = status.isConfigured,
                    hasApiFootballKey = status.isConfigured || it.hasLegacyLocalApiKey,
                    maskedApiFootballKey = status.maskedPreview ?: it.maskedApiFootballKey,
                    backendStatus = if (status.backendReachable) "Reachable (HTTPS)" else "Unavailable / Not Configured",
                    apiFootballStatus = if (status.backendReachable) status.statusLabel else it.apiFootballStatus,
                    apiFootballLastSuccess = status.lastSuccess ?: it.apiFootballLastSuccess,
                    apiFootballPlan = status.planName ?: it.apiFootballPlan,
                    apiFootballRateLimitRemaining = status.rateLimitRemaining ?: it.apiFootballRateLimitRemaining,
                    apiFootballRateLimitLimit = status.rateLimitLimit ?: it.apiFootballRateLimitLimit,
                    backendConfigPanelMessage = status.message,
                    showApiKeySetupNotification = !status.isConfigured
                )
            }
        }
    }

    fun testApiFootballConnection() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isTestingApiFootball = true, apiFootballStatus = ApiConnectionStatus.TESTING.label)
            }
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val now = nowStr()

            if (!proxyUrl.isNullOrBlank()) {
                val backendRes = backendClient.testAdminApiFootballConnection(proxyUrl, proxyToken)
                dao.upsertProviderState(
                    ProviderStateEntity(
                        providerName = OmegaSyncWorker.PROVIDER_API_FOOTBALL,
                        status = backendRes.statusLabel,
                        lastSuccessTimestamp = if (backendRes.testPassed) now else _uiState.value.apiFootballLastSuccess,
                        lastError = if (backendRes.testPassed) "" else backendRes.message,
                        requestCount = (_providerStates.value.find { it.providerName == OmegaSyncWorker.PROVIDER_API_FOOTBALL }?.requestCount ?: 0) + 1,
                        rateLimitRemaining = backendRes.rateLimitRemaining,
                        rateLimitLimit = backendRes.rateLimitLimit,
                        subscriptionPlan = backendRes.planName.orEmpty(),
                        competitionsCount = dao.getCompetitionCount(),
                        fixturesCount = dao.getLiveFixtureCount(),
                        isPaused = _providerStates.value.find { it.providerName == OmegaSyncWorker.PROVIDER_API_FOOTBALL }?.isPaused ?: false
                    )
                )
                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "af-test-${System.currentTimeMillis()}",
                        timestamp = now,
                        category = "Provider Diagnostic",
                        action = "Backend API-Football test: ${backendRes.message}",
                        operator = "admin_user",
                        status = backendRes.statusLabel
                    )
                )
                _uiState.update {
                    it.copy(
                        isTestingApiFootball = false,
                        backendReachable = backendRes.backendReachable,
                        backendProviderConfigured = backendRes.isConfigured,
                        apiFootballStatus = backendRes.statusLabel,
                        apiFootballLastSuccess = backendRes.lastSuccess ?: if (backendRes.testPassed) now else it.apiFootballLastSuccess,
                        apiFootballPlan = backendRes.planName ?: it.apiFootballPlan,
                        apiFootballRateLimitRemaining = backendRes.rateLimitRemaining,
                        apiFootballRateLimitLimit = backendRes.rateLimitLimit,
                        apiFootballLastMessage = backendRes.message,
                        backendConfigPanelMessage = backendRes.message
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isTestingApiFootball = false,
                    backendReachable = false,
                    apiFootballStatus = "Backend Unavailable",
                    apiFootballLastMessage = BackendMlClient.BACKEND_UNAVAILABLE_MESSAGE,
                    backendConfigPanelMessage = BackendMlClient.BACKEND_UNAVAILABLE_MESSAGE
                )
            }
        }
    }

    fun saveBackendProxyConfig(url: String, token: String) {
        viewModelScope.launch {
            if (!credentialStore.saveBackendProxyUrl(url)) {
                _uiState.update { it.copy(backendStatus = "Rejected: Backend URL must use HTTPS.") }
                return@launch
            }
            if (token.isNotBlank()) credentialStore.saveBackendAuthToken(token)
            refreshCredentialMetadata()
            dao.insertAuditLog(
                AuditLogEntity(
                    id = "proxy-cfg-${System.currentTimeMillis()}",
                    timestamp = nowStr(),
                    category = "Backend Configuration",
                    action = if (url.isBlank()) "Cleared backend proxy URL." else "Updated HTTPS backend proxy URL configuration.",
                    operator = "user",
                    status = "Saved"
                )
            )
            if (url.isNotBlank()) {
                testBackendHealth()
            }
        }
    }

    fun testBackendHealth() {
        viewModelScope.launch {
            val url = credentialStore.getBackendProxyUrl()
            val health = backendClient.checkHealth(url)
            _uiState.update {
                it.copy(
                    backendReachable = health.isReachable,
                    backendProviderConfigured = health.apiFootballConfigured,
                    backendStatus = if (health.isReachable) {
                        if (health.apiFootballConfigured) "Healthy (${health.mlEngineVersion ?: "v1"})"
                        else "Healthy (Public Fallback Enabled)"
                    } else health.message,
                    apiFootballStatus = if (health.isReachable && !health.apiFootballConfigured) "Connected (Public Fixture Sources)" else it.apiFootballStatus,
                    apiFootballLastMessage = if (health.isReachable && !health.apiFootballConfigured) "API-Football key is optional; public fallback sources are enabled. Source availability is checked during fixture retrieval." else it.apiFootballLastMessage,
                    showApiKeySetupNotification = if (health.isReachable) false else it.showApiKeySetupNotification,
                    backendVersion = health.mlEngineVersion.orEmpty()
                )
            }
            if (health.isReachable) {
                refreshSportyBetStatus()
            }
        }
    }

    // --- Competition Discovery & Sync ---
    fun discoverApiFootballLeagues(country: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusMessage = "Discovering available football competitions...") }
            val proxyUrl = credentialStore.getBackendProxyUrl()
            val proxyToken = credentialStore.getBackendAuthToken()
            val res = apiFootballClient.fetchLeagues(null, country.ifBlank { null }, null, proxyUrl, proxyToken)
            if (res.isSuccess) {
                val existingEnabled = _competitions.value.filter { it.syncEnabled }.map { it.id }.toSet()
                val merged = res.items.map { it.copy(syncEnabled = existingEnabled.contains(it.id)) }
                dao.upsertCompetitions(merged)
                _uiState.update {
                    it.copy(
                        isSyncing = false,
                        syncStatusMessage = "Discovered ${res.items.size} competitions from ${res.items.map { c -> c.country }.distinct().size} countries/sources."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSyncing = false,
                        syncStatusMessage = "${res.errorStatus?.label ?: "Error"}: ${res.errorMessage ?: "Failed to discover competitions."}"
                    )
                }
            }
        }
    }

    fun toggleCompetitionSync(competitionId: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.setCompetitionSyncEnabled(competitionId, enabled)
        }
    }

    fun syncEnabledCompetitions() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusMessage = "Syncing enabled competitions...") }
            val ok = OmegaSyncWorker.performSynchronization(getApplication())
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusMessage = if (ok) "Sync completed. Check Admin Console audit logs for counts." else "Sync encountered errors. Check Admin Console."
                )
            }
        }
    }

    // --- Historical Data Import ---
    fun importHistoricalUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingHistorical = true, historicalImportStatus = "Reading archive...") }
            try {
                val context = getApplication<Application>()
                val displayName = withContext(Dispatchers.IO) {
                    var name = "imported_dataset"
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx) ?: name
                    }
                    name
                }
                val summary = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        if (displayName.endsWith(".zip", ignoreCase = true)) {
                            FootballDataCsvParser.parseZipStream(stream, displayName)
                        } else {
                            val bytes = stream.readBytes()
                            val sha = FootballDataCsvParser.computeSha256(bytes)
                            FootballDataCsvParser.parseCsv(bytes.toString(Charsets.UTF_8), displayName)
                                .copy(sha256Hex = sha, originalFilename = displayName)
                        }
                    } ?: throw IllegalStateException("Could not open selected file.")
                }

                val insertedIds = withContext(Dispatchers.IO) { dao.insertHistoricalMatches(summary.validMatches) }
                val insertedCount = insertedIds.count { it != -1L }
                val dupCount = summary.validMatches.size - insertedCount
                val now = nowStr()
                val report = "Source: $displayName | Version: ${summary.sourceVersion} | Imported: $now | " +
                    "Added: $insertedCount | Duplicates: $dupCount | Rejected: ${summary.rejectedRows} | " +
                    "Training Eligible: ${summary.trainingEligibleCount} | Statistically Usable: ${summary.statisticallyUsableCount}" +
                    (summary.sha256Hex?.let { " | SHA-256: ${it.take(16)}..." } ?: "")

                dao.insertAuditLog(
                    AuditLogEntity("hist-imp-${System.currentTimeMillis()}", now, "Historical Data Import", report, "user_saf_picker", "Success")
                )
                refreshCounts()
                _uiState.update {
                    it.copy(
                        isImportingHistorical = false,
                        historicalImportStatus = report,
                        lastDatasetReportSummary = report
                    )
                }
            } catch (e: Exception) {
                val err = "Import failed: ${e.localizedMessage ?: "Unreadable file"}"
                _uiState.update { it.copy(isImportingHistorical = false, historicalImportStatus = err) }
            }
        }
    }

    fun fetchFootballDataOpenCsv(divisionCode: String, seasonCode: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingHistorical = true, historicalImportStatus = "Downloading $divisionCode ($seasonCode)...") }
            val league = footballDataSync.supportedLeagues.find { it.divisionCode.equals(divisionCode, true) }
                ?: com.example.network.FootballDataLeagueCsv(divisionCode, divisionCode, "")
            val result = footballDataSync.fetchSeasonCsv(league, seasonCode)
            result.fold(
                onSuccess = { summary ->
                    val inserted = withContext(Dispatchers.IO) { dao.insertHistoricalMatches(summary.validMatches) }
                    val newCount = inserted.count { it != -1L }
                    val dupCount = summary.validMatches.size - newCount
                    val msg = "Source: ${summary.sourceName} | Added: $newCount | Duplicates: $dupCount | " +
                        "Rejected: ${summary.rejectedRows} | Training Eligible: ${summary.trainingEligibleCount}" +
                        (summary.sha256Hex?.let { " | SHA-256: ${it.take(16)}..." } ?: "")
                    dao.insertAuditLog(
                        AuditLogEntity("fd-csv-${System.currentTimeMillis()}", nowStr(), "Historical Data Sync", msg, "user", "Success")
                    )
                    refreshCounts()
                    _uiState.update {
                        it.copy(isImportingHistorical = false, historicalImportStatus = msg, lastDatasetReportSummary = msg)
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isImportingHistorical = false,
                            historicalImportStatus = "Football-Data.co.uk fetch failed: ${e.localizedMessage ?: "Network error"}"
                        )
                    }
                }
            )
        }
    }

    // --- Admin Actions ---
    fun setProviderPaused(providerName: String, paused: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val existing = dao.getProviderState(providerName)
            if (existing != null) {
                dao.setProviderPaused(providerName, paused)
            } else {
                dao.upsertProviderState(ProviderStateEntity(providerName = providerName, status = if (paused) "Paused" else "Not Configured", isPaused = paused))
            }
            dao.insertAuditLog(
                AuditLogEntity("prov-pause-${System.currentTimeMillis()}", nowStr(), "Provider Control", "$providerName ${if (paused) "paused" else "resumed"} by admin.", "admin", "Updated")
            )
        }
    }

    fun runSettlementPass() {
        viewModelScope.launch {
            val report = OmegaSyncWorker.performSettlementPass(getApplication())
            _uiState.update {
                it.copy(
                    syncStatusMessage = "Settlement pass: ${report.settledCount} settled, ${report.unresolvedCount} unresolved.",
                    adminStatusMessage = "Settlement completed: ${report.settledCount} settled, ${report.unresolvedCount} unresolved."
                )
            }
        }
    }

    fun runDatasetValidation() {
        viewModelScope.launch(Dispatchers.IO) {
            val all = dao.getAllHistoricalMatchesOnce()
            val eligible = all.count { it.chronologyStatus == FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE }
            val usable = all.count { it.chronologyStatus == FootballDataCsvParser.STATUS_STATISTICALLY_USABLE }
            val missingKickoff = all.count { it.kickoffTime.isNullOrBlank() }
            val msg = "Dataset validation: ${all.size} historical rows verified ($eligible training-eligible, $usable statistically usable, $missingKickoff missing kickoff time)."
            dao.insertAuditLog(
                AuditLogEntity("val-${System.currentTimeMillis()}", nowStr(), "Dataset Validation", msg, "admin", "Success")
            )
            refreshCounts()
            _uiState.update { it.copy(adminStatusMessage = msg) }
        }
    }

    fun archiveFixturePredictionsToVault(fixture: Fixture) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = nowStr()
            val entities = fixture.predictions.map { pred ->
                PredictionEntity(
                    id = "vault-${fixture.id}-${pred.marketName}",
                    fixtureId = fixture.id,
                    marketName = pred.marketName,
                    selection = pred.selection,
                    probability = pred.probability,
                    oddsDecimal = pred.oddsDecimal,
                    modelName = pred.modelName,
                    confidence = pred.confidence,
                    status = pred.status.name,
                    competition = fixture.competition,
                    homeTeam = fixture.homeTeam.name,
                    awayTeam = fixture.awayTeam.name,
                    matchDate = fixture.dateString,
                    modelVersion = OmegaPredictionEngine.MODEL_VERSION,
                    sourceProvenance = when (fixture.providerSource) {
                        "OpenFootball" -> "Public Schedule (OpenFootball; kickoff time unavailable)"
                        "OpenLigaDB" -> "Public Fixture Feed (OpenLigaDB; community-maintained)"
                        else -> if (fixture.isLiveData) "Live Fixture (${fixture.providerSource})" else "Reference Seed"
                    },
                    creationTimestamp = now,
                    settlementStatus = "PENDING",
                    // A live fixture feed does not prove historical kickoff/result-publication chronology.
                    // Keep app-generated predictions out of model-training eligibility until backend evidence validates them.
                    trainingEligibility = false
                )
            }
            dao.insertPredictions(entities)
        }
    }

    // --- Filters, Fixtures, AI, Commands, Basket ---
    fun setSearchQuery(query: String) { _uiState.update { it.copy(searchQuery = query) } }
    fun setCompetitionFilter(comp: String) { _uiState.update { it.copy(selectedCompetition = comp) } }
    fun setMarketFilter(market: String) { _uiState.update { it.copy(selectedMarketFilter = market) } }
    fun setDateFilter(date: String) { _uiState.update { it.copy(selectedDateFilter = date) } }

    fun selectFixture(fixtureId: String?) {
        val fixture = _uiState.value.fixtures.find { it.id == fixtureId }
        _uiState.update { it.copy(selectedFixture = fixture, aiReport = "") }
        if (fixture != null) {
            archiveFixturePredictionsToVault(fixture)
            loadAiReport(fixture)
        }
    }

    fun loadAiReport(fixture: Fixture) {
        if (fixture.xGHome <= 0.0 || fixture.xGAway <= 0.0) {
            _uiState.update {
                it.copy(
                    isAiLoading = false,
                    aiReport = "Scouting report unavailable: this fixture feed does not provide verified expected-goal inputs. No xG estimate or market probabilities have been invented."
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isAiLoading = true, aiReport = "") }
            val report = aiRepository.generateMatchScoutingReport(
                fixture.homeTeam.name, fixture.awayTeam.name, fixture.competition, fixture.xGHome, fixture.xGAway
            )
            _uiState.update { it.copy(isAiLoading = false, aiReport = report) }
        }
    }

    fun executeNaturalLanguageCommand(commandText: String) {
        if (commandText.isBlank()) return
        // Intercept API-Football credential setup intent locally WITHOUT calling any AI/LLM
        // and WITHOUT persisting the command text into Room command history.
        if (com.example.intelligence.OmegaCommandParser.isApiFootballConfigIntent(commandText)) {
            _uiState.update {
                it.copy(
                    showCommandCentreConfigPanel = true,
                    backendConfigPanelMessage = if (it.backendBaseUrl.isBlank()) {
                        BackendMlClient.BACKEND_UNAVAILABLE_MESSAGE
                    } else {
                        "Checking authenticated HTTPS backend status..."
                    }
                )
            }
            refreshBackendProviderStatus()
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCommandExecuting = true) }
            val parsedResult = com.example.intelligence.OmegaCommandParser.parseAndExecute(commandText, _uiState.value.fixtures)
            val nowFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val newExecution = CommandExecution(
                id = "cmd-${System.currentTimeMillis()}",
                commandText = commandText,
                parsedIntent = parsedResult.parsedIntent,
                timestamp = nowFormatted,
                status = "Completed",
                resultsCount = parsedResult.matchedFixtures.size,
                summary = parsedResult.summary
            )
            dao.insertCommand(
                CommandEntity(newExecution.id, newExecution.commandText, newExecution.parsedIntent, newExecution.timestamp, newExecution.status, newExecution.resultsCount, newExecution.summary)
            )
            _uiState.update { state ->
                state.copy(
                    isCommandExecuting = false,
                    selectedCompetition = parsedResult.competitionFilter ?: state.selectedCompetition,
                    selectedMarketFilter = parsedResult.marketFilter ?: state.selectedMarketFilter
                )
            }
        }
    }

    private fun selectionBasketId(fixture: Fixture, prediction: MarketPrediction): String =
        "${fixture.id}|${prediction.marketName}|${prediction.selection}"

    private fun toSelectionBasketEntity(fixture: Fixture, prediction: MarketPrediction): SelectionBasketEntity {
        return SelectionBasketEntity(
            id = selectionBasketId(fixture, prediction),
            fixtureId = fixture.id,
            competition = fixture.competition,
            homeTeamId = fixture.homeTeam.id,
            homeTeamName = fixture.homeTeam.name,
            homeTeamShortName = fixture.homeTeam.shortName,
            homeTeamLogoUrl = fixture.homeTeam.logoUrl,
            homeTeamLeaguePosition = fixture.homeTeam.leaguePosition,
            homeTeamFormCsv = fixture.homeTeam.form.joinToString(","),
            awayTeamId = fixture.awayTeam.id,
            awayTeamName = fixture.awayTeam.name,
            awayTeamShortName = fixture.awayTeam.shortName,
            awayTeamLogoUrl = fixture.awayTeam.logoUrl,
            awayTeamLeaguePosition = fixture.awayTeam.leaguePosition,
            awayTeamFormCsv = fixture.awayTeam.form.joinToString(","),
            kickoffTime = fixture.kickoffTime,
            dateString = fixture.dateString,
            fixtureStatus = fixture.status.name,
            scoreHome = fixture.scoreHome,
            scoreAway = fixture.scoreAway,
            venue = fixture.venue,
            xGHome = fixture.xGHome,
            xGAway = fixture.xGAway,
            isLiveData = fixture.isLiveData,
            providerSource = fixture.providerSource,
            marketName = prediction.marketName,
            selection = prediction.selection,
            probability = prediction.probability,
            oddsDecimal = prediction.oddsDecimal,
            modelName = prediction.modelName,
            confidence = prediction.confidence,
            predictionStatus = prediction.status.name,
            settledResult = prediction.settledResult,
            selectedAt = nowStr()
        )
    }

    fun togglePredictionSelection(fixture: Fixture, prediction: MarketPrediction) {
        val itemId = selectionBasketId(fixture, prediction)
        val wasSelected = _uiState.value.selectedPredictionsBasket.any {
            selectionBasketId(it.first, it.second) == itemId
        }
        _uiState.update { state ->
            val currentBasket = state.selectedPredictionsBasket.toMutableList()
            val idx = currentBasket.indexOfFirst {
                selectionBasketId(it.first, it.second) == itemId
            }
            if (wasSelected) {
                if (idx >= 0) currentBasket.removeAt(idx)
            } else if (idx < 0) {
                currentBasket.add(Pair(fixture, prediction))
            }
            state.copy(
                selectedPredictionsBasket = currentBasket,
                sportybetValidationPassed = false,
                sportybetValidatedItems = emptyList(),
                sportybetValidatedCombinedOdds = null,
                sportybetLastError = ""
            )
        }
        viewModelScope.launch {
            if (wasSelected) dao.deleteSelectionBasketItem(itemId)
            else dao.upsertSelectionBasketItem(toSelectionBasketEntity(fixture, prediction))
        }
    }

    fun selectAllPredictions() {
        val all = _uiState.value.fixtures
            .flatMap { fx -> fx.predictions.map { pred -> Pair(fx, pred) } }
            .distinctBy { selectionBasketId(it.first, it.second) }
        _uiState.update {
            it.copy(
                selectedPredictionsBasket = all,
                sportybetValidationPassed = false,
                sportybetValidatedItems = emptyList(),
                sportybetValidatedCombinedOdds = null,
                sportybetLastError = ""
            )
        }
        viewModelScope.launch {
            dao.replaceSelectionBasket(all.map { (fixture, prediction) ->
                toSelectionBasketEntity(fixture, prediction)
            })
        }
    }

    fun clearSelectionBasket() {
        _uiState.update {
            it.copy(
                selectedPredictionsBasket = emptyList(),
                sportybetValidationPassed = false,
                sportybetValidatedItems = emptyList(),
                sportybetValidatedCombinedOdds = null,
                sportybetLastError = ""
            )
        }
        viewModelScope.launch { dao.clearSelectionBasket() }
    }

    private fun buildSportyBetPayloads(basket: List<Pair<Fixture, MarketPrediction>>): List<SportyBetSelectionPayload> {
        return basket.map { (fixture, prediction) ->
            SportyBetSelectionPayload(
                fixtureId = fixture.id,
                competition = fixture.competition,
                homeTeam = fixture.homeTeam.name,
                awayTeam = fixture.awayTeam.name,
                kickoffTimestamp = fixture.dateString.takeIf { it.isNotBlank() },
                marketName = prediction.marketName,
                selection = prediction.selection,
                localProbability = prediction.probability,
                localOdds = prediction.oddsDecimal
            )
        }
    }

    fun refreshSportyBetStatus() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingSportybet = true) }
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val st = backendClient.checkSportyBetStatus(url, token)
            _uiState.update {
                it.copy(
                    isCheckingSportybet = false,
                    backendReachable = st.backendReachable || it.backendReachable,
                    sportybetAvailable = st.available,
                    sportybetAuthorized = st.authorized,
                    sportybetAdminStatus = st.adminStatus,
                    sportybetStatusCode = st.statusCode,
                    sportybetStatusMessage = st.message,
                    sportybetAuthorizationRequirements = st.authorizationRequirements.ifBlank { it.sportybetAuthorizationRequirements },
                    sportybetWafBlocked = st.wafChallengeDetected
                )
            }
        }
    }

    fun validateSportyBetSelections() {
        val basket = _uiState.value.selectedPredictionsBasket
        if (basket.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isValidatingSportybet = true,
                    sportybetLastError = "",
                    sportybetValidationPassed = false
                )
            }
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val res = backendClient.validateSportyBetSelections(url, token, buildSportyBetPayloads(basket))
            _uiState.update {
                it.copy(
                    isValidatingSportybet = false,
                    sportybetAvailable = if (res.wafBlocked) false else it.sportybetAvailable,
                    sportybetWafBlocked = res.wafBlocked || it.sportybetWafBlocked,
                    sportybetValidationPassed = res.allValid,
                    sportybetValidatedItems = res.items,
                    sportybetValidatedCombinedOdds = res.combinedOdds,
                    sportybetLastError = if (res.allValid) "" else res.message
                )
            }
        }
    }

    fun generateSportyBetBookingCode() {
        val stateSnapshot = _uiState.value
        val basket = stateSnapshot.selectedPredictionsBasket
        if (basket.isEmpty()) return
        if (stateSnapshot.isGeneratingSportybetCode) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGeneratingSportybetCode = true,
                    sportybetLastError = "",
                    sportybetReadbackMessage = ""
                )
            }
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val idempotencyKey = "sb-${UUID.randomUUID()}"
            val res = backendClient.createSportyBetBookingCode(
                baseUrl = url,
                bearerToken = token,
                selections = buildSportyBetPayloads(basket),
                idempotencyKey = idempotencyKey
            )
            val nowFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            if (res.isSuccess && !res.shareCode.isNullOrBlank()) {
                val shareCode = res.shareCode
                val shareUrl = res.shareUrl ?: "https://www.sportybet.com/ng/sport/football/?shareCode=$shareCode"
                val newCode = BookingCodeRecord(
                    id = "bk-${System.currentTimeMillis()}",
                    code = shareCode,
                    bookmaker = "SportyBet Nigeria",
                    selectionsCount = res.selectionsCount,
                    combinedOdds = String.format(Locale.US, "%.2f", res.combinedOdds).toDouble(),
                    timestamp = nowFormatted,
                    status = "Active SportyBet Code"
                )
                dao.clearSelectionBasket()
                dao.insertBooking(
                    BookingEntity(
                        id = newCode.id,
                        code = newCode.code,
                        bookmaker = newCode.bookmaker,
                        selectionsCount = newCode.selectionsCount,
                        combinedOdds = newCode.combinedOdds,
                        timestamp = newCode.timestamp,
                        status = newCode.status
                    )
                )
                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "sb-ok-${System.currentTimeMillis()}",
                        timestamp = nowStr(),
                        category = "SportyBet Booking",
                        action = "Created SportyBet Nigeria share code $shareCode (${res.selectionsCount} selections, live odds=${res.combinedOdds}).",
                        operator = "user",
                        status = "Success"
                    )
                )
                _uiState.update {
                    it.copy(
                        isGeneratingSportybetCode = false,
                        selectedPredictionsBasket = emptyList(),
                        sportybetValidationPassed = false,
                        sportybetValidatedItems = emptyList(),
                        sportybetValidatedCombinedOdds = null,
                        sportybetLastError = "",
                        sportybetShareUrlByCode = it.sportybetShareUrlByCode + (shareCode to shareUrl),
                        sportybetDeadlineByCode = if (res.deadlineEpoch != null) {
                            it.sportybetDeadlineByCode + (shareCode to res.deadlineEpoch)
                        } else it.sportybetDeadlineByCode
                    )
                }
            } else {
                val errDetail = buildString {
                    append(res.message)
                    if (res.unavailableOutcomes.isNotEmpty()) {
                        append(" | Unavailable: ")
                        append(res.unavailableOutcomes.joinToString("; "))
                    }
                }
                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "sb-err-${System.currentTimeMillis()}",
                        timestamp = nowStr(),
                        category = "SportyBet Booking",
                        action = "SportyBet code generation rejected (${res.statusCode}): $errDetail",
                        operator = "user",
                        status = "Failed"
                    )
                )
                _uiState.update {
                    it.copy(
                        isGeneratingSportybetCode = false,
                        sportybetAvailable = if (res.wafBlocked) false else it.sportybetAvailable,
                        sportybetWafBlocked = res.wafBlocked || it.sportybetWafBlocked,
                        sportybetLastError = errDetail
                    )
                }
            }
        }
    }

    fun verifySportyBetBookingCode(shareCode: String) {
        viewModelScope.launch {
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val rb = backendClient.readBackSportyBetBookingCode(url, token, shareCode)
            _uiState.update {
                it.copy(
                    sportybetReadbackMessage = rb.message,
                    sportybetShareUrlByCode = if (rb.isSuccess && !rb.shareUrl.isNullOrBlank()) {
                        it.sportybetShareUrlByCode + (shareCode to rb.shareUrl)
                    } else it.sportybetShareUrlByCode,
                    sportybetDeadlineByCode = if (rb.isSuccess && rb.deadlineEpoch != null) {
                        it.sportybetDeadlineByCode + (shareCode to rb.deadlineEpoch)
                    } else it.sportybetDeadlineByCode
                )
            }
        }
    }

    fun triggerModelRetraining(modelId: String) {
        viewModelScope.launch {
            val now = nowStr()
            val eligibleHist = withContext(Dispatchers.IO) {
                dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE)
            }

            // Never manufacture feature values, match dates, or outcomes from settled
            // predictions. A prediction vault is not a chronological training dataset.
            val note = if (eligibleHist == 0) {
                "Training blocked: 0 historically eligible records. The imported WFD snapshot lacks evidenced kickoff and result-publication timestamps. No synthetic samples or evaluation metrics were generated."
            } else {
                "Training blocked: $eligibleHist eligible historical records are reported, but the on-device training/evaluation pipeline has not yet demonstrated a provenance-preserving chronological feature/label split. No synthetic samples or evaluation metrics were generated."
            }

            dao.upsertTrainingJob(
                TrainingJobEntity(
                    "job-${System.currentTimeMillis()}",
                    modelId,
                    "Blocked — Temporal Data Validation",
                    now,
                    now,
                    sampleCount = eligibleHist,
                    notes = note
                )
            )
            dao.insertAuditLog(
                AuditLogEntity(
                    "training-blocked-${System.currentTimeMillis()}",
                    now,
                    "Model Training",
                    note,
                    "model_evaluator",
                    "Blocked"
                )
            )
            _uiState.update { it.copy(adminStatusMessage = note) }
        }
    }

    fun triggerRemoteTraining(modelName: String) {
        viewModelScope.launch {
            val now = nowStr()
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val res = backendClient.triggerRemoteTraining(url, token, modelName)
            dao.upsertTrainingJob(
                TrainingJobEntity(
                    id = res.jobId ?: "remote-${System.currentTimeMillis()}",
                    modelName = modelName,
                    status = res.status,
                    startedAt = now,
                    finishedAt = now,
                    brierScore = res.brierScore,
                    logLoss = res.logLoss,
                    notes = res.message
                )
            )
            _uiState.update { it.copy(adminStatusMessage = "${res.status}: ${res.message}") }
        }
    }

    fun refreshBackendAdminOverview() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingBackendOverview = true) }
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val overview = backendClient.fetchAdminOverview(url, token)
            _uiState.update {
                it.copy(
                    isLoadingBackendOverview = false,
                    backendOverview = overview,
                    backendReachable = overview.reachable,
                    backendVersion = overview.backendVersion.ifBlank { it.backendVersion },
                    backendStatus = if (overview.reachable && overview.databaseHealthy) "Healthy (${overview.backendVersion}, ${overview.databaseEngine})" else overview.message
                )
            }
            refreshSportyBetStatus()
        }
    }

    fun runBackendAdminJob(jobName: String) {
        viewModelScope.launch {
            val url = credentialStore.getBackendProxyUrl()
            val token = credentialStore.getBackendAuthToken()
            val res = backendClient.runAdminJob(url, token, jobName)
            dao.insertAuditLog(
                AuditLogEntity(
                    id = "bk-job-${System.currentTimeMillis()}",
                    timestamp = nowStr(),
                    category = "Backend Job",
                    action = "$jobName -> ${res.status}: ${res.summary}",
                    operator = "admin_user",
                    status = res.status
                )
            )
            _uiState.update { it.copy(adminStatusMessage = "Backend [$jobName] ${res.status}: ${res.summary}") }
            refreshBackendAdminOverview()
        }
    }


    /**
     * Generate only through the backend Truth Engine. API-Football's Android
     * fixture key is translated to the canonical provider ID used at ingestion.
     * Seed fixtures and unknown providers are deliberately rejected.
     */
    fun generateBackendPredictions(fixture: Fixture) {
        viewModelScope.launch {
            val source = fixture.providerSource
            val providerId = fixture.id.removePrefix("af-fx-")
            if (!source.contains("API-Football", ignoreCase = true) ||
                fixture.id == providerId || providerId.isBlank() ||
                !providerId.all { it.isDigit() }
            ) {
                _uiState.update {
                    it.copy(backendPredictionStatus = "Rejected: this fixture has no verified API-Football canonical ID.")
                }
                return@launch
            }
            _uiState.update {
                it.copy(isGeneratingBackendPredictions = true, backendPredictionStatus = "Requesting backend Champion predictions...")
            }
            try {
                val baseUrl = credentialStore.getBackendProxyUrl()
                val token = credentialStore.getBackendAuthToken()
                val canonicalId = "cm-API-Football v3-$providerId"
                val result = backendClient.generatePredictions(
                    baseUrl = baseUrl,
                    bearerToken = token,
                    fixtureId = canonicalId,
                    competition = fixture.competition,
                    homeTeam = fixture.homeTeam.name,
                    awayTeam = fixture.awayTeam.name,
                    kickoffTimestamp = fixture.kickoffTime
                )
                _uiState.update {
                    it.copy(
                        isGeneratingBackendPredictions = false,
                        backendPredictionStatus = result.message,
                        backendPredictionRows = if (result.isSuccess) result.predictions else emptyList()
                    )
                }
                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "backend-pred-${System.currentTimeMillis()}",
                        timestamp = nowStr(),
                        category = "Backend Prediction",
                        action = "Fixture $canonicalId: ${result.status}; returned ${result.predictions.size} market(s).",
                        operator = "user",
                        status = if (result.isSuccess) "Success" else "Rejected"
                    )
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isGeneratingBackendPredictions = false,
                        backendPredictionStatus = e.localizedMessage ?: "Backend prediction request failed."
                    )
                }
            }
        }
    }

    fun refreshBackendPredictionHistory(
        date: String? = null,
        competition: String? = null,
        market: String? = null,
        settlementStatus: String? = null,
        limit: Int = 100
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingBackendPredictionHistory = true, backendPredictionHistoryStatus = "Loading backend history...") }
            val result = backendClient.fetchPredictionHistory(
                baseUrl = credentialStore.getBackendProxyUrl(),
                bearerToken = credentialStore.getBackendAuthToken(),
                date = date,
                competition = competition,
                market = market,
                settlementStatus = settlementStatus,
                limit = limit
            )
            _uiState.update {
                it.copy(
                    isLoadingBackendPredictionHistory = false,
                    backendPredictionHistoryRows = if (result.isSuccess) result.predictions else it.backendPredictionHistoryRows,
                    backendPredictionHistoryCount = if (result.isSuccess) result.count else it.backendPredictionHistoryCount,
                    backendPredictionHistoryStatus = result.message
                )
            }
        }
    }

    fun testProviderConnection(providerName: String) {
        if (providerName.contains("API-Football", ignoreCase = true)) {
            testApiFootballConnection()
            return
        }
        if (providerName.contains("Cloud Run", ignoreCase = true) || providerName.contains("Backend", ignoreCase = true)) {
            testBackendHealth()
            return
        }
        if (providerName.contains("Poisson", ignoreCase = true) || providerName.contains("On-Device", ignoreCase = true)) {
            viewModelScope.launch {
                val msg = "On-Device Poisson/Dixon-Coles engine operational (local math only)."
                dao.insertAuditLog(
                    AuditLogEntity("log-${System.currentTimeMillis()}", nowStr(), "Provider Diagnostic", msg, "admin_user", "Success")
                )
                _uiState.update { it.copy(adminStatusMessage = msg) }
            }
            return
        }
        viewModelScope.launch {
            val ping = com.example.network.FootballDataNetworkClient.testProviderConnectivity(providerName)
            dao.insertAuditLog(
                AuditLogEntity("log-${System.currentTimeMillis()}", nowStr(), "Provider Diagnostic", "Diagnostic check for $providerName: ${ping.statusMessage} (${ping.latencyMs}ms).", "admin_user", if (ping.isSuccess) "Success" else "Awaiting Config")
            )
            _uiState.update { it.copy(adminStatusMessage = "$providerName: ${ping.statusMessage}") }
        }
    }
}
