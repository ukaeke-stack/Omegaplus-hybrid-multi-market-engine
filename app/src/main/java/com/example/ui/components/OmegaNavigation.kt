package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(val route: String, val title: String, val group: String, val icon: ImageVector) {
    object Dashboard : Screen("dashboard", "Dashboard", "Overview", Icons.Default.Dashboard)
    object CommandCentre : Screen("command_centre", "Command Centre", "Overview", Icons.Default.Terminal)
    object Fixtures : Screen("fixtures", "Fixtures", "Overview", Icons.Default.Schedule)

    object Predictions : Screen("predictions", "Prediction Centre", "Intelligence", Icons.Default.SportsSoccer)
    object Calendar : Screen("calendar", "Analysis Calendar", "Intelligence", Icons.Default.CalendarMonth)
    object HistoryVault : Screen("history_vault", "History Vault", "Intelligence", Icons.Default.History)
    object BookingCentre : Screen("booking_centre", "Selection Basket", "Intelligence", Icons.Default.Bookmark)

    object Analytics : Screen("analytics", "Performance Analytics", "Analytics & Models", Icons.Default.Analytics)
    object Models : Screen("models", "Model Laboratory", "Analytics & Models", Icons.Default.Psychology)

    object CompetitionDiscovery : Screen("competitions", "Competition Registry", "Data Infrastructure", Icons.Default.Public)
    object HistoricalImport : Screen("historical_import", "Historical Data Import", "Data Infrastructure", Icons.Default.CloudDownload)

    object Admin : Screen("admin", "Admin Console", "Administration", Icons.Default.Security)
    object ApiFootballConfig : Screen("api_football_config", "API-Football Key", "Administration", Icons.Default.Key)
    object Settings : Screen("settings", "Settings", "Administration", Icons.Default.Settings)
}
