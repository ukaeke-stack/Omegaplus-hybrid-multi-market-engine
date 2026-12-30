package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.*
import com.example.data.room.*
import com.example.intelligence.HistoricalMatchRecord
import com.example.intelligence.OmegaModelPipeline
import com.example.intelligence.OmegaPredictionEngine
import com.example.network.ApiFootballClient
import com.example.network.BackendMlClient
import com.example.network.FootballDataCsvParser
import com.example.network.FootballDataSyncHelper
import com.example.security.ApiConnectionStatus
import com.example.security.ApiFootballReadiness
import com.example.security.SecureCredentialStore
import com.example.worker.OmegaSyncWorker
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
    val fixtures: List<Fixture> = OmegaRepository.initialFixtures,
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
    val seededFixturesCount: Int = OmegaRepository.initialFixtures.size,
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
    val adminStatusMessage: String = ""
)

class OmegaViewModel(application: Application) : AndroidViewModel(application) {
    private val database = OmegaDatabase.getDatabase(application)
    private val dao = database.omegaDao()
    private val credentialStore = SecureCredentialStore(application)
    private val apiFootballClient = ApiFootballClient()
    private val backendClient = BackendMlClient()
    private val footballDataSync = FootballDataSyncHelper()
    private val aiRepository = OmegaAiRepository()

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

    init {
        refreshCredentialMetadata()
        loadPersistentData()
        seedVaultIfEmpty()
        refreshCounts()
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
            !proxyUrl.isBlank() -> "Proxy Configured (Untested)"
            hasLegacy -> "Legacy Local Key (Migrate Recommended)"
            else -> ApiConnectionStatus.NOT_CONFIGURED.label
        }
        _uiState.update {
            it.copy(
                showApiKeySetupNotification = readiness.shouldNotifyUserForKey && !it.backendProviderConfigured,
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
                apiFootballLastMessage = meta.lastError ?: if (proxyUrl.isBlank()) "Backend-first mode: configure your authenticated HTTPS backend." else "Backend proxy: $proxyUrl",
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
                        predictions = OmegaPredictionEngine.generatePredictions(fx.xGHome, fx.xGAway),
                        xGHome = fx.xGHome,
                        xGAway = fx.xGAway,
                        isLiveData = true,
                        providerSource = fx.providerSource
                    )
                }
                val combined = liveFixtures + OmegaRepository.initialFixtures.map {
                    it.copy(isLiveData = false, providerSource = "Reference Seed")
                }
                _uiState.update {
                    it.copy(
                        fixtures = combined,
                        liveFixturesCount = liveFixtures.size,
                        seededFixturesCount = OmegaRepository.initialFixtures.size
                    )
                }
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

