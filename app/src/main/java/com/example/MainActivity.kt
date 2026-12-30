package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.components.Screen
import com.example.ui.screens.*
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.OmegaViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: OmegaViewModel by viewModels()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel.syncBackgroundWorkersWithPreference()

        setContent {
            MyApplicationTheme {
                val navController = rememberNavController()
                val uiState by viewModel.uiState.collectAsState()
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route

                val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
                val scope = rememberCoroutineScope()

                val navigationItems = listOf(
                    Screen.Dashboard,
                    Screen.CommandCentre,
                    Screen.Fixtures,
                    Screen.Predictions,
                    Screen.Calendar,
                    Screen.HistoryVault,
                    Screen.BookingCentre,
                    Screen.Analytics,
                    Screen.Models,
                    Screen.CompetitionDiscovery,
                    Screen.HistoricalImport,
                    Screen.Admin,
                    Screen.ApiFootballConfig,
                    Screen.Settings
                )

                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(
                            modifier = Modifier.width(300.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                MaterialTheme.colorScheme.primary,
                                                MaterialTheme.colorScheme.tertiary
                                            )
                                        )
                                    )
                                    .padding(24.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Image(
                                        painter = painterResource(id = R.drawable.omegaplus_icon_cropped),
                                        contentDescription = "OMEGAPLUS Icon",
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "OMEGAPLUS HYBRID",
                                            color = Color.White,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Sports Intelligence Platform",
                                            color = Color(0xFFFFEFA7),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }

                            HorizontalDivider()

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(horizontal = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                contentPadding = PaddingValues(vertical = 12.dp)
                            ) {
                                val groupedItems = navigationItems.groupBy { it.group }
                                groupedItems.forEach { (groupName, items) ->
                                    item {
                                        Text(
                                            text = groupName.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 12.dp)
                                        )
                                    }
                                    items(items) { screen ->
                                        NavigationDrawerItem(
                                            icon = { Icon(screen.icon, contentDescription = screen.title) },
                                            label = { Text(screen.title) },
                                            badge = if (uiState.showApiKeySetupNotification &&
                                                (screen == Screen.ApiFootballConfig || screen == Screen.Settings)
                                            ) {
                                                {
                                                    Badge(containerColor = MaterialTheme.colorScheme.error) {
                                                        Text("!", fontSize = 10.sp, color = MaterialTheme.colorScheme.onError)
                                                    }
                                                }
                                            } else null,
                                            selected = currentRoute == screen.route,
                                            onClick = {
                                                scope.launch { drawerState.close() }
                                                if (currentRoute != screen.route) {
                                                    navController.navigate(screen.route) {
                                                        popUpTo(navController.graph.startDestinationId) { saveState = true }
                                                        launchSingleTop = true
                                                        restoreState = true
                                                    }
                                                }
                                            },
                                            modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        topBar = {
                            if (currentRoute != "match_detail/{fixtureId}") {
                                TopAppBar(
                                    title = {
                                        val title = navigationItems.find { it.route == currentRoute }?.title ?: "OMEGAPLUS"
                                        Text(title)
                                    },
                                    navigationIcon = {
                                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                            Icon(Icons.Default.Menu, contentDescription = "Open Navigation Menu")
                                        }
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                )
                            }
                        }
                    ) { innerPadding ->
                        NavHost(
                            navController = navController,
                            startDestination = Screen.Dashboard.route,
                            modifier = Modifier.padding(innerPadding)
                        ) {
                            composable(Screen.Dashboard.route) {
                                DashboardScreen(
                                    state = uiState,
                                    onFixtureClick = { fixtureId ->
                                        viewModel.selectFixture(fixtureId)
                                        navController.navigate("match_detail/$fixtureId")
                                    },
                                    onNavigate = { route ->
                                        navController.navigate(route) {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }
                            composable(Screen.CommandCentre.route) {
                                CommandCenterScreen(
                                    state = uiState,
                                    onExecuteCommand = { cmd -> viewModel.executeNaturalLanguageCommand(cmd) },
                                    onSaveBackendApiKey = { key -> viewModel.saveApiFootballKeyToBackend(key) },
                                    onTestBackendApiKey = { viewModel.testApiFootballConnection() },
                                    onDismissConfigPanel = { viewModel.dismissCommandCentreConfigPanel() }
                                )
                            }
                            composable(Screen.Fixtures.route) {
                                FixturesScreen(
                                    state = uiState,
                                    onSearchQueryChanged = { viewModel.setSearchQuery(it) },
                                    onCompetitionSelected = { viewModel.setCompetitionFilter(it) },
                                    onFixtureClick = { fixtureId ->
                                        viewModel.selectFixture(fixtureId)
                                        navController.navigate("match_detail/$fixtureId")
                                    }
                                )
                            }
                            composable(Screen.Predictions.route) {
                                PredictionCentreScreen(
                                    state = uiState,
                                    onMarketFilterSelected = { viewModel.setMarketFilter(it) },
                                    onFixtureClick = { fixtureId ->
                                        viewModel.selectFixture(fixtureId)
                                        navController.navigate("match_detail/$fixtureId")
                                    },
                                    onToggleSelection = { fixture, pred ->
                                        viewModel.togglePredictionSelection(fixture, pred)
                                    },
                                    onGenerateBackendPredictions = { fixture ->
                                        viewModel.generateBackendPredictions(fixture)
                                    }
                                )
                            }
                            composable(Screen.Calendar.route) {
                                CalendarScreen(
                                    state = uiState,
                                    onDateSelected = { viewModel.setDateFilter(it) },
                                    onFixtureClick = { fixtureId ->
                                        viewModel.selectFixture(fixtureId)
                                        navController.navigate("match_detail/$fixtureId")
                                    }
                                )
                            }
                            composable(Screen.HistoryVault.route) {
                                val historicalPredictions by viewModel.historicalPredictions.collectAsState()
                                LaunchedEffect(Unit) {
                                    viewModel.refreshBackendPredictionHistory()
                                }
                                HistoryVaultScreen(
                                    state = uiState,
                                    historicalPredictions = historicalPredictions,
                                    onRefreshBackendHistory = { viewModel.refreshBackendPredictionHistory() }
                                )
                            }
                            composable(Screen.BookingCentre.route) {
                                BookingCentreScreen(
                                    state = uiState,
                                    onGenerateBookingCode = { viewModel.generateSportyBetBookingCode() },
                                    onRefreshSportyBetStatus = { viewModel.refreshSportyBetStatus() },
                                    onValidateSelections = { viewModel.validateSportyBetSelections() },
                                    onVerifyBookingCode = { code -> viewModel.verifySportyBetBookingCode(code) },
                                    onSelectAll = { viewModel.selectAllPredictions() },
                                    onClearBasket = { viewModel.clearSelectionBasket() },
                                    onRemoveSelection = { fixture, pred ->
                                        viewModel.togglePredictionSelection(fixture, pred)
                                    }
                                )
                            }
                            composable(Screen.Analytics.route) {
                                val historicalPredictions by viewModel.historicalPredictions.collectAsState()
                                AnalyticsScreen(
                                    state = uiState,
                                    historicalPredictions = historicalPredictions
                                )
                            }
                            composable(Screen.Models.route) {
                                val modelVersions by viewModel.modelVersions.collectAsState()
                                val trainingJobs by viewModel.trainingJobs.collectAsState()
                                ModelIntelligenceScreen(
                                    state = uiState,
                                    modelVersions = modelVersions,
                                    trainingJobs = trainingJobs,
                                    onRetrainModel = { modelId -> viewModel.triggerModelRetraining(modelId) },
                                    onTriggerRemoteTraining = { name -> viewModel.triggerRemoteTraining(name) }
                                )
                            }
                            composable(Screen.CompetitionDiscovery.route) {
                                val competitions by viewModel.competitions.collectAsState()
                                CompetitionDiscoveryScreen(
                                    state = uiState,
                                    competitions = competitions,
                                    onDiscoverLeagues = { viewModel.discoverApiFootballLeagues(it) },
                                    onToggleCompetition = { id, enabled -> viewModel.toggleCompetitionSync(id, enabled) },
                                    onSyncEnabled = { viewModel.syncEnabledCompetitions() },
                                    onNavigateToConfig = { navController.navigate(Screen.ApiFootballConfig.route) }
                                )
                            }
                            composable(Screen.HistoricalImport.route) {
                                val historicalMatches by viewModel.historicalMatches.collectAsState()
                                HistoricalImportScreen(
                                    state = uiState,
                                    recentMatches = historicalMatches,
                                    onImportUri = { viewModel.importHistoricalUri(it) },
                                    onFetchFootballDataOpenCsv = { div, season -> viewModel.fetchFootballDataOpenCsv(div, season) }
                                )
                            }
                            composable(Screen.Admin.route) {
                                val providerStates by viewModel.providerStates.collectAsState()
                                val trainingJobs by viewModel.trainingJobs.collectAsState()
                                AdminConsoleScreen(
                                    state = uiState,
                                    providerStates = providerStates,
                                    trainingJobs = trainingJobs,
                                    onTestProvider = { providerName -> viewModel.testProviderConnection(providerName) },
                                    onToggleProviderPause = { name, paused -> viewModel.setProviderPaused(name, paused) },
                                    onSyncNow = { viewModel.syncEnabledCompetitions() },
                                    onRunSettlement = { viewModel.runSettlementPass() },
                                    onRunDatasetValidation = { viewModel.runDatasetValidation() },
                                    onStartEligibleTraining = { viewModel.triggerModelRetraining("Omega-Hybrid-Elo-DC") },
                                    onRefreshBackendOverview = { viewModel.refreshBackendAdminOverview() },
                                    onRunBackendJob = { job -> viewModel.runBackendAdminJob(job) },
                                    onRefreshSportyBetStatus = { viewModel.refreshSportyBetStatus() }
                                )
                            }
                            composable(Screen.ApiFootballConfig.route) {
                                ApiFootballConfigScreen(
                                    state = uiState,
                                    onSaveApiKeyToBackend = { viewModel.saveApiFootballKeyToBackend(it) },
                                    onRemoveBackendApiKey = { viewModel.removeBackendApiFootballKey() },
                                    onTestConnection = { viewModel.testApiFootballConnection() },
                                    onSaveBackendProxy = { url, token -> viewModel.saveBackendProxyConfig(url, token) },
                                    onTestBackendHealth = { viewModel.testBackendHealth() },
                                    onMigrateLegacyLocalKey = { viewModel.migrateLegacyLocalKeyToBackend() },
                                    onRemoveLegacyLocalKey = { viewModel.removeLegacyLocalApiKey() }
                                )
                            }
                            composable(Screen.Settings.route) {
                                SettingsScreen(
                                    state = uiState,
                                    onNavigate = { route ->
                                        navController.navigate(route) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onNotificationsChanged = { viewModel.setNotificationsEnabled(it) },
                                    onAutoSyncChanged = { viewModel.setAutoSyncEnabled(it) }
                                )
                            }
                            composable(
                                route = "match_detail/{fixtureId}",
                                arguments = listOf(navArgument("fixtureId") { type = NavType.StringType })
                            ) {
                                MatchDetailScreen(
                                    state = uiState,
                                    onBack = { navController.popBackStack() },
                                    onToggleSelection = { fixture, pred ->
                                        viewModel.togglePredictionSelection(fixture, pred)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
