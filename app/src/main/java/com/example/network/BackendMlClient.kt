package com.example.network

import com.example.security.SecureCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
