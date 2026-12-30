package com.example.data

data class Team(
    val id: String,
    val name: String,
    val shortName: String,
    val logoUrl: String = "",
    val leaguePosition: Int,
    val form: List<String>
)

data class Fixture(
    val id: String,
    val competition: String,
    val homeTeam: Team,
    val awayTeam: Team,
    val kickoffTime: String,
    val dateString: String = "2026-12-29",
    val status: FixtureStatus,
    val scoreHome: Int? = null,
    val scoreAway: Int? = null,
    val venue: String,
    val predictions: List<MarketPrediction> = emptyList(),
    val xGHome: Double = 1.45,
    val xGAway: Double = 1.12,
    val isLiveData: Boolean = false,
    val providerSource: String = "Reference Seed"
)

enum class FixtureStatus {
    UPCOMING, LIVE, FINISHED
}

data class MarketPrediction(
    val marketName: String,
    val selection: String,
    val probability: Double,
    val oddsDecimal: Double,
    val modelName: String,
    val confidence: String,
    val status: PredictionStatus = PredictionStatus.PENDING,
    val settledResult: String? = null
)

enum class PredictionStatus {
    PENDING, WON, LOST, VOID
}

data class CommandExecution(
    val id: String,
    val commandText: String,
    val parsedIntent: String,
    val timestamp: String,
    val status: String,
    val resultsCount: Int,
    val summary: String
)

data class BookingCodeRecord(
    val id: String,
    val code: String,
    val bookmaker: String,
    val selectionsCount: Int,
    val combinedOdds: Double,
    val timestamp: String,
    val status: String
)

data class ModelInfo(
    val id: String,
    val name: String,
    val family: String,
    val marketSupported: String,
    val logLoss: Double,
    val brierScore: Double,
    val winRate: Double,
    val status: String
)

data class ProviderInfo(
    val name: String,
    val status: String,
    val lastSuccess: String,
    val latencyMs: Int,
    val coveragePercentage: Int
)

data class AuditLogEntry(
    val id: String,
    val timestamp: String,
    val category: String,
    val action: String,
    val operator: String,
    val status: String
)
