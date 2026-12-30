package com.example.network

import com.example.security.SecureCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class BackendHealthResult(
    val isReachable: Boolean,
    val statusCode: Int,
    val message: String,
    val mlEngineVersion: String? = null,
    val apiFootballConfigured: Boolean = false,
    val encryptionConfigured: Boolean = false
)

data class BackendProviderStatus(
    val backendReachable: Boolean,
    val isConfigured: Boolean,
    val testPassed: Boolean = false,
    val statusLabel: String,
    val maskedPreview: String? = null,
    val lastSuccess: String? = null,
    val lastFailure: String? = null,
    val planName: String? = null,
    val rateLimitRemaining: Int? = null,
    val rateLimitLimit: Int? = null,
    val message: String
)

data class BackendTrainingResult(
    val isSuccess: Boolean,
    val jobId: String? = null,
    val modelName: String? = null,
    val status: String,
    val brierScore: Double? = null,
    val logLoss: Double? = null,
    val message: String
)

data class BackendAdminOverview(
    val reachable: Boolean,
    val backendVersion: String = "",
    val databaseEngine: String = "",
    val databaseHealthy: Boolean = false,
    val apiFootballConfigured: Boolean = false,
    val apiFootballQuotaRemaining: Int? = null,
    val apiFootballQuotaLimit: Int? = null,
    val apiFootballPlan: String = "",
    val countriesCount: Int = 0,
    val competitionsCount: Int = 0,
    val rawImportedCount: Int = 0,
    val validatedCanonicalCount: Int = 0,
    val trainingEligibleCount: Int = 0,
    val predictionCount: Int = 0,
    val settledCount: Int = 0,
    val modelVersionsCount: Int = 0,
    val roiPct: Double? = null,
    val lastTrainingSummary: String = "None",
    val recentJobsCount: Int = 0,
    val recentErrorsCount: Int = 0,
    val message: String = ""
)

data class BackendJobResult(
    val isSuccess: Boolean,
    val jobName: String,
    val status: String,
    val summary: String
)

data class SportyBetServiceStatus(
    val backendReachable: Boolean,
    val available: Boolean,
    val httpStatus: Int = 0,
    val statusCode: String,
    val message: String,
    val wafChallengeDetected: Boolean = false,
    val supportedMarkets: List<String> = emptyList(),
    val adminStatus: String = SPORTYBET_ADMIN_NOT_CONFIGURED,
    val authorized: Boolean = false,
    val partnerCredentialsConfigured: Boolean = false,
    val authorizationRequirements: String = ""
) {
    companion object {
        const val SPORTYBET_ADMIN_CONNECTED = "Connected"
        const val SPORTYBET_ADMIN_AUTH_REQUIRED = "Authentication required"
        const val SPORTYBET_ADMIN_ACCESS_RESTRICTED = "Access restricted"
        const val SPORTYBET_ADMIN_SERVICE_UNAVAILABLE = "Service unavailable"
        const val SPORTYBET_ADMIN_NOT_CONFIGURED = "Not configured"
    }
}

data class SportyBetSelectionPayload(
    val fixtureId: String,
    val competition: String,
    val homeTeam: String,
    val awayTeam: String,
    val kickoffTimestamp: String?,
    val marketName: String,
    val selection: String,
    val localProbability: Double,
    val localOdds: Double
)