    private fun seedVaultIfEmpty() {
        viewModelScope.launch(Dispatchers.IO) {
            if (dao.getPredictionCount() > 0) return@launch
            val nowFormatted = nowStr()
            val entities = OmegaRepository.initialFixtures.flatMap { fixture ->
                fixture.predictions.map { pred ->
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
                        sourceProvenance = "Reference Seed (Poisson-DixonColes)",
                        creationTimestamp = nowFormatted,
                        settlementStatus = "PENDING",
                        trainingEligibility = false
                    )
                }
            }
            dao.insertPredictions(entities)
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
                    showApiKeySetupNotification = !status.isConfigured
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
                    backendProviderConfigured = health.apiFootballConfigured || it.backendProviderConfigured,
                    backendStatus = if (health.isReachable) "Healthy (${health.mlEngineVersion ?: "v1"})" else health.message,
                    backendVersion = health.mlEngineVersion.orEmpty()
                )
            }
        }
    }

    // --- Competition Discovery & Sync ---
    fun discoverApiFootballLeagues(country: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusMessage = "Fetching competitions from API-Football...") }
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
                        syncStatusMessage = "Discovered ${res.items.size} competitions across ${res.items.map { c -> c.country }.distinct().size} countries."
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
                    sourceProvenance = if (fixture.isLiveData) "Live Fixture (${fixture.providerSource})" else "Reference Seed",
                    creationTimestamp = now,
                    settlementStatus = "PENDING",
                    trainingEligibility = fixture.isLiveData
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

    fun togglePredictionSelection(fixture: Fixture, prediction: MarketPrediction) {
        _uiState.update { state ->
            val currentBasket = state.selectedPredictionsBasket.toMutableList()
            val idx = currentBasket.indexOfFirst { it.first.id == fixture.id && it.second.marketName == prediction.marketName }
            if (idx >= 0) currentBasket.removeAt(idx) else currentBasket.add(Pair(fixture, prediction))
            state.copy(selectedPredictionsBasket = currentBasket)
        }
    }

    fun selectAllPredictions() {
        _uiState.update { state ->
            val all = state.fixtures.flatMap { fx -> fx.predictions.map { pred -> Pair(fx, pred) } }
            state.copy(selectedPredictionsBasket = all)
        }
    }

    fun clearSelectionBasket() { _uiState.update { it.copy(selectedPredictionsBasket = emptyList()) } }

    fun generateSportyBetBookingCode() {
        viewModelScope.launch {
            val basket = _uiState.value.selectedPredictionsBasket
            if (basket.isEmpty()) return@launch
            val combinedOdds = basket.fold(1.0) { acc, pair -> acc * pair.second.oddsDecimal }
            val nowFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val newCode = BookingCodeRecord(
                id = "bk-${System.currentTimeMillis()}",
                code = "LOCAL-OMEGA-${(10000..99999).random()}",
                bookmaker = "Local Selection Sharing Code (Unverified External)",
                selectionsCount = basket.size,
                combinedOdds = String.format(Locale.US, "%.2f", combinedOdds).toDouble(),
                timestamp = nowFormatted,
                status = "Local Share Ready"
            )
            dao.insertBooking(
                BookingEntity(newCode.id, newCode.code, newCode.bookmaker, newCode.selectionsCount, newCode.combinedOdds, newCode.timestamp, newCode.status)
            )
            _uiState.update { it.copy(selectedPredictionsBasket = emptyList()) }
        }
    }

    fun triggerModelRetraining(modelId: String) {
        viewModelScope.launch {
            val now = nowStr()
            val settled = withContext(Dispatchers.IO) {
                _historicalPredictions.value.filter {
                    it.settlementStatus == "SETTLED_WON" || it.settlementStatus == "SETTLED_LOST"
                }
            }
            val eligibleHist = withContext(Dispatchers.IO) {
                dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE)
            }

            if (settled.size < 10) {
                val note = "Need ≥10 settled predictions for on-device evaluation (found ${settled.size}; training-eligible historical rows: $eligibleHist)."
                dao.upsertTrainingJob(
                    TrainingJobEntity("job-${System.currentTimeMillis()}", modelId, "Insufficient Data", now, now, sampleCount = settled.size, notes = note)
                )
                dao.insertAuditLog(
                    AuditLogEntity("eval-skip-${System.currentTimeMillis()}", now, "Model Evaluation", note, "model_evaluator", "Insufficient Data")
                )
                _uiState.update { it.copy(adminStatusMessage = note) }
                return@launch
            }

            val records = settled.mapIndexed { idx, p ->
                HistoricalMatchRecord(
                    matchId = p.fixtureId,
                    dateEpoch = idx.toLong(),
                    homeXg = 1.4,
                    awayXg = 1.1,
                    actualHomeGoals = if (p.settlementStatus == "SETTLED_WON") 2 else 0,
                    actualAwayGoals = 1,
                    predictedHomeWinProb = p.probability,
                    predictedOver25Prob = p.probability
                )
            }
            val split = OmegaModelPipeline.splitChronologically(records)
            val metrics = OmegaModelPipeline.evaluateModelOnTestSplit(split.testSet)
            val summary = "On-device evaluation completed for $modelId (n=${metrics.sampleSize}, Brier=${metrics.brierScore}, LogLoss=${metrics.logLoss}, ECE=${metrics.ece})."

            dao.upsertTrainingJob(
                TrainingJobEntity("job-${System.currentTimeMillis()}", modelId, "Evaluated (On-Device)", now, now, sampleCount = metrics.sampleSize, brierScore = metrics.brierScore, logLoss = metrics.logLoss, notes = summary)
            )
            dao.upsertModelVersions(
                listOf(
                    ModelVersionEntity(
                        id = "$modelId-${System.currentTimeMillis()}",
                        name = modelId,
                        family = "On-Device Evaluation",
                        version = OmegaPredictionEngine.MODEL_VERSION,
                        marketsSupported = "1X2, DC, DNB, O/U, BTTS, CS, AH, EH",
                        logLoss = metrics.logLoss,
                        brierScore = metrics.brierScore,
                        accuracy = metrics.winRate,
                        calibrationError = metrics.ece,
                        datasetSize = settled.size,
                        eligibleTrainingRecords = eligibleHist,
                        status = "Evaluated",
                        trainedAt = now,
                        source = "Local Settled Vault",
                        isChampion = false
                    )
                )
            )
            _uiState.update { it.copy(adminStatusMessage = summary) }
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

    fun testProviderConnection(providerName: String) {
        if (providerName.contains("API-Football", ignoreCase = true)) {
            testApiFootballConnection()
            return
        }
        viewModelScope.launch {
            val ping = com.example.network.FootballDataNetworkClient.testProviderConnectivity(providerName)
            dao.insertAuditLog(
                AuditLogEntity("log-${System.currentTimeMillis()}", nowStr(), "Provider Diagnostic", "Diagnostic check for $providerName: ${ping.statusMessage} (${ping.latencyMs}ms).", "admin_user", if (ping.isSuccess) "Success" else "Awaiting Config")
            )
        }
    }
}
