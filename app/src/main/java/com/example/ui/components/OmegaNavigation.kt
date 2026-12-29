package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.graphics.vector.ImageVector

sealed class Screen(val route: String, val title: String, val icon: ImageVector) {
    object Dashboard : Screen("dashboard", "Dashboard", Icons.Default.Dashboard)
    object CommandCentre : Screen("command_centre", "Commands", Icons.Default.Terminal)
    object Fixtures : Screen("fixtures", "Fixtures", Icons.Default.Schedule)
    object Predictions : Screen("predictions", "Predictions", Icons.Default.SportsSoccer)
    object Calendar : Screen("calendar", "Calendar", Icons.Default.CalendarMonth)
    object HistoryVault : Screen("history_vault", "History", Icons.Default.History)
    object BookingCentre : Screen("booking_centre", "Booking", Icons.Default.Bookmark)
    object Analytics : Screen("analytics", "Analytics", Icons.Default.Analytics)
    object Models : Screen("models", "Models", Icons.Default.Psychology)
    object Admin : Screen("admin", "Admin", Icons.Default.Security)
    object Settings : Screen("settings", "Settings", Icons.Default.Settings)
}