data class SportyBetValidatedOutcome(
    val fixtureId: String,
    val eventId: String,
    val homeTeam: String,
    val awayTeam: String,
    val marketName: String,
    val selection: String,
    val marketId: String,
    val specifier: String,
    val outcomeId: String,
    val liveOdds: Double,
    val valid: Boolean,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

data class SportyBetValidationResult(
    val backendReachable: Boolean,
    val allValid: Boolean,
    val combinedOdds: Double? = null,
    val items: List<SportyBetValidatedOutcome> = emptyList(),
    val message: String,
    val wafBlocked: Boolean = false
)

data class SportyBetBookingResult(
    val isSuccess: Boolean,
    val shareCode: String? = null,
    val shareUrl: String? = null,
    val deadlineEpoch: Long? = null,
    val selectionsCount: Int = 0,
    val combinedOdds: Double = 0.0,
    val statusCode: String,
    val message: String,
    val uncertainTimeout: Boolean = false,
    val wafBlocked: Boolean = false,
    val unavailableOutcomes: List<String> = emptyList()
)

data class SportyBetReadbackResult(
    val isSuccess: Boolean,
    val shareCode: String,
    val shareUrl: String? = null,
    val deadlineEpoch: Long? = null,
    val outcomesCount: Int = 0,
    val unavailableCount: Int = 0,
    val message: String
)

/**
 * HTTPS client connecting Android to the OMEGAPLUS Python FastAPI ML & Credential Vault Backend.
 * Never fabricates backend responses, never transmits credentials over HTTP, and never echoes secrets.
 */
class BackendMlClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun checkHealth(baseUrl: String?): BackendHealthResult = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendHealthResult(false, 0, "Backend URL not configured.")
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendHealthResult(false, 0, "Rejected: Backend URL must use HTTPS.")
        }
        try {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/health")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendHealthResult(false, resp.code, "HTTP ${resp.code} from backend /health")
                }
                val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                BackendHealthResult(
                    isReachable = true,
                    statusCode = resp.code,
                    message = json.optString("status", "ok"),
                    mlEngineVersion = json.optString("version").takeIf { it.isNotBlank() },
                    apiFootballConfigured = json.optBoolean("api_football_configured", false),
                    encryptionConfigured = json.optBoolean("encryption_configured", false)
                )
            }
        } catch (e: Exception) {
            BackendHealthResult(false, 0, e.localizedMessage ?: "Backend unreachable")
        }
    }

    suspend fun saveAdminApiFootballCredential(
        baseUrl: String?,
        bearerToken: String?,
        apiFootballKey: String
    ): BackendProviderStatus = withContext(Dispatchers.IO) {
        val cleanKey = apiFootballKey.trim()
        if (cleanKey.length < 8 || cleanKey.any { it.isWhitespace() }) {
            return@withContext BackendProviderStatus(
                backendReachable = !baseUrl.isNullOrBlank(),
                isConfigured = false,
                statusLabel = "Invalid Key",
                message = "API key must be at least 8 characters and contain no whitespace."
            )
        }
        if (baseUrl.isNullOrBlank()) {
            return@withContext unavailableProviderStatus()
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendProviderStatus(
                backendReachable = false,
                isConfigured = false,
                statusLabel = "HTTPS Required",
                message = "Rejected: Backend URL must use HTTPS. Your API key has not been sent or saved."
            )
        }
        try {
            val payload = JSONObject().put("api_key", cleanKey).toString()
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/providers/api-football/credentials")
                .post(payload.toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val safeMsg = SecureCredentialStore.redactSecrets(
                        extractErrorDetail(body, "Backend rejected credential upload (HTTP ${resp.code})."),
                        cleanKey
                    )
                    return@withContext BackendProviderStatus(
                        backendReachable = true,
                        isConfigured = false,
                        testPassed = false,
                        statusLabel = "Rejected (HTTP ${resp.code})",
                        message = safeMsg
                    )
                }
                parseAdminCredentialEnvelope(body, secretToRedact = cleanKey)
            }
        } catch (_: Exception) {
            unavailableProviderStatus()
        }
    }

    suspend fun testAdminApiFootballConnection(
        baseUrl: String?,
        bearerToken: String?
    ): BackendProviderStatus = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext unavailableProviderStatus()
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendProviderStatus(
                backendReachable = false,
                isConfigured = false,
                statusLabel = "HTTPS Required",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/providers/api-football/test")
                .post("{}".toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendProviderStatus(
                        backendReachable = true,
                        isConfigured = resp.code != 424,
                        testPassed = false,
                        statusLabel = if (resp.code == 424) "Not Configured" else "Error (HTTP ${resp.code})",
                        message = extractErrorDetail(body, "Connection test failed (HTTP ${resp.code}).")
                    )
                }
                parseAdminCredentialEnvelope(body)
            }
        } catch (_: Exception) {
            unavailableProviderStatus()
        }
    }

    suspend fun getAdminApiFootballStatus(
        baseUrl: String?,
        bearerToken: String?
    ): BackendProviderStatus = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext unavailableProviderStatus()
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendProviderStatus(
                backendReachable = false,
                isConfigured = false,
                statusLabel = "HTTPS Required",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/providers/api-football/status")
                .get()
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendProviderStatus(
                        backendReachable = true,
                        isConfigured = false,
                        statusLabel = "Auth/Error (HTTP ${resp.code})",
                        message = extractErrorDetail(body, "Could not read backend status (HTTP ${resp.code}).")
                    )
                }
                val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                val configured = json.optBoolean("configured", false)
                val lastErr = json.optString("last_error_redacted").takeIf { it.isNotBlank() && it != "null" }
                val lastOk = json.optString("last_success_iso").takeIf { it.isNotBlank() && it != "null" }
                val label = when {
                    configured && lastOk != null -> "Connected (Backend Vault)"
                    configured -> "Configured on Backend"
                    else -> "Not Configured"
                }
                BackendProviderStatus(
                    backendReachable = true,
                    isConfigured = configured,
                    testPassed = configured && lastOk != null,
                    statusLabel = label,
                    maskedPreview = json.optString("masked_preview").takeIf { it.isNotBlank() && it != "null" },
                    lastSuccess = lastOk,
                    lastFailure = json.optString("last_failure_iso").takeIf { it.isNotBlank() && it != "null" },
                    planName = json.optString("subscription_plan").takeIf { it.isNotBlank() && it != "null" },
                    rateLimitRemaining = json.optInt("rate_limit_remaining", -1).takeIf { it >= 0 },
                    rateLimitLimit = json.optInt("rate_limit_limit", -1).takeIf { it >= 0 },
                    message = lastErr ?: if (configured) "Stored encrypted on backend." else "No API-Football key configured on backend."
                )
            }
        } catch (_: Exception) {
            unavailableProviderStatus()
        }
    }

    suspend fun deleteAdminApiFootballCredential(
        baseUrl: String?,
        bearerToken: String?
    ): BackendProviderStatus = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext unavailableProviderStatus()
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendProviderStatus(
                backendReachable = false,
                isConfigured = false,
                statusLabel = "HTTPS Required",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/providers/api-football/credentials")
                .delete()
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    return@withContext BackendProviderStatus(
                        backendReachable = true,
                        isConfigured = true,
                        statusLabel = "Error (HTTP ${resp.code})",
                        message = extractErrorDetail(body, "Failed removing key from backend (HTTP ${resp.code}).")
                    )
                }
                BackendProviderStatus(
                    backendReachable = true,
                    isConfigured = false,
                    testPassed = false,
                    statusLabel = "Not Configured",
                    message = "Removed API-Football credential from encrypted backend vault."
                )
            }
        } catch (_: Exception) {
            unavailableProviderStatus()
        }
    }

    suspend fun uploadApiFootballKeyToProxy(
        baseUrl: String,
        bearerToken: String?,
        apiFootballKey: String
    ): Pair<Boolean, String> {
        val status = saveAdminApiFootballCredential(baseUrl, bearerToken, apiFootballKey)
        return (status.backendReachable && status.isConfigured) to status.message
    }

    suspend fun triggerRemoteTraining(
        baseUrl: String?,
        bearerToken: String?,
        modelName: String
    ): BackendTrainingResult = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendTrainingResult(
                isSuccess = false,
                status = "Not Deployed",
                message = "Remote Python ML backend URL is not configured. Configure it in API-Football Config."
            )
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendTrainingResult(
                isSuccess = false,
                status = "HTTPS Required",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        try {
            val payload = JSONObject().put("model_name", modelName).toString()
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/models/train")
                .post(payload.toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendTrainingResult(
                        isSuccess = false,
                        status = "Failed (HTTP ${resp.code})",
                        message = "Backend training request failed with HTTP ${resp.code}."
                    )
                }
                val json = JSONObject(body)
                BackendTrainingResult(
                    isSuccess = true,
                    jobId = json.optString("job_id").takeIf { it.isNotBlank() },
                    modelName = json.optString("model_name", modelName),
                    status = json.optString("status", "Completed"),
                    brierScore = if (json.has("brier_score") && !json.isNull("brier_score")) json.optDouble("brier_score") else null,
                    logLoss = if (json.has("log_loss") && !json.isNull("log_loss")) json.optDouble("log_loss") else null,
                    message = json.optString("message", "Training job submitted.")
                )
            }
        } catch (e: Exception) {
            BackendTrainingResult(
                isSuccess = false,
                status = "Unreachable",
                message = e.localizedMessage ?: "Backend unreachable"
            )
        }
    }


