package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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

class MainActivity : ComponentActivity() {
    private val viewModel: OmegaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                val navController = rememberNavController()
                val uiState by viewModel.uiState.collectAsState()
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = navBackStackEntry?.destination?.route

                val items = listOf(
                    Screen.Dashboard,
                    Screen.CommandCentre,
                    Screen.Fixtures,
                    Screen.Predictions,
                    Screen.Calendar,
                    Screen.BookingCentre,
                    Screen.Analytics,
                    Screen.Models,
                    Screen.Admin,
                    Screen.Settings
                )

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        if (currentRoute != "match_detail/{fixtureId}") {
                            NavigationBar {
                                items.forEach { screen ->
                                    NavigationBarItem(
                                        icon = { Icon(screen.icon, contentDescription = screen.title) },
                                        label = { Text(screen.title, fontSize = 9.sp) },
                                        selected = currentRoute == screen.route,
                                        onClick = {
                                            if (currentRoute != screen.route) {
                                                navController.navigate(screen.route) {
                                                    popUpTo(navController.graph.startDestinationId) { saveState = true }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                        }
                                    )
                                }
                            }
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
                                onNavigate = { route -> navController.navigate(route) }
                            )
                        }
                        composable(Screen.CommandCentre.route) {
                            CommandCenterScreen(
                                state = uiState,
                                onExecuteCommand = { cmd -> viewModel.executeNaturalLanguageCommand(cmd) }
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
                        composable(Screen.BookingCentre.route) {
                            BookingCentreScreen(
                                state = uiState,
                                onGenerateBookingCode = { viewModel.generateSportyBetBookingCode() }
                            )
                        }
                        composable(Screen.Analytics.route) {
                            AnalyticsScreen(state = uiState)
                        }
                        composable(Screen.Models.route) {
                            ModelIntelligenceScreen(
                                state = uiState,
                                onRetrainModel = { modelId -> viewModel.triggerModelRetraining(modelId) }
                            )
                        }
                        composable(Screen.Admin.route) {
                            AdminConsoleScreen(
                                state = uiState,
                                onTestProvider = { providerName -> viewModel.testProviderConnection(providerName) }
                            )
                        }
                        composable(Screen.Settings.route) {
                            SettingsScreen()
                        }
                        composable(
                            route = "match_detail/{fixtureId}",
                            arguments = listOf(navArgument("fixtureId") { type = NavType.StringType })
                        ) {
                            MatchDetailScreen(
                                state = uiState,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }
}
