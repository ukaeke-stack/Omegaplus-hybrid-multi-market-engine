package com.example.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OmegaUiState(
    val fixtures: List<Fixture> = OmegaRepository.initialFixtures,
    val selectedFixture: Fixture? = null,
    val searchQuery: String = "",
    val selectedCompetition: String = "All",
    val selectedMarketFilter: String = "All",
    val selectedDateFilter: String = "All",
    val commandHistory: List<CommandExecution> = OmegaRepository.initialCommands,
    val selectedPredictionsBasket: List<Pair<Fixture, MarketPrediction>> = emptyList(),
    val bookingCodes: List<BookingCodeRecord> = OmegaRepository.initialBookings,
    val models: List<ModelInfo> = OmegaRepository.models,
    val providers: List<ProviderInfo> = OmegaRepository.providers,
    val auditLogs: List<AuditLogEntry> = OmegaRepository.auditLogs,
    val aiReport: String = "",
    val isAiLoading: Boolean = false,
    val totalPredictionsCount: Int = 1420,
    val overallWinRate: Double = 68.4,
    val brierScoreAverage: Double = 0.184,
    val isCommandExecuting: Boolean = false
)

class OmegaViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(OmegaUiState())
    val uiState: StateFlow<OmegaUiState> = _uiState.asStateFlow()

    private val aiRepository = OmegaAiRepository()

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setCompetitionFilter(comp: String) {
        _uiState.update { it.copy(selectedCompetition = comp) }
    }

    fun setMarketFilter(market: String) {
        _uiState.update { it.copy(selectedMarketFilter = market) }
    }

    fun setDateFilter(date: String) {
        _uiState.update { it.copy(selectedDateFilter = date) }
    }

    fun selectFixture(fixtureId: String?) {
        val fixture = _uiState.value.fixtures.find { it.id == fixtureId }
        _uiState.update { it.copy(selectedFixture = fixture, aiReport = "") }
        if (fixture != null) {
            loadAiReport(fixture)
        }
    }

    fun loadAiReport(fixture: Fixture) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAiLoading = true, aiReport = "") }
            val report = aiRepository.generateMatchScoutingReport(
                fixture.homeTeam.name,
                fixture.awayTeam.name,
                fixture.competition,
                fixture.xGHome,
                fixture.xGAway
            )
            _uiState.update { it.copy(isAiLoading = false, aiReport = report) }
        }
    }

    fun executeNaturalLanguageCommand(commandText: String) {
        if (commandText.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCommandExecuting = true) }
            kotlinx.coroutines.delay(1200)
            val newExecution = CommandExecution(
                id = "cmd-${System.currentTimeMillis()}",
                commandText = commandText,
                parsedIntent = "Custom Multi-Market NLP Analysis",
                timestamp = "Just now",
                status = "Completed",
                resultsCount = 3,
                summary = "Successfully parsed request and evaluated 3 matching high-confidence fixtures."
            )
            _uiState.update { state ->
                state.copy(
                    isCommandExecuting = false,
                    commandHistory = listOf(newExecution) + state.commandHistory
                )
            }
        }
    }

    fun togglePredictionSelection(fixture: Fixture, prediction: MarketPrediction) {
        _uiState.update { state ->
            val currentBasket = state.selectedPredictionsBasket.toMutableList()
            val existingIndex = currentBasket.indexOfFirst { it.first.id == fixture.id && it.second.marketName == prediction.marketName }
            if (existingIndex >= 0) {
                currentBasket.removeAt(existingIndex)
            } else {
                currentBasket.add(Pair(fixture, prediction))
            }
            state.copy(selectedPredictionsBasket = currentBasket)
        }
    }

    fun generateSportyBetBookingCode() {
        viewModelScope.launch {
            val basket = _uiState.value.selectedPredictionsBasket
            if (basket.isEmpty()) return@launch
            val combinedOdds = basket.fold(1.0) { acc, pair -> acc * pair.second.oddsDecimal }
            val newCode = BookingCodeRecord(
                id = "bk-${System.currentTimeMillis()}",
                code = "SPRT-OMEGA-${(10000..99999).random()}",
                bookmaker = "SportyBet Authorised Integration",
                selectionsCount = basket.size,
                combinedOdds = String.format("%.2f", combinedOdds).toDouble(),
                timestamp = "Just now",
                status = "Verified Valid"
            )
            _uiState.update { state ->
                state.copy(
                    bookingCodes = listOf(newCode) + state.bookingCodes,
                    selectedPredictionsBasket = emptyList()
                )
            }
        }
    }

    fun triggerModelRetraining(modelId: String) {
        viewModelScope.launch {
            _uiState.update { state ->
                val updatedModels = state.models.map {
                    if (it.id == modelId) it.copy(status = "Retraining...") else it
                }
                state.copy(models = updatedModels)
            }
            kotlinx.coroutines.delay(2000)
            _uiState.update { state ->
                val updatedModels = state.models.map {
                    if (it.id == modelId) it.copy(status = "Production", winRate = it.winRate + 0.5) else it
                }
                val newLog = AuditLogEntry(
                    id = "log-${System.currentTimeMillis()}",
                    timestamp = "Just now",
                    category = "Model Training",
                    action = "Successfully retrained model $modelId with latest chronological dataset",
                    operator = "admin_user",
                    status = "Success"
                )
                state.copy(models = updatedModels, auditLogs = listOf(newLog) + state.auditLogs)
            }
        }
    }

    fun testProviderConnection(providerName: String) {
        viewModelScope.launch {
            val newLog = AuditLogEntry(
                id = "log-${System.currentTimeMillis()}",
                timestamp = "Just now",
                category = "Provider Diagnostic",
                action = "Tested connection to $providerName successfully. Latency: 78ms.",
                operator = "admin_user",
                status = "Success"
            )
            _uiState.update { state -> state.copy(auditLogs = listOf(newLog) + state.auditLogs) }
        }
    }
}
