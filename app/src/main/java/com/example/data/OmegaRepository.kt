package com.example.data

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

    val initialFixtures = listOf(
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
            predictions = listOf(
                MarketPrediction("1X2", "Home Win", 0.48, 2.10, "XGBoost-Ensemble-v3", "High"),
                MarketPrediction("Over/Under 2.5", "Over 2.5 Goals", 0.62, 1.75, "Poisson-DixonColes", "High"),
                MarketPrediction("Both Teams To Score", "BTTS Yes", 0.65, 1.62, "Bayesian-Hierarchical", "High"),
                MarketPrediction("Correct Score", "2-1", 0.18, 8.50, "MonteCarlo-ScoreMatrix", "Medium"),
                MarketPrediction("Corners O/U", "Over 9.5 Corners", 0.58, 1.88, "Corner-Poisson-v2", "Medium")
            )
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
            predictions = listOf(
                MarketPrediction("1X2", "Home Win", 0.52, 1.95, "XGBoost-Ensemble-v3", "High"),
                MarketPrediction("Over/Under 2.5", "Over 2.5 Goals", 0.74, 1.55, "Poisson-DixonColes", "High"),
                MarketPrediction("Both Teams To Score", "BTTS Yes", 0.72, 1.50, "Bayesian-Hierarchical", "High"),
                MarketPrediction("Asian Handicap", "Real Madrid -0.75", 0.53, 2.02, "Handicap-Engine-v2", "Medium")
            )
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
            predictions = listOf(
                MarketPrediction("1X2", "Home Win", 0.61, 1.65, "XGBoost-Ensemble-v3", "High"),
                MarketPrediction("Over/Under 2.5", "Over 2.5 Goals", 0.59, 1.80, "Poisson-DixonColes", "High"),
                MarketPrediction("Both Teams To Score", "BTTS Yes", 0.54, 1.85, "Bayesian-Hierarchical", "Medium")
            )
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
            predictions = listOf(
                MarketPrediction("1X2", "Draw", 0.38, 3.30, "Poisson-DixonColes", "Medium"),
                MarketPrediction("Over/Under 2.5", "Under 2.5 Goals", 0.58, 1.78, "XGBoost-Ensemble-v3", "High"),
                MarketPrediction("Both Teams To Score", "BTTS No", 0.52, 1.90, "Bayesian-Hierarchical", "Medium")
            )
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
            predictions = listOf(
                MarketPrediction("1X2", "Home Win", 0.64, 1.58, "XGBoost-Ensemble-v3", "High"),
                MarketPrediction("Over/Under 2.5", "Under 2.5 Goals", 0.60, 1.70, "Poisson-DixonColes", "High"),
                MarketPrediction("Both Teams To Score", "BTTS No", 0.59, 1.75, "Bayesian-Hierarchical", "High")
            )
        )
    )

    val initialCommands = listOf(
        CommandExecution("cmd-1", "Analyse 10 Over 2.5 games from today and tomorrow", "Multi-market Over 2.5 analysis", "2026-12-29 02:10", "Completed", 3, "Successfully analysed 3 fixtures for Over 2.5 value."),
        CommandExecution("cmd-2", "Find strong home wins in Premier League", "1X2 Home win filter", "2026-12-28 18:45", "Completed", 1, "Identified Arsenal vs Man City home probability.")
    )

    val initialBookings = listOf(
        BookingCodeRecord("bk-1", "SPRT-OMEGA-9841X", "SportyBet Authorised", 3, 5.82, "2026-12-29 02:25", "Verified Valid")
    )

    val models = listOf(
        ModelInfo("m-1", "XGBoost-Ensemble-v3", "Machine Learning", "1X2, Over/Under, BTTS", 0.324, 0.185, 0.684, "Production"),
        ModelInfo("m-2", "Poisson-DixonColes", "Statistical", "Goals, Correct Score", 0.342, 0.192, 0.651, "Production"),
        ModelInfo("m-3", "Bayesian-Hierarchical", "Bayesian", "BTTS, Team Totals", 0.338, 0.189, 0.662, "Production"),
        ModelInfo("m-4", "Corner-Poisson-v2", "Statistical", "Corners Markets", 0.412, 0.224, 0.612, "Production"),
        ModelInfo("m-5", "DeepTransformer-MatchNet", "Deep Learning", "1X2, Multi-Market", 0.355, 0.198, 0.670, "Challenger")
    )

    val providers = listOf(
        ProviderInfo("Football-Data.co.uk", "Connected", "2 mins ago", 120, 99),
        ProviderInfo("API-Football v3", "Connected", "Just now", 85, 100),
        ProviderInfo("Open-Matchday Engine", "Connected", "5 mins ago", 210, 96),
        ProviderInfo("Opta Sports Feeds", "Degraded", "14 mins ago", 450, 92)
    )

    val auditLogs = listOf(
        AuditLogEntry("log-1", "2026-12-29 02:30", "Model Promotion", "Promoted XGBoost-Ensemble-v3 to Champion", "admin_system", "Success"),
        AuditLogEntry("log-2", "2026-12-29 01:15", "Data Ingestion", "Ingested 142 historical matches for Premier League", "worker_scheduler", "Success"),
        AuditLogEntry("log-3", "2026-12-28 23:45", "Settlement", "Settled 18 matches across Serie A & La Liga", "worker_settlement", "Success")
    )
}