data class BackendPredictionGenerationResult(
    val isSuccess: Boolean,
    val fixtureId: String,
    val modelId: String? = null,
    val modelVersion: String? = null,
    val persistedCount: Int = 0,
    val predictions: List<JSONObject> = emptyList(),
    val skippedMarkets: List<String> = emptyList(),
    val monteCarloSummary: JSONObject? = null,
    val status: String,
    val message: String
)

data class BackendPredictionHistoryResult(
    val isSuccess: Boolean,
    val count: Int = 0,
    val predictions: List<JSONObject> = emptyList(),
    val status: String,
    val message: String
)


    /**
     * Requests production predictions for a canonical backend fixture.
     * Expected goals are intentionally never accepted from Android; the backend
     * must calculate them using its validated Champion model.
     */
    suspend fun generatePredictions(
        baseUrl: String?,
        bearerToken: String?,
        fixtureId: String,
        competition: String,
        homeTeam: String,
        awayTeam: String,
        kickoffTimestamp: String?,
        oddsHome: Double? = null,
        oddsDraw: Double? = null,
        oddsAway: Double? = null,
        includeMonteCarlo: Boolean = false
    ): BackendPredictionGenerationResult = withContext(Dispatchers.IO) {
        if (fixtureId.isBlank() || competition.isBlank() || homeTeam.isBlank() || awayTeam.isBlank()) {
            return@withContext BackendPredictionGenerationResult(
                false, fixtureId, status = "INVALID_FIXTURE",
                message = "A canonical fixture ID, competition and both team names are required."
            )
        }
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendPredictionGenerationResult(
                false, fixtureId, status = "BACKEND_UNCONFIGURED",
                message = "Configure the HTTPS OMEGAPLUS backend before requesting production predictions."
            )
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendPredictionGenerationResult(
                false, fixtureId, status = "HTTPS_REQUIRED",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        try {
            val payload = JSONObject()
                .put("fixture_id", fixtureId)
                .put("competition", competition)
                .put("home_team", homeTeam)
                .put("away_team", awayTeam)
                .put("persist", true)
                .put("include_monte_carlo", includeMonteCarlo)
            if (!kickoffTimestamp.isNullOrBlank()) payload.put("kickoff_timestamp", kickoffTimestamp)
            oddsHome?.let { payload.put("odds_home", it) }
            oddsDraw?.let { payload.put("odds_draw", it) }
            oddsAway?.let { payload.put("odds_away", it) }

            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/predictions/generate")
                .post(payload.toString().toRequestBody(jsonMedia))
                .apply {
                    if (!bearerToken.isNullOrBlank()) addHeader("Authorization", "Bearer ${bearerToken.trim()}")
                }
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull() ?: JSONObject()
                if (!response.isSuccessful) {
                    val detail = json.optString("detail").takeIf { it.isNotBlank() }
                        ?: "Prediction request rejected (HTTP ${response.code})."
                    val status = when (response.code) {
                        401, 403 -> "AUTH_REQUIRED"
                        404 -> "CANONICAL_FIXTURE_NOT_FOUND"
                        422 -> "CHRONOLOGY_OR_INPUT_REJECTED"
                        424 -> "CHAMPION_MODEL_UNAVAILABLE"
                        else -> "HTTP_${response.code}"
                    }
                    return@withContext BackendPredictionGenerationResult(
                        false, fixtureId, status = status, message = detail
                    )
                }
                val rows = json.optJSONArray("predictions") ?: JSONArray()
                val skippedArray = json.optJSONArray("skipped_markets") ?: JSONArray()
                val parsedRows = buildList {
                    for (i in 0 until rows.length()) rows.optJSONObject(i)?.let(::add)
                }
                val skipped = buildList {
                    for (i in 0 until skippedArray.length()) {
                        skippedArray.opt(i)?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                BackendPredictionGenerationResult(
                    isSuccess = true,
                    fixtureId = json.optString("fixture_id", fixtureId),
                    modelId = json.optString("model_id").takeIf { it.isNotBlank() },
                    modelVersion = json.optString("model_version").takeIf { it.isNotBlank() },
                    persistedCount = json.optInt("persisted_count", 0),
                    predictions = parsedRows,
                    skippedMarkets = skipped,
                    monteCarloSummary = json.optJSONObject("monte_carlo_summary"),
                    status = "GENERATED",
                    message = "Backend generated ${parsedRows.size} market prediction(s); ${json.optInt("persisted_count", 0)} appended to the prediction vault."
                )
            }
        } catch (e: Exception) {
            BackendPredictionGenerationResult(
                false, fixtureId, status = "NETWORK_ERROR",
                message = e.localizedMessage ?: "Prediction request failed."
            )
        }
    }

    /**
     * Reads the append-only backend prediction vault. Filters are optional and
     * are sent only when supplied; the backend owns settlement/provenance truth.
     */
    suspend fun fetchPredictionHistory(
        baseUrl: String?,
        bearerToken: String?,
        date: String? = null,
        competition: String? = null,
        market: String? = null,
        modelId: String? = null,
        settlementStatus: String? = null,
        limit: Int = 100
    ): BackendPredictionHistoryResult = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendPredictionHistoryResult(
                false, status = "BACKEND_UNCONFIGURED",
                message = "Backend URL not configured."
            )
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendPredictionHistoryResult(
                false, status = "HTTPS_REQUIRED",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        val safeLimit = limit.coerceIn(1, 500)
        try {
            val query = mutableListOf("limit=$safeLimit")
            date?.takeIf { it.isNotBlank() }?.let { query += "date=${java.net.URLEncoder.encode(it, "UTF-8")}" }
            competition?.takeIf { it.isNotBlank() }?.let { query += "competition=${java.net.URLEncoder.encode(it, "UTF-8")}" }
            market?.takeIf { it.isNotBlank() }?.let { query += "market=${java.net.URLEncoder.encode(it, "UTF-8")}" }
            modelId?.takeIf { it.isNotBlank() }?.let { query += "model_id=${java.net.URLEncoder.encode(it, "UTF-8")}" }
            settlementStatus?.takeIf { it.isNotBlank() }?.let { query += "settlement_status=${java.net.URLEncoder.encode(it, "UTF-8")}" }
            val request = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/predictions?${query.joinToString("&")}")
                .get()
                .apply {
                    if (!bearerToken.isNullOrBlank()) addHeader("Authorization", "Bearer ${bearerToken.trim()}")
                }
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull() ?: JSONObject()
                if (!response.isSuccessful) {
                    return@withContext BackendPredictionHistoryResult(
                        false, status = "HTTP_${response.code}",
                        message = json.optString("detail").takeIf { it.isNotBlank() }
                            ?: "Could not retrieve prediction history (HTTP ${response.code})."
                    )
                }
                val rows = json.optJSONArray("predictions") ?: JSONArray()
                val parsedRows = buildList {
                    for (i in 0 until rows.length()) rows.optJSONObject(i)?.let(::add)
                }
                BackendPredictionHistoryResult(
                    true,
                    count = json.optInt("count", parsedRows.size),
                    predictions = parsedRows,
                    status = "LOADED",
                    message = "Loaded ${parsedRows.size} record(s) from the backend prediction vault."
                )
            }
        } catch (e: Exception) {
            BackendPredictionHistoryResult(
                false, status = "NETWORK_ERROR",
                message = e.localizedMessage ?: "Prediction history request failed."
            )
        }
    }

    private fun parseAdminCredentialEnvelope(
        body: String,
        secretToRedact: String? = null
    ): BackendProviderStatus {
        val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
        val testPassed = json.optBoolean("test_passed", false)
        val statusObj = json.optJSONObject("status") ?: JSONObject()
        val configured = statusObj.optBoolean("configured", json.optBoolean("stored", false))
        val rawMsg = json.optString("message", if (testPassed) "Connected to API-Football v3." else "Credential saved.")
        val safeMsg = SecureCredentialStore.redactSecrets(rawMsg, secretToRedact)
        return BackendProviderStatus(
            backendReachable = true,
            isConfigured = configured,
            testPassed = testPassed,
            statusLabel = when {
                testPassed -> "Connected (Backend Vault)"
                configured -> "Saved (Test Failed)"
                else -> "Not Configured"
            },
            maskedPreview = statusObj.optString("masked_preview").takeIf { it.isNotBlank() && it != "null" },
            lastSuccess = statusObj.optString("last_success_iso").takeIf { it.isNotBlank() && it != "null" },
            lastFailure = statusObj.optString("last_failure_iso").takeIf { it.isNotBlank() && it != "null" },
            planName = statusObj.optString("subscription_plan").takeIf { it.isNotBlank() && it != "null" },
            rateLimitRemaining = statusObj.optInt("rate_limit_remaining", -1).takeIf { it >= 0 },
            rateLimitLimit = statusObj.optInt("rate_limit_limit", -1).takeIf { it >= 0 },
            message = safeMsg
        )
    }

    private fun extractErrorDetail(body: String, fallback: String): String {
        return try {
            if (body.isBlank()) return fallback
            val json = JSONObject(body)
            json.optString("detail").takeIf { it.isNotBlank() } ?: fallback
        } catch (_: Exception) {
            fallback
        }
    }

    suspend fun fetchAdminOverview(
        baseUrl: String?,
        bearerToken: String?
    ): BackendAdminOverview = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendAdminOverview(reachable = false, message = "Backend URL not configured.")
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendAdminOverview(reachable = false, message = "Rejected: Backend URL must use HTTPS.")
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/overview")
                .get()
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendAdminOverview(
                        reachable = true,
                        message = extractErrorDetail(body, "Admin overview failed (HTTP ${resp.code}).")
                    )
                }
                val json = JSONObject(body)
                val dbObj = json.optJSONObject("database") ?: JSONObject()
                val afObj = json.optJSONObject("api_football") ?: JSONObject()
                val counts = json.optJSONObject("counts") ?: JSONObject()
                val lastTrainObj = json.optJSONObject("last_training")
                val lastTrainStr = if (lastTrainObj != null) {
                    "${lastTrainObj.optString("model_name")} (${lastTrainObj.optString("status")}, Brier=${lastTrainObj.optDouble("brier_score", Double.NaN).takeIf { !it.isNaN() }?.toString() ?: "—"})"
                } else "None"
                BackendAdminOverview(
                    reachable = true,
                    backendVersion = json.optString("backend_version", ""),
                    databaseEngine = dbObj.optString("engine", "unknown"),
                    databaseHealthy = dbObj.optBoolean("healthy", false),
                    apiFootballConfigured = afObj.optBoolean("configured", false),
                    apiFootballQuotaRemaining = afObj.optInt("rate_limit_remaining", -1).takeIf { it >= 0 },
                    apiFootballQuotaLimit = afObj.optInt("rate_limit_limit", -1).takeIf { it >= 0 },
                    apiFootballPlan = afObj.optString("subscription_plan").takeIf { it.isNotBlank() && it != "null" }.orEmpty(),
                    countriesCount = counts.optInt("countries_count", 0),
                    competitionsCount = counts.optInt("competitions_count", 0),
                    rawImportedCount = counts.optInt("raw_imported_records", 0),
                    validatedCanonicalCount = counts.optInt("validated_canonical_records", 0),
                    trainingEligibleCount = counts.optInt("chronologically_eligible_training_records", 0),
                    predictionCount = counts.optInt("prediction_records", 0),
                    settledCount = counts.optInt("settled_prediction_records", 0),
                    modelVersionsCount = counts.optInt("model_versions_count", 0),
                    roiPct = if (json.has("roi_pct") && !json.isNull("roi_pct")) json.optDouble("roi_pct") else null,
                    lastTrainingSummary = lastTrainStr,
                    recentJobsCount = json.optJSONArray("recent_jobs")?.length() ?: 0,
                    recentErrorsCount = json.optJSONArray("recent_errors")?.length() ?: 0,
                    message = "Live backend telemetry loaded."
                )
            }
        } catch (e: Exception) {
            BackendAdminOverview(reachable = false, message = e.localizedMessage ?: "Backend unreachable")
        }
    }

    suspend fun runAdminJob(
        baseUrl: String?,
        bearerToken: String?,
        jobName: String
    ): BackendJobResult = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext BackendJobResult(false, jobName, "Not Configured", "Backend URL not configured.")
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext BackendJobResult(false, jobName, "HTTPS Required", "Rejected: Backend URL must use HTTPS.")
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/admin/jobs/$jobName")
                .post("{}".toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext BackendJobResult(
                        false,
                        jobName,
                        "HTTP ${resp.code}",
                        extractErrorDetail(body, "Job failed with HTTP ${resp.code}.")
                    )
                }
                val json = JSONObject(body)
                BackendJobResult(
                    isSuccess = true,
                    jobName = jobName,
                    status = json.optString("status", "COMPLETED"),
                    summary = json.optString("summary", "Job completed.")
                )
            }
        } catch (e: Exception) {
            BackendJobResult(false, jobName, "Unreachable", e.localizedMessage ?: "Network error")
        }
    }

    suspend fun checkSportyBetStatus(
        baseUrl: String?,
        bearerToken: String?
    ): SportyBetServiceStatus = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank()) {
            return@withContext SportyBetServiceStatus(
                backendReachable = false,
                available = false,
                statusCode = "NOT_CONFIGURED",
                message = "Backend not configured. Configure your HTTPS OMEGAPLUS backend URL and bearer token first.",
                adminStatus = SportyBetServiceStatus.SPORTYBET_ADMIN_NOT_CONFIGURED
            )
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext SportyBetServiceStatus(
                backendReachable = false,
                available = false,
                statusCode = "HTTPS_REQUIRED",
                message = "Rejected: Backend URL must use HTTPS.",
                adminStatus = SportyBetServiceStatus.SPORTYBET_ADMIN_NOT_CONFIGURED
            )
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/sportybet/status")
                .get()
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val mappedAdmin = if (resp.code == 401 || resp.code == 403) {
                        SportyBetServiceStatus.SPORTYBET_ADMIN_AUTH_REQUIRED
                    } else {
                        SportyBetServiceStatus.SPORTYBET_ADMIN_SERVICE_UNAVAILABLE
                    }
                    return@withContext SportyBetServiceStatus(
                        backendReachable = true,
                        available = false,
                        httpStatus = resp.code,
                        statusCode = "HTTP_${resp.code}",
                        message = extractErrorDetail(body, "Failed querying SportyBet status (HTTP ${resp.code})."),
                        adminStatus = mappedAdmin
                    )
                }
                val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                val marketsArr = json.optJSONArray("supported_markets") ?: JSONArray()
                val markets = buildList {
                    for (i in 0 until marketsArr.length()) {
                        val s = marketsArr.optString(i)
                        if (s.isNotBlank()) add(s)
                    }
                }
                val available = json.optBoolean("available", false)
                val statusCode = json.optString("status_code", "UNKNOWN")
                val wafDetected = json.optBoolean("waf_challenge_detected", false)
                val authorized = json.optBoolean("authorized", available)
                val adminStatus = json.optString("admin_status").takeIf { it.isNotBlank() } ?: when {
                    available -> SportyBetServiceStatus.SPORTYBET_ADMIN_CONNECTED
                    statusCode in setOf("PARTNER_AUTH_REQUIRED", "AUTH_REQUIRED") ->
                        SportyBetServiceStatus.SPORTYBET_ADMIN_AUTH_REQUIRED
                    wafDetected || statusCode in setOf("WAF_CHALLENGE", "ACCESS_RESTRICTED", "PARTNER_AUTHORIZATION_REQUIRED") ->
                        SportyBetServiceStatus.SPORTYBET_ADMIN_ACCESS_RESTRICTED
                    else -> SportyBetServiceStatus.SPORTYBET_ADMIN_SERVICE_UNAVAILABLE
                }
                SportyBetServiceStatus(
                    backendReachable = true,
                    available = available,
                    httpStatus = json.optInt("http_status", resp.code),
                    statusCode = statusCode,
                    message = json.optString("message", "No status message."),
                    wafChallengeDetected = wafDetected,
                    supportedMarkets = markets,
                    adminStatus = adminStatus,
                    authorized = authorized,
                    partnerCredentialsConfigured = json.optBoolean("partner_credentials_configured", false),
                    authorizationRequirements = json.optString("authorization_requirements")
                )
            }
        } catch (e: Exception) {
            SportyBetServiceStatus(
                backendReachable = false,
                available = false,
                statusCode = "BACKEND_UNREACHABLE",
                message = e.localizedMessage ?: "Backend unreachable while checking SportyBet status.",
                adminStatus = SportyBetServiceStatus.SPORTYBET_ADMIN_SERVICE_UNAVAILABLE
            )
        }
    }

    suspend fun validateSportyBetSelections(
        baseUrl: String?,
        bearerToken: String?,
        selections: List<SportyBetSelectionPayload>
    ): SportyBetValidationResult = withContext(Dispatchers.IO) {
        if (selections.isEmpty()) {
            return@withContext SportyBetValidationResult(false, false, null, emptyList(), "Basket is empty.")
        }
        if (baseUrl.isNullOrBlank()) {
            return@withContext SportyBetValidationResult(false, false, null, emptyList(), "Backend URL not configured.")
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext SportyBetValidationResult(false, false, null, emptyList(), "Rejected: Backend URL must use HTTPS.")
        }
        try {
            val payload = JSONObject().put("selections", encodeSportyBetSelections(selections)).toString()
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/sportybet/validate")
                .post(payload.toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    return@withContext SportyBetValidationResult(
                        backendReachable = true,
                        allValid = false,
                        combinedOdds = null,
                        items = emptyList(),
                        message = extractErrorDetail(body, "SportyBet validation failed (HTTP ${resp.code})."),
                        wafBlocked = json?.optBoolean("waf_blocked", false) ?: false
                    )
                }
                val json = JSONObject(body)
                val allValid = json.optBoolean("all_valid", false)
                val combined = json.optDouble("combined_odds", 0.0).takeIf { allValid && it > 0.0 }
                val items = parseValidatedOutcomes(json.optJSONArray("results"))
                val firstError = items.firstOrNull { !it.valid }?.errorMessage
                val msg = if (allValid) {
                    "All ${items.size} selection(s) verified on SportyBet Nigeria (Combined odds: ${combined ?: "N/A"})."
                } else {
                    firstError ?: "One or more selections failed SportyBet Nigeria validation."
                }
                SportyBetValidationResult(
                    backendReachable = true,
                    allValid = allValid,
                    combinedOdds = combined,
                    items = items,
                    message = msg
                )
            }
        } catch (e: Exception) {
            SportyBetValidationResult(false, false, null, emptyList(), e.localizedMessage ?: "Validation request failed.")
        }
    }

    suspend fun createSportyBetBookingCode(
        baseUrl: String?,
        bearerToken: String?,
        selections: List<SportyBetSelectionPayload>,
        idempotencyKey: String
    ): SportyBetBookingResult = withContext(Dispatchers.IO) {
        if (selections.isEmpty()) {
            return@withContext SportyBetBookingResult(
                isSuccess = false,
                statusCode = "EMPTY_BASKET",
                message = "Add at least one selection before generating a SportyBet code."
            )
        }
        if (baseUrl.isNullOrBlank()) {
            return@withContext SportyBetBookingResult(
                isSuccess = false,
                statusCode = "BACKEND_UNCONFIGURED",
                message = "Backend URL not configured. Genuine SportyBet booking requires the HTTPS backend."
            )
        }
        if (!isHttpsUrl(baseUrl)) {
            return@withContext SportyBetBookingResult(
                isSuccess = false,
                statusCode = "HTTPS_REQUIRED",
                message = "Rejected: Backend URL must use HTTPS."
            )
        }
        // CRITICAL: Never auto-retry POST /booking-code if socket times out in an ambiguous state.
        val noRetryClient = httpClient.newBuilder()
            .retryOnConnectionFailure(false)
            .build()
        try {
            val payload = JSONObject()
                .put("selections", encodeSportyBetSelections(selections))
                .put("idempotency_key", idempotencyKey)
                .toString()
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/sportybet/booking-code")
                .post(payload.toRequestBody(jsonMedia))
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            noRetryClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull() ?: JSONObject()
                if (!resp.isSuccessful) {
                    val unavailableList = mutableListOf<String>()
                    val unavailArr = json.optJSONArray("unavailable_outcomes")
                    if (unavailArr != null) {
                        for (i in 0 until unavailArr.length()) {
                            val obj = unavailArr.optJSONObject(i)
                            unavailableList.add(
                                obj?.optString("error_message")?.takeIf { it.isNotBlank() }
                                    ?: unavailArr.opt(i)?.toString()
                                    ?: "Unavailable outcome"
                            )
                        }
                    }
                    return@withContext SportyBetBookingResult(
                        isSuccess = false,
                        statusCode = json.optString("status_code", "HTTP_${resp.code}"),
                        message = extractErrorDetail(body, "SportyBet booking failed (HTTP ${resp.code})."),
                        uncertainTimeout = json.optBoolean("uncertain_timeout", resp.code == 504),
                        wafBlocked = json.optBoolean("waf_blocked", false),
                        unavailableOutcomes = unavailableList
                    )
                }
                val shareCode = json.optString("share_code").trim()
                if (shareCode.isBlank()) {
                    return@withContext SportyBetBookingResult(
                        isSuccess = false,
                        statusCode = "MISSING_SHARE_CODE",
                        message = "Backend response omitted share_code; no booking code created."
                    )
                }
                val deadline = if (json.has("deadline_epoch") && !json.isNull("deadline_epoch")) {
                    json.optLong("deadline_epoch")
                } else null
                SportyBetBookingResult(
                    isSuccess = true,
                    shareCode = shareCode,
                    shareUrl = json.optString("share_url").takeIf { it.isNotBlank() },
                    deadlineEpoch = deadline,
                    selectionsCount = json.optInt("selections_count", selections.size),
                    combinedOdds = json.optDouble("combined_odds", 0.0),
                    statusCode = json.optString("status", "ACTIVE_SPORTYBET_CODE"),
                    message = "Created genuine SportyBet Nigeria booking code $shareCode."
                )
            }
        } catch (e: java.io.InterruptedIOException) {
            SportyBetBookingResult(
                isSuccess = false,
                statusCode = "UNCERTAIN_TIMEOUT",
                message = "Request timed out in an uncertain state and was NOT auto-retried. Check status before retrying.",
                uncertainTimeout = true
            )
        } catch (e: Exception) {
            SportyBetBookingResult(
                isSuccess = false,
                statusCode = "NETWORK_ERROR",
                message = e.localizedMessage ?: "Network error contacting backend."
            )
        }
    }

    suspend fun readBackSportyBetBookingCode(
        baseUrl: String?,
        bearerToken: String?,
        shareCode: String
    ): SportyBetReadbackResult = withContext(Dispatchers.IO) {
        if (baseUrl.isNullOrBlank() || !isHttpsUrl(baseUrl)) {
            return@withContext SportyBetReadbackResult(
                isSuccess = false,
                shareCode = shareCode,
                message = "HTTPS backend URL must be configured to verify codes live."
            )
        }
        try {
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/api/v1/sportybet/booking-code/${shareCode.trim()}")
                .get()
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer ${bearerToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext SportyBetReadbackResult(
                        isSuccess = false,
                        shareCode = shareCode,
                        message = extractErrorDetail(body, "Verification failed (HTTP ${resp.code}).")
                    )
                }
                val json = JSONObject(body)
                val outcomes = json.optJSONArray("outcomes")?.length() ?: 0
                val unavail = json.optJSONArray("unavailable_outcomes")?.length() ?: 0
                val dlRaw = if (json.has("deadline") && !json.isNull("deadline")) json.optLong("deadline") else null
                val dlSec = dlRaw?.let { if (it > 10_000_000_000L) it / 1000L else it }
                SportyBetReadbackResult(
                    isSuccess = true,
                    shareCode = json.optString("share_code", shareCode),
                    shareUrl = json.optString("share_url").takeIf { it.isNotBlank() },
                    deadlineEpoch = dlSec,
                    outcomesCount = outcomes,
                    unavailableCount = unavail,
                    message = "Verified $shareCode on SportyBet Nigeria ($outcomes active outcome(s), $unavail unavailable)."
                )
            }
        } catch (e: Exception) {
            SportyBetReadbackResult(
                isSuccess = false,
                shareCode = shareCode,
                message = e.localizedMessage ?: "Failed verifying booking code."
            )
        }
    }

    private fun encodeSportyBetSelections(selections: List<SportyBetSelectionPayload>): JSONArray {
        val arr = JSONArray()
        for (item in selections) {
            arr.put(
                JSONObject()
                    .put("fixture_id", item.fixtureId)
                    .put("competition", item.competition)
                    .put("home_team", item.homeTeam)
                    .put("away_team", item.awayTeam)
                    .put("kickoff_timestamp", item.kickoffTimestamp ?: "")
                    .put("market_name", item.marketName)
                    .put("selection", item.selection)
                    .put("local_probability", item.localProbability)
                    .put("local_odds", item.localOdds)
            )
        }
        return arr
    }

    private fun parseValidatedOutcomes(arr: JSONArray?): List<SportyBetValidatedOutcome> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SportyBetValidatedOutcome(
                        fixtureId = o.optString("fixture_id"),
                        eventId = o.optString("event_id"),
                        homeTeam = o.optString("home_team"),
                        awayTeam = o.optString("away_team"),
                        marketName = o.optString("market_name"),
                        selection = o.optString("selection"),
                        marketId = o.optString("market_id"),
                        specifier = o.optString("specifier"),
                        outcomeId = o.optString("outcome_id"),
                        liveOdds = o.optDouble("live_odds", 0.0),
                        valid = o.optBoolean("valid", false),
                        errorCode = o.optString("error_code").takeIf { it.isNotBlank() && it != "null" },
                        errorMessage = o.optString("error_message").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    companion object {
        const val BACKEND_UNAVAILABLE_MESSAGE =
            "Backend unavailable. Your API key has not been saved. Configure the backend connection and try again."

        fun isHttpsUrl(url: String?): Boolean {
            return !url.isNullOrBlank() && url.trim().startsWith("https://", ignoreCase = true)
        }

        private fun unavailableProviderStatus() = BackendProviderStatus(
            backendReachable = false,
            isConfigured = false,
            testPassed = false,
            statusLabel = "Backend Unavailable",
            message = BACKEND_UNAVAILABLE_MESSAGE
        )
    }
}
