package com.example.data.room

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "fixtures",
    indices = [
        Index(value = ["dateString"]),
        Index(value = ["competition"]),
        Index(value = ["providerSource", "providerFixtureId"])
    ]
)
data class FixtureEntity(
    @PrimaryKey val id: String,
    val competition: String,
    val homeTeamName: String,
    val awayTeamName: String,
    val kickoffTime: String,
    val dateString: String,
    val status: String,
    val venue: String,
    val xGHome: Double,
    val xGAway: Double,
    val providerSource: String = "seed",
    val providerFixtureId: String = "",
    val season: String = "",
    val country: String = "",
    val scoreHome: Int? = null,
    val scoreAway: Int? = null,
    val htScoreHome: Int? = null,
    val htScoreAway: Int? = null,
    val retrievedTimestamp: String = "",
    val isLiveData: Boolean = false
)

@Entity(
    tableName = "predictions",
    indices = [
        Index(value = ["fixtureId"]),
        Index(value = ["settlementStatus"]),
        Index(value = ["marketName"])
    ]
)
data class PredictionEntity(
    @PrimaryKey val id: String,
    val fixtureId: String,
    val marketName: String,
    val selection: String,
    val probability: Double,
    val oddsDecimal: Double,
    val modelName: String,
    val confidence: String,
    val status: String,
    val competition: String = "",
    val homeTeam: String = "",
    val awayTeam: String = "",
    val matchDate: String = "",
    val modelVersion: String = "v1.0",
    val sourceProvenance: String = "Poisson-DixonColes Engine",
    val creationTimestamp: String = "",
    val actualOutcome: String? = null,
    val settlementStatus: String = "PENDING",
    val trainingEligibility: Boolean = true
)

@Entity(tableName = "commands")
data class CommandEntity(
    @PrimaryKey val id: String,
    val commandText: String,
    val parsedIntent: String,
    val timestamp: String,
    val status: String,
    val resultsCount: Int,
    val summary: String
)

@Entity(tableName = "bookings")
data class BookingEntity(
    @PrimaryKey val id: String,
    val code: String,
    val bookmaker: String,
    val selectionsCount: Int,
    val combinedOdds: Double,
    val timestamp: String,
    val status: String
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val timestamp: String,
    val category: String,
    val action: String,
    val operator: String,
    val status: String
)

@Entity(
    tableName = "competitions",
    indices = [
        Index(value = ["country"]),
        Index(value = ["canonicalKey"]),
        Index(value = ["providerName", "providerLeagueId"])
    ]
)
data class CompetitionEntity(
    @PrimaryKey val id: String,
    val providerName: String,
    val providerLeagueId: String,
    val canonicalKey: String,
    val name: String,
    val country: String,
    val type: String,
    val season: String,
    val logoUrl: String = "",
    val syncEnabled: Boolean = false,
    val isWomen: Boolean = false,
    val isYouth: Boolean = false,
    val lastSyncedTimestamp: String = ""
)

@Entity(
    tableName = "historical_matches",
    indices = [
        Index(value = ["matchDate"]),
        Index(value = ["competition"]),
        Index(value = ["chronologyStatus"]),
        Index(value = ["source", "sourceRecordId"], unique = true)
    ]
)
data class HistoricalMatchEntity(
    @PrimaryKey val id: String,
    val source: String,
    val sourceRecordId: String,
    val competition: String,
    val country: String = "",
    val season: String,
    val homeTeam: String,
    val awayTeam: String,
    val matchDate: String,
    val kickoffTime: String? = null,
    val halfTimeHome: Int? = null,
    val halfTimeAway: Int? = null,
    val fullTimeHome: Int,
    val fullTimeAway: Int,
    val cornersHome: Int? = null,
    val cornersAway: Int? = null,
    val yellowCardsHome: Int? = null,
    val yellowCardsAway: Int? = null,
    val redCardsHome: Int? = null,
    val redCardsAway: Int? = null,
    val sourceTimestamp: String? = null,
    val importTimestamp: String,
    val dataQualityStatus: String,
    val chronologyStatus: String
)

@Entity(tableName = "provider_states")
data class ProviderStateEntity(
    @PrimaryKey val providerName: String,
    val status: String,
    val lastSuccessTimestamp: String = "",
    val lastError: String = "",
    val requestCount: Int = 0,
    val rateLimitRemaining: Int? = null,
    val rateLimitLimit: Int? = null,
    val subscriptionPlan: String = "",
    val competitionsCount: Int = 0,
    val fixturesCount: Int = 0,
    val isPaused: Boolean = false
)

@Entity(tableName = "model_versions")
data class ModelVersionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val family: String,
    val version: String,
    val marketsSupported: String,
    val logLoss: Double?,
    val brierScore: Double?,
    val accuracy: Double?,
    val calibrationError: Double?,
    val datasetSize: Int,
    val eligibleTrainingRecords: Int,
    val status: String,
    val trainedAt: String,
    val source: String,
    val isChampion: Boolean
)

@Entity(tableName = "training_jobs")
data class TrainingJobEntity(
    @PrimaryKey val id: String,
    val modelName: String,
    val status: String,
    val startedAt: String,
    val finishedAt: String? = null,
    val datasetVersion: String = "",
    val sampleCount: Int = 0,
    val brierScore: Double? = null,
    val logLoss: Double? = null,
    val notes: String = ""
)


@Entity(
    tableName = "selection_basket",
    indices = [Index(value = ["fixtureId", "marketName", "selection"], unique = true)]
)
data class SelectionBasketEntity(
    @PrimaryKey val id: String,
    val fixtureId: String,
    val competition: String,
    val homeTeamId: String,
    val homeTeamName: String,
    val homeTeamShortName: String,
    val homeTeamLogoUrl: String,
    val homeTeamLeaguePosition: Int,
    val homeTeamFormCsv: String,
    val awayTeamId: String,
    val awayTeamName: String,
    val awayTeamShortName: String,
    val awayTeamLogoUrl: String,
    val awayTeamLeaguePosition: Int,
    val awayTeamFormCsv: String,
    val kickoffTime: String,
    val dateString: String,
    val fixtureStatus: String,
    val scoreHome: Int?,
    val scoreAway: Int?,
    val venue: String,
    val xGHome: Double,
    val xGAway: Double,
    val isLiveData: Boolean,
    val providerSource: String,
    val marketName: String,
    val selection: String,
    val probability: Double,
    val oddsDecimal: Double,
    val modelName: String,
    val confidence: String,
    val predictionStatus: String,
    val settledResult: String?,
    val selectedAt: String
)
