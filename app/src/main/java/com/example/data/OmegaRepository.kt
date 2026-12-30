package com.example.data

import com.example.intelligence.OmegaPredictionEngine

object OmegaRepository {

    val competitions = listOf(
        "Premier League",
        "UEFA Champions League",
        "La Liga",
        "Serie A",
        "Bundesliga",
        "CAF Champions League"
    )

    val teams = listOf(
        Team("t1", "Arsenal", "ARS", leaguePosition = 1, form = listOf("W", "W", "D", "W", "W")),
        Team("t2", "Manchester City", "MCI", leaguePosition = 2, form = listOf("W", "L", "W", "W", "D")),
        Team("t3", "Real Madrid", "RMA", leaguePosition = 1, form = listOf("W", "W", "W", "D", "W")),
        Team("t4", "Barcelona", "FCB", leaguePosition = 2, form = listOf("W", "D", "W", "W", "L")),
        Team("t5", "Bayern Munich", "BAY", leaguePosition = 1, form = listOf("W", "W", "W", "W", "W")),
        Team("t6", "Borussia Dortmund", "BVB", leaguePosition = 4, form = listOf("L", "W", "D", "W", "W")),
        Team("t7", "Inter Milan", "INT", leaguePosition = 1, form = listOf("W", "W", "D", "W", "W")),
        Team("t8", "AC Milan", "ACM", leaguePosition = 3, form = listOf("D", "W", "L", "W", "W")),
        Team("t9", "Al Ahly", "AHL", leaguePosition = 1, form = listOf("W", "W", "W", "D", "W")),
        Team("t10", "Wydad AC", "WAC", leaguePosition = 2, form = listOf("W", "D", "W", "L", "W"))
    )

    val initialFixtures: List<Fixture> by lazy {
        listOf(
            Fixture(
                id = "fx-101",
                competition = "Premier League",
                homeTeam = teams[0],
                awayTeam = teams[1],
                kickoffTime = "Today, 17:30 WAT",
                dateString = "2026-12-29",
                status = FixtureStatus.UPCOMING,
                venue = "Emirates Stadium, London",
                xGHome = 1.78,
                xGAway = 1.65,
                predictions = OmegaPredictionEngine.generatePredictions(1.78, 1.65, teams[0].form, teams[1].form)
            ),
            Fixture(
                id = "fx-102",
                competition = "UEFA Champions League",
                homeTeam = teams[2],
                awayTeam = teams[4],
                kickoffTime = "Tomorrow, 20:00 WAT",
                dateString = "2026-12-30",
                status = FixtureStatus.UPCOMING,
                venue = "Santiago Bernabéu, Madrid",
                xGHome = 2.10,
                xGAway = 1.85,
                predictions = OmegaPredictionEngine.generatePredictions(2.10, 1.85, teams[2].form, teams[4].form)
            ),
            Fixture(
                id = "fx-103",
                competition = "La Liga",
                homeTeam = teams[3],
                awayTeam = teams[5],
                kickoffTime = "Tomorrow, 21:00 WAT",
                dateString = "2026-12-30",
                status = FixtureStatus.UPCOMING,
                venue = "Estadi Olímpic Lluís Companys",
                xGHome = 1.95,
                xGAway = 1.30,
                predictions = OmegaPredictionEngine.generatePredictions(1.95, 1.30, teams[3].form, teams[5].form)
            ),
            Fixture(
                id = "fx-104",
                competition = "Serie A",
                homeTeam = teams[6],
                awayTeam = teams[7],
                kickoffTime = "In 2 days, 19:45 WAT",
                dateString = "2026-12-31",
                status = FixtureStatus.UPCOMING,
                venue = "San Siro, Milan",
                xGHome = 1.60,
                xGAway = 1.45,
                predictions = OmegaPredictionEngine.generatePredictions(1.60, 1.45, teams[6].form, teams[7].form)
            ),
            Fixture(
                id = "fx-105",
                competition = "CAF Champions League",
                homeTeam = teams[8],
                awayTeam = teams[9],
                kickoffTime = "In 3 days, 18:00 WAT",
                dateString = "2027-01-01",
                status = FixtureStatus.UPCOMING,
                venue = "Cairo International Stadium",
                xGHome = 1.65,
                xGAway = 0.95,
                predictions = OmegaPredictionEngine.generatePredictions(1.65, 0.95, teams[8].form, teams[9].form)
            )
        )
    }

    val initialCommands = listOf(
        CommandExecution("cmd-1", "Analyse 10 Over 2.5 games from today and tomorrow", "Multi-market Over 2.5 analysis", "2026-12-29 02:10", "Completed", 3, "Successfully analysed fixtures for Over 2.5 value using Poisson Dixon-Coles engine."),
        CommandExecution("cmd-2", "Find strong home wins in Premier League", "1X2 Home win filter", "2026-12-28 18:45", "Completed", 1, "Identified Arsenal vs Man City home probability.")
    )

    val initialBookings = listOf(
        BookingCodeRecord("bk-1", "SPRT-OMEGA-9841X", "Local Selection Sharing Format", 3, 5.82, "2026-12-29 02:25", "Ready for Slip Import")
    )

    val models = listOf(
        ModelInfo("m-1", "Poisson-DixonColes-v3.0", "Statistical Bivariate (On-Device)", "1X2, Over/Under, BTTS, Exact Score", 0.0, 0.0, 0.0, "Formula Active / Untrained"),
        ModelInfo("m-2", "Dynamic-Elo-v1.0", "Elo Rating (Backend + On-Device)", "1X2 Rating Baseline", 0.0, 0.0, 0.0, "Requires Historical Data"),
        ModelInfo("m-3", "XGBoost-Ensemble", "Machine Learning (Backend)", "1X2, Totals", 0.0, 0.0, 0.0, "Untrained (Backend Required)"),
        ModelInfo("m-4", "LightGBM / CatBoost", "Gradient Boosting (Backend)", "1X2, Totals", 0.0, 0.0, 0.0, "Untrained (Backend Required)"),
        ModelInfo("m-5", "Bayesian-Hierarchical / HMM / MC", "Probabilistic (Backend)", "Multi-Market", 0.0, 0.0, 0.0, "Untrained (Backend Required)")
    )

    val providers = listOf(
        ProviderInfo("API-Football v3 (Backend Vault)", "Requires Backend Key", "Never", 0, 0),
        ProviderInfo("Football-Data.co.uk", "Manual CSV Import Only", "Never", 0, 0),
        ProviderInfo("On-Device Poisson Engine", "Local Math Only", "On-Demand", 0, 0),
        ProviderInfo("Cloud Run ML Backend", "Not Configured", "Never", 0, 0)
    )

    val auditLogs = listOf(
        AuditLogEntry("log-init", "Startup", "System", "OMEGAPLUS initialized with zero live provider syncs. Configure Cloud Run backend & API-Football key to activate live intelligence.", "system", "Info")
    )
}
