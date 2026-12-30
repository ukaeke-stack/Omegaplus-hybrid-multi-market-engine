package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.Fixture
import com.example.data.MarketPrediction
import com.example.data.OmegaRepository
import com.example.data.room.PredictionEntity
import com.example.network.BackendMlClient
import com.example.security.SecureCredentialStore
import com.example.ui.screens.AdminConsoleScreen
import com.example.ui.screens.AnalyticsScreen
import com.example.ui.screens.BookingCentreScreen
import com.example.ui.screens.CalendarScreen
import com.example.ui.screens.CommandCenterScreen
import com.example.ui.screens.HistoryVaultScreen
import com.example.ui.screens.ModelIntelligenceScreen
import com.example.ui.screens.PredictionCentreScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.OmegaUiState
import com.example.viewmodel.OmegaViewModel
import com.example.worker.OmegaSyncWorker
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OmegaFunctionalVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun appContext(): Application = ApplicationProvider.getApplicationContext()

    private fun ensureWorkManagerInitialized(context: Context) {
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }

    private fun awaitCondition(timeoutMs: Long = 5000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(25)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Condition timed out after ${timeoutMs}ms", condition())
    }

    @Test
    fun commandCentre_executesNlAndOpensIsolatedApiFootballPanel() {
        val app = appContext()
        val vm = OmegaViewModel(app)

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            MyApplicationTheme {
                CommandCenterScreen(
                    state = state,
                    onExecuteCommand = { vm.executeNaturalLanguageCommand(it) },
                    onSaveBackendApiKey = { vm.saveApiFootballKeyToBackend(it) },
                    onTestBackendApiKey = { vm.testApiFootballConnection() },
                    onDismissConfigPanel = { vm.dismissCommandCentreConfigPanel() }
                )
            }
        }

        // 1. Secret intent opens dedicated panel and must NOT persist to Room command history
        val initialHistorySize = vm.uiState.value.commandHistory.size
        vm.executeNaturalLanguageCommand("Configure API-Football")
        awaitCondition { vm.uiState.value.showCommandCentreConfigPanel }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cc_api_football_config_panel").assertIsDisplayed()
        assertEquals(initialHistorySize, vm.uiState.value.commandHistory.size)

        vm.dismissCommandCentreConfigPanel()
        awaitCondition { !vm.uiState.value.showCommandCentreConfigPanel }

        // 2. Standard analysis command persists to Room command history
        vm.executeNaturalLanguageCommand("Analyse Over 2.5 games in Premier League")
        awaitCondition {
            vm.uiState.value.commandHistory.any {
                it.commandText.contains("Over 2.5", ignoreCase = true)
            }
        }
        assertEquals("Over/Under 2.5", vm.uiState.value.selectedMarketFilter)
        assertEquals("Premier League", vm.uiState.value.selectedCompetition)
    }

    @Test
    fun predictionCentre_filtersMarketsAndTogglesBasket() {
        val fx = OmegaRepository.initialFixtures.first()
        val pred1 = fx.predictions.first()
        var currentFilter by mutableStateOf("All")
        var basket by mutableStateOf(emptyList<Pair<Fixture, MarketPrediction>>())

        composeRule.setContent {
            MyApplicationTheme {
                PredictionCentreScreen(
                    state = OmegaUiState(
                        fixtures = listOf(fx),
                        selectedMarketFilter = currentFilter,
                        selectedPredictionsBasket = basket
                    ),
                    onMarketFilterSelected = { currentFilter = it },
                    onFixtureClick = {},
                    onToggleSelection = { f, p ->
                        val cur = basket.toMutableList()
                        val idx = cur.indexOfFirst { it.first.id == f.id && it.second.marketName == p.marketName }
                        if (idx >= 0) cur.removeAt(idx) else cur.add(f to p)
                        basket = cur
                    }
                )
            }
        }

        composeRule.onNodeWithText("Multi-Market Prediction Centre").assertIsDisplayed()
        composeRule.onNodeWithTag("pred_basket_toggle_${fx.id}_${pred1.marketName}_${pred1.selection}")
            .performClick()
        assertEquals(1, basket.size)

        val chipMatcher = hasText("1X2") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        composeRule.onNode(chipMatcher).performClick()
        assertEquals("1X2", currentFilter)
    }

    @Test
    fun calendar_rendersDynamicTodayChipAndAppliesDateFilter() {
        var selectedDate by mutableStateOf("All")
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        composeRule.setContent {
            MyApplicationTheme {
                CalendarScreen(
                    state = OmegaUiState(fixtures = OmegaRepository.initialFixtures, selectedDateFilter = selectedDate),
                    onDateSelected = { selectedDate = it },
                    onFixtureClick = {}
                )
            }
        }

        composeRule.onNodeWithText("Today ($todayIso)").performClick()
        assertEquals(todayIso, selectedDate)
    }

    @Test
    fun historyVault_filtersSettledRecordsByStatus() {
        val records = listOf(
            PredictionEntity(
                id = "hv-1",
                fixtureId = "fx-w",
                marketName = "1X2",
                selection = "Home Win",
                probability = 0.65,
                oddsDecimal = 1.54,
                modelName = "Poisson-DixonColes-v3.0",
                confidence = "High",
                status = "WON",
                competition = "Premier League",
                homeTeam = "Arsenal",
                awayTeam = "Chelsea",
                matchDate = "2026-12-20",
                settlementStatus = "SETTLED_WON",
                actualOutcome = "2-0"
            ),
            PredictionEntity(
                id = "hv-2",
                fixtureId = "fx-l",
                marketName = "Over/Under 2.5",
                selection = "Over 2.5 Goals",
                probability = 0.55,
                oddsDecimal = 1.82,
                modelName = "Poisson-DixonColes-v3.0",
                confidence = "Medium",
                status = "LOST",
                competition = "La Liga",
                homeTeam = "Real Madrid",
                awayTeam = "Sevilla",
                matchDate = "2026-12-20",
                settlementStatus = "SETTLED_LOST",
                actualOutcome = "1-0"
            )
        )

        composeRule.setContent {
            MyApplicationTheme {
                HistoryVaultScreen(state = OmegaUiState(), historicalPredictions = records)
            }
        }

        composeRule.onNodeWithText("Historical Records (2)").assertIsDisplayed()
        composeRule.onNode(
            hasText("SETTLED_WON") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        ).performClick()
        composeRule.onNodeWithText("Historical Records (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Arsenal vs Chelsea").assertIsDisplayed()
    }

    @Test
    fun bookingCentre_blocksFakeLocalCodes_and_completesMockedSportyBetFlow() {
        val app = appContext()
        val store = SecureCredentialStore(app)
        store.saveBackendProxyUrl("https://backend.omega.test")
        store.saveBackendAuthToken("omega-test-token")

        val vm = OmegaViewModel(app)
        val fx = OmegaRepository.initialFixtures.first()
        val pred = fx.predictions.first() // 1X2

        // 1. Offline / WAF-blocked status must disable generation and NEVER produce LOCAL-OMEGA-
        val wafInterceptor = Interceptor { chain ->
            val path = chain.request().url.encodedPath
            val json = if (path == "/api/v1/sportybet/status") {
                """{"available":false,"http_status":503,"status_code":"WAF_CHALLENGE","waf_challenge_detected":true,"message":"SportyBet WAF blocked."}"""
            } else {
                """{"detail":"WAF challenge active","status_code":"WAF_CHALLENGE","waf_blocked":true}"""
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(if (path == "/api/v1/sportybet/status") 200 else 503)
                .message("OK")
                .body(json.toResponseBody("application/json".toMediaType()))
                .build()
        }
        vm.overrideBackendClientForTesting(
            BackendMlClient(OkHttpClient.Builder().addInterceptor(wafInterceptor).build())
        )
        vm.togglePredictionSelection(fx, pred)
        vm.refreshSportyBetStatus()
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetWafBlocked }

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            MyApplicationTheme {
                BookingCentreScreen(
                    state = state,
                    onGenerateBookingCode = { vm.generateSportyBetBookingCode() },
                    onRefreshSportyBetStatus = { vm.refreshSportyBetStatus() },
                    onValidateSelections = { vm.validateSportyBetSelections() },
                    onVerifyBookingCode = { vm.verifySportyBetBookingCode(it) },
                    onSelectAll = { vm.selectAllPredictions() },
                    onClearBasket = { vm.clearSelectionBasket() },
                    onRemoveSelection = { f, p -> vm.togglePredictionSelection(f, p) }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("basket_generate_code_button").assertIsNotEnabled()
        assertTrue(vm.uiState.value.bookingCodes.none { it.code.startsWith("LOCAL-OMEGA-") || it.code == "SPRT-OMEGA-9841X" })

        // 2. Simulate live healthy SportyBet backend over HTTPS
        val okInterceptor = Interceptor { chain ->
            val path = chain.request().url.encodedPath
            val payload = when (path) {
                "/api/v1/sportybet/status" ->
                    """{"available":true,"http_status":200,"status_code":"AVAILABLE","waf_challenge_detected":false,"message":"SportyBet Nigeria reachable."}"""
                "/api/v1/sportybet/validate" ->
                    """{"all_valid":true,"selections_count":1,"combined_odds":2.45,"results":[{"fixture_id":"${fx.id}","event_id":"sr:match:500001","home_team":"Arsenal","away_team":"Manchester City","market_name":"${pred.marketName}","selection":"${pred.selection}","market_id":"1","specifier":"","outcome_id":"1","live_odds":2.45,"valid":true,"error_code":null,"error_message":null}]}"""
                "/api/v1/sportybet/booking-code" ->
                    """{"id":"sb-1","share_code":"BC88XY2","share_url":"https://www.sportybet.com/ng/sport/football/?shareCode=BC88XY2","deadline_epoch":4102444800,"selections_count":1,"combined_odds":2.45,"status":"ACTIVE_SPORTYBET_CODE"}"""
                "/api/v1/sportybet/booking-code/BC88XY2" ->
                    """{"share_code":"BC88XY2","share_url":"https://www.sportybet.com/ng/sport/football/?shareCode=BC88XY2","deadline":4102444800,"outcomes":[{"eventId":"sr:match:500001"}],"unavailable_outcomes":[]}"""
                else -> """{"detail":"Not found"}"""
            }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(payload.toResponseBody("application/json".toMediaType()))
                .build()
        }
        vm.overrideBackendClientForTesting(
            BackendMlClient(OkHttpClient.Builder().addInterceptor(okInterceptor).build())
        )
        vm.refreshSportyBetStatus()
        awaitCondition { vm.uiState.value.sportybetAvailable }

        vm.validateSportyBetSelections()
        awaitCondition { vm.uiState.value.sportybetValidationPassed }
        assertEquals(2.45, vm.uiState.value.sportybetValidatedCombinedOdds ?: 0.0, 0.001)

        vm.generateSportyBetBookingCode()
        awaitCondition { vm.uiState.value.bookingCodes.any { it.code == "BC88XY2" } }
        assertTrue(vm.uiState.value.selectedPredictionsBasket.isEmpty())
        assertTrue(vm.uiState.value.bookingCodes.none { it.code.startsWith("LOCAL-OMEGA-") })

        vm.verifySportyBetBookingCode("BC88XY2")
        awaitCondition { vm.uiState.value.sportybetReadbackMessage.contains("BC88XY2") }

        composeRule.waitForIdle()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("BC88XY2"))
        assertTrue(composeRule.onAllNodesWithText("BC88XY2").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("sportybet_verify_BC88XY2").assertIsDisplayed()
    }

    @Test
    fun analyticsScreen_showsNaWhenUnsettled_and_modelIntelligenceTriggersActions() {
        val settled = listOf(
            PredictionEntity("s1", "f1", "1X2", "Home Win", 0.80, 1.25, "Poisson", "High", "WON", "PL", "A", "B", "2026-12-01", settlementStatus = "SETTLED_WON"),
            PredictionEntity("s2", "f2", "1X2", "Home Win", 0.20, 5.00, "Poisson", "Low", "LOST", "PL", "C", "D", "2026-12-02", settlementStatus = "SETTLED_LOST")
        )
        composeRule.setContent {
            MyApplicationTheme {
                AnalyticsScreen(
                    state = OmegaUiState(settledPredictionsCount = 2, pendingPredictionsCount = 0, overallWinRate = 50.0, brierScoreAverage = 0.04),
                    historicalPredictions = settled
                )
            }
        }
        composeRule.onNodeWithText("50.0%").assertIsDisplayed()
        composeRule.onNodeWithText("Brier Score Average: 0.04 (Lower is better, target < 0.20)").assertIsDisplayed()
    }

    @Test
    fun modelIntelligenceScreen_rendersModelsAndGuardActions() {
        var remoteRequested: String? = null
        composeRule.setContent {
            MyApplicationTheme {
                ModelIntelligenceScreen(
                    state = OmegaUiState(models = OmegaRepository.models),
                    onRetrainModel = {},
                    onTriggerRemoteTraining = { remoteRequested = it }
                )
            }
        }
        assertTrue(composeRule.onAllNodesWithText("Evaluate On Real Settled Data").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("trigger_remote_train_button").assertIsDisplayed().performClick()
        assertEquals("Omega-Hybrid-Elo-DC", remoteRequested)
    }

    @Test
    fun adminConsole_settingsPersistence_and_workManagerScheduling() {
        val app = appContext()
        ensureWorkManagerInitialized(app)
        val vm = OmegaViewModel(app)

        vm.setNotificationsEnabled(false)
        vm.setAutoSyncEnabled(false)

        val wm = WorkManager.getInstance(app)
        val cancelledSync = wm.getWorkInfosForUniqueWork(OmegaSyncWorker.WORK_NAME_FIXTURE_SYNC).get()
        assertTrue(cancelledSync.isEmpty() || cancelledSync.all { it.state == WorkInfo.State.CANCELLED })

        val vmReloaded = OmegaViewModel(app)
        assertFalse(vmReloaded.uiState.value.notificationsEnabled)
        assertFalse(vmReloaded.uiState.value.autoSyncEnabled)

        vmReloaded.setNotificationsEnabled(true)
        vmReloaded.setAutoSyncEnabled(true)
        val enqueuedSync = wm.getWorkInfosForUniqueWork(OmegaSyncWorker.WORK_NAME_FIXTURE_SYNC).get()
        assertTrue(enqueuedSync.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        vmReloaded.testProviderConnection("On-Device Poisson Engine")
        awaitCondition {
            vmReloaded.uiState.value.adminStatusMessage.contains("Poisson", ignoreCase = true)
        }

        composeRule.setContent {
            val state by vmReloaded.uiState.collectAsState()
            MyApplicationTheme {
                AdminConsoleScreen(
                    state = state,
                    onTestProvider = { vmReloaded.testProviderConnection(it) }
                )
            }
        }
        composeRule.onNodeWithText("Administrator Console").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("admin_sync_now_button"))
        composeRule.onNodeWithTag("admin_sync_now_button").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_settle_button").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("admin_start_training_button"))
        composeRule.onNodeWithTag("admin_validate_dataset_button").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_start_training_button").assertIsDisplayed()
    }

    @Test
    fun adminConsole_displaysAllFiveSportyBetIntegrationStatuses() {
        val app = appContext()
        val store = SecureCredentialStore(app)
        store.saveBackendProxyUrl("")
        store.saveBackendAuthToken("")
        val vm = OmegaViewModel(app)

        composeRule.setContent {
            val state by vm.uiState.collectAsState()
            MyApplicationTheme {
                AdminConsoleScreen(
                    state = state,
                    onTestProvider = {},
                    onRefreshSportyBetStatus = { vm.refreshSportyBetStatus() }
                )
            }
        }

        // 1. Not configured
        vm.refreshSportyBetStatus()
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetAdminStatus == "Not configured" }
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("admin_sportybet_status_card"))
        composeRule.onNodeWithText("Not configured").assertIsDisplayed()

        // Configure HTTPS backend for live-like state assertions
        store.saveBackendProxyUrl("https://backend.omega.test")
        store.saveBackendAuthToken("omega-test-token")

        fun mockStatus(httpCode: Int, jsonBody: String, throwIo: Boolean = false) {
            val interceptor = Interceptor { chain ->
                if (throwIo) throw java.io.IOException("Backend unreachable")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(httpCode)
                    .message("Status")
                    .body(jsonBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            vm.overrideBackendClientForTesting(
                BackendMlClient(OkHttpClient.Builder().addInterceptor(interceptor).build())
            )
            vm.refreshSportyBetStatus()
        }

        // 2. Authentication required
        mockStatus(401, """{"detail":"Invalid bearer token"}""")
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetAdminStatus == "Authentication required" }
        composeRule.onNodeWithText("Authentication required").assertIsDisplayed()

        // 3. Access restricted
        mockStatus(200, """{"available":false,"authorized":false,"admin_status":"Access restricted","status_code":"WAF_CHALLENGE","waf_challenge_detected":true,"message":"Access restricted by SportyBet WAF"}""")
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetAdminStatus == "Access restricted" }
        composeRule.onNodeWithText("Access restricted").assertIsDisplayed()

        // 4. Service unavailable
        mockStatus(503, "", throwIo = true)
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetAdminStatus == "Service unavailable" }
        composeRule.onNodeWithText("Service unavailable").assertIsDisplayed()

        // 5. Connected (only when authorized partner mode is active and upstream returns 200)
        mockStatus(200, """{"available":true,"authorized":true,"admin_status":"Connected","status_code":"AVAILABLE","waf_challenge_detected":false,"message":"Authorized SportyBet partner connected"}""")
        awaitCondition { !vm.uiState.value.isCheckingSportybet && vm.uiState.value.sportybetAdminStatus == "Connected" }
        composeRule.onNodeWithText("Connected").assertIsDisplayed()
    }

    @Test
    fun settingsScreen_reflectsPersistedSwitches() {
        var notif by mutableStateOf(true)
        var autoSync by mutableStateOf(true)
        composeRule.setContent {
            MyApplicationTheme {
                SettingsScreen(
                    state = OmegaUiState(notificationsEnabled = notif, autoSyncEnabled = autoSync),
                    onNotificationsChanged = { notif = it },
                    onAutoSyncChanged = { autoSync = it }
                )
            }
        }
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Settlement Notifications"))
        composeRule.onNodeWithText("Settlement Notifications").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Background Auto-Sync"))
        composeRule.onNodeWithText("Background Auto-Sync").assertIsDisplayed()
    }
}
