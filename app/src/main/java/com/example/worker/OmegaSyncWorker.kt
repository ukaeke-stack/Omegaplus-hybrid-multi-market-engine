package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.room.AuditLogEntity
import com.example.data.room.OmegaDatabase
import com.example.data.room.ProviderStateEntity
import com.example.intelligence.MatchResultInput
import com.example.intelligence.SettlementEngine
import com.example.network.ApiFootballClient
import com.example.network.FootballDataCsvParser
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OmegaSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val isSuccess = performSynchronization(applicationContext)
        return if (isSuccess) Result.success() else Result.retry()
    }

    companion object {
        const val WORK_NAME_FIXTURE_SYNC = "OmegaFixtureSyncPeriodicWork"
        const val WORK_NAME_SETTLEMENT = "OmegaSettlementPeriodicWork"
        const val WORK_NAME_MODEL_CHECK = "OmegaModelEligibilityPeriodicWork"
        const val PROVIDER_API_FOOTBALL = "API-Football v3"

        suspend fun performSynchronization(context: Context): Boolean = withContext(Dispatchers.IO) {
            val database = OmegaDatabase.getDatabase(context)
            val dao = database.omegaDao()
            val credentialStore = SecureCredentialStore(context)
            val nowMillis = System.currentTimeMillis()
            val nowFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))

            try {
                val existingState = dao.getProviderState(PROVIDER_API_FOOTBALL)
                // A provider pause must never disable independent no-key public feeds.
                // It only suppresses optional per-competition provider requests below.
                val providerPaused = existingState?.isPaused == true
                if (providerPaused) {
                    dao.insertAuditLog(
                        AuditLogEntity(
                            id = "sync-paused-$nowMillis",
                            timestamp = nowFormatted,
                            category = "WorkManager Sync",
                            action = "API-Football provider is paused; independent public fixture feeds will still be synchronized.",
                            operator = "workmanager_scheduler",
                            status = "Public Sources Active"
                        )
                    )
                }

                val proxyUrl = credentialStore.getBackendProxyUrl()
                val proxyToken = credentialStore.getBackendAuthToken()
                val hasProxy = !proxyUrl.isNullOrBlank() && proxyUrl.startsWith("https://", ignoreCase = true)

                if (!hasProxy) {
                    dao.upsertProviderState(
                        ProviderStateEntity(
                            providerName = PROVIDER_API_FOOTBALL,
                            status = "Not Configured",
                            lastSuccessTimestamp = existingState?.lastSuccessTimestamp.orEmpty(),
                            lastError = "Central public fixture service is not reachable.",
                            requestCount = existingState?.requestCount ?: 0,
                            rateLimitRemaining = null,
                            rateLimitLimit = null,
                            subscriptionPlan = existingState?.subscriptionPlan.orEmpty(),
                            competitionsCount = dao.getCompetitionCount(),
                            fixturesCount = dao.getLiveFixtureCount(),
                            isPaused = false
                        )
                    )
                    dao.insertAuditLog(
                        AuditLogEntity(
                            id = "sync-unconf-$nowMillis",
                            timestamp = nowFormatted,
                            category = "WorkManager Sync",
                            action = "Background sync skipped because the central fixture service URL is unavailable.",
                            operator = "workmanager_scheduler",
                            status = "Skipped"
                        )
                    )
                    return@withContext true
                }

                val enabledCompetitions = dao.getEnabledCompetitionsOnce()
                val client = ApiFootballClient()

                var syncedFixtures = 0
                var finishedFound = 0
                var conflictsDetected = 0
                var requestsMade = 0
                var latestRemaining: Int? = existingState?.rateLimitRemaining
                var latestLimit: Int? = existingState?.rateLimitLimit
                val errors = mutableListOf<String>()

                // Always fetch the global no-key public feed independently of competition filters.
                val globalFeedResult = client.fetchFixtures(
                    apiKey = null,
                    proxyBaseUrl = proxyUrl,
                    proxyBearerToken = proxyToken
                )
                requestsMade++
                val globalParsedCount = globalFeedResult.items.size
                if (!globalFeedResult.isSuccess) {
                    errors.add(globalFeedResult.errorMessage ?: "Public fixture sources are unavailable.")
                } else if (globalParsedCount == 0) {
                    // A 2xx response with no parseable fixtures must not be reported as a healthy sync.
                    errors.add("Public fixture endpoint succeeded but returned zero parseable fixtures.")
                } else {
                    for (fx in globalFeedResult.items) {
                        val existing = dao.getFixtureById(fx.id)
                        if (fx.scoreHome != null && fx.scoreAway != null &&
                            SettlementEngine.hasScoreConflict(
                                existing?.scoreHome, existing?.scoreAway, fx.scoreHome, fx.scoreAway
                            )
                        ) {
                            conflictsDetected++
                        }
                        if (fx.status == "FINISHED") finishedFound++
                    }
                    dao.insertFixtures(globalFeedResult.items)
                    syncedFixtures += globalParsedCount
                }

                // The global public feed already contains cross-competition fixtures. Avoid
                // issuing duplicate per-competition requests when it succeeded; this was
                // multiplying cold-start delays and leaving the manual refresh spinner active.
                val fallbackCompetitions = if (globalParsedCount > 0 || providerPaused) {
                    emptyList()
                } else {
                    enabledCompetitions.take(2)
                }
                for (comp in fallbackCompetitions) {
                    var currentPage = 1
                    var totalPages = 1
                    val maxPages = 3

                    while (currentPage <= totalPages && currentPage <= maxPages) {
                        val result = client.fetchFixtures(
                            apiKey = null,
                            leagueId = comp.providerLeagueId,
                            season = comp.season.ifBlank { "2025" },
                            page = currentPage,
                            proxyBaseUrl = proxyUrl,
                            proxyBearerToken = proxyToken
                        )
                        requestsMade++
                        if (result.rateLimitRemaining != null) latestRemaining = result.rateLimitRemaining
                        if (result.rateLimitLimit != null) latestLimit = result.rateLimitLimit

                        if (!result.isSuccess) {
                            val redacted = SecureCredentialStore.redactSecrets(
                                result.errorMessage ?: "error",
                                proxyToken
                            )
                            errors.add("${comp.name}: $redacted")
                            break
                        }

                        totalPages = result.totalPages
                        for (fx in result.items) {
                            val existing = dao.getFixtureById(fx.id)
                            if (fx.scoreHome != null && fx.scoreAway != null &&
                                SettlementEngine.hasScoreConflict(
                                    existing?.scoreHome, existing?.scoreAway, fx.scoreHome, fx.scoreAway
                                )
                            ) {
                                conflictsDetected++
                            }
                            if (fx.status == "FINISHED") finishedFound++
                        }

                        if (result.items.isNotEmpty()) {
                            dao.insertFixtures(result.items)
                            syncedFixtures += result.items.size
                        }
                        currentPage++
                    }
                    dao.updateCompetitionLastSynced(comp.id, nowFormatted)
                }

                // Verify persistence independently from the parser count. Room is the
                // source observed by the Android UI, so a mismatch must be visible in diagnostics.
                val roomLiveFixtureCount = dao.getLiveFixtureCount()
                val roomTotalFixtureCount = dao.getFixtureCount()
                if (globalParsedCount > 0 && roomLiveFixtureCount == 0) {
                    errors.add("Parser accepted $globalParsedCount fixtures but Room contains zero live-data fixtures.")
                }

                // Trigger settlement pass on finished fixtures
                val settlementReport = performSettlementPass(context)

                val newStatus = when {
                    errors.isNotEmpty() && syncedFixtures == 0 -> "Error"
                    errors.isNotEmpty() -> "Degraded"
                    (providerPaused || enabledCompetitions.isEmpty()) && syncedFixtures > 0 -> "Connected (Public Sources)"
                    (providerPaused || enabledCompetitions.isEmpty()) -> "Ready (No public fixtures available)"
                    else -> "Connected"
                }
                val lastSuccess = if (errors.isEmpty() || syncedFixtures > 0) nowFormatted
                else existingState?.lastSuccessTimestamp.orEmpty()

                dao.upsertProviderState(
                    ProviderStateEntity(
                        providerName = PROVIDER_API_FOOTBALL,
                        status = newStatus,
                        lastSuccessTimestamp = lastSuccess,
                        lastError = if (errors.isEmpty()) "" else errors.joinToString("; "),
                        requestCount = (existingState?.requestCount ?: 0) + requestsMade,
                        rateLimitRemaining = latestRemaining,
                        rateLimitLimit = latestLimit,
                        subscriptionPlan = existingState?.subscriptionPlan.orEmpty(),
                        competitionsCount = dao.getCompetitionCount(),
                        fixturesCount = dao.getLiveFixtureCount(),
                        isPaused = false
                    )
                )

                dao.insertAuditLog(
                    AuditLogEntity(
                        id = "sync-$nowMillis",
                        timestamp = nowFormatted,
                        category = "WorkManager Autonomous Sync",
                        action = "Global feed: $globalParsedCount parsed; fixtures upserted this run: $syncedFixtures; Room totals: $roomLiveFixtureCount live-data / $roomTotalFixtureCount overall; enabled competitions: ${if (providerPaused) 0 else enabledCompetitions.size}; finished: $finishedFound; score conflicts: $conflictsDetected; settled: ${settlementReport.settledCount}.",
                        operator = "workmanager_scheduler",
                        status = if (errors.isEmpty()) "Success" else "Warning"
                    )
                )
                errors.isEmpty() || syncedFixtures > 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val safeMessage = SecureCredentialStore.redactSecrets(
                    e.localizedMessage ?: "Unknown error",
                    credentialStore.getBackendAuthToken()
                )
                try {
                    dao.insertAuditLog(
                        AuditLogEntity(
                            id = "sync-err-$nowMillis",
                            timestamp = nowFormatted,
                            category = "WorkManager Sync Failure",
                            action = "Sync failed: $safeMessage",
                            operator = "workmanager_scheduler",
                            status = "Retry"
                        )
                    )
                } catch (_: Exception) { }
                false
            }
        }

        suspend fun performSettlementPass(context: Context) = withContext(Dispatchers.IO) {
            val dao = OmegaDatabase.getDatabase(context).omegaDao()
            val finishedFixtures = dao.getFinishedFixturesOnce()
            val results = finishedFixtures.mapNotNull { fx ->
                val h = fx.scoreHome
                val a = fx.scoreAway
                if (h != null && a != null) {
                    MatchResultInput(
                        fixtureId = fx.id,
                        scoreHome = h,
                        scoreAway = a,
                        htScoreHome = fx.htScoreHome,
                        htScoreAway = fx.htScoreAway
                    )
                } else null
            }
            SettlementEngine.settleFinishedFixtures(dao, results, operator = "settlement_worker")
        }

        suspend fun performModelEligibilityCheck(context: Context) = withContext(Dispatchers.IO) {
            val dao = OmegaDatabase.getDatabase(context).omegaDao()
            val eligibleCount = dao.getHistoricalCountByStatus(FootballDataCsvParser.STATUS_TRAINING_ELIGIBLE)
            val settledCount = dao.getSettledPredictionsCount()
            val nowMillis = System.currentTimeMillis()
            val nowFormatted = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))
            val status = if (eligibleCount >= 500) "Ready for Retrain" else "Collecting Data"
            dao.insertAuditLog(
                AuditLogEntity(
                    id = "model-check-$nowMillis",
                    timestamp = nowFormatted,
                    category = "Model Eligibility Check",
                    action = "Chronologically eligible historical matches: $eligibleCount; settled app predictions: $settledCount. Status: $status.",
                    operator = "model_check_worker",
                    status = status
                )
            )
        }
    }
}

class OmegaSettlementWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        return try {
            OmegaSyncWorker.performSettlementPass(applicationContext)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

class OmegaModelCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        return try {
            OmegaSyncWorker.performModelEligibilityCheck(applicationContext)
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
