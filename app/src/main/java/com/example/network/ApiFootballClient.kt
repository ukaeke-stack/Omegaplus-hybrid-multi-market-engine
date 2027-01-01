package com.example.network

import com.example.data.room.CompetitionEntity
import com.example.data.room.FixtureEntity
import com.example.security.ApiConnectionStatus
import com.example.security.ApiFootballReadiness
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ApiFootballCountry(
    val name: String,
    val code: String,
    val flagUrl: String
)

data class ApiFootballTeam(
    val id: Int,
    val name: String,
    val code: String,
    val country: String,
    val venueName: String
)

data class ApiFootballStandingRow(
    val rank: Int,
    val teamName: String,
    val played: Int,
    val win: Int,
    val draw: Int,
    val lose: Int,
    val points: Int,
    val goalsDiff: Int
)

data class ApiFootballFixtureStat(
    val teamName: String,
    val stats: Map<String, String>
)

data class ApiFootballMatchEvent(
    val minute: Int,
    val teamName: String,
    val playerName: String,
    val type: String,
    val detail: String
)

data class ApiFootballMarketOdd(
    val bookmaker: String,
    val betName: String,
    val values: List<Pair<String, Double>>
)

data class ApiFootballStatusResult(
    val isSuccess: Boolean,
    val statusCode: Int,
    val latencyMs: Int,
    val connectionStatus: ApiConnectionStatus = if (isSuccess) ApiConnectionStatus.CONNECTED else ApiConnectionStatus.CONNECTION_ERROR,
    val planName: String? = null,
    val accountActive: Boolean? = null,
    val requestsCurrent: Int? = null,
    val requestsLimitDay: Int? = null,
    val rateLimitRemaining: Int? = null,
    val rateLimitLimit: Int? = null,
    val message: String
)

data class ApiFootballPagedResult<T>(
    val isSuccess: Boolean,
    val items: List<T>,
    val currentPage: Int,
    val totalPages: Int,
    val rateLimitRemaining: Int? = null,
    val rateLimitLimit: Int? = null,
    val errorStatus: ApiConnectionStatus? = null,
    val errorMessage: String? = null
)

/**
 * Genuine API-Football v3 client (https://v3.football.api-sports.io/).
 * Supports optional HTTPS backend proxy routing and never logs API keys.
 */
class ApiFootballClient(
    private val httpClient: OkHttpClient = defaultClient()
) {

    private fun nowIso(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun redactBoth(message: String, apiKey: String?, proxyBearerToken: String?): String {
        val afterKey = SecureCredentialStore.redactSecrets(message, apiKey)
        return SecureCredentialStore.redactSecrets(afterKey, proxyBearerToken)
    }

    private fun buildUrl(path: String, query: Map<String, String> = emptyMap(), proxyBaseUrl: String? = null): String {
        val cleanProxy = (proxyBaseUrl?.trim()?.takeIf { it.isNotBlank() } ?: SecureCredentialStore.DEFAULT_BACKEND_BASE_URL).trimEnd('/')
        if (cleanProxy.isNullOrBlank() || !cleanProxy.startsWith("https://", ignoreCase = true)) {
            throw SecurityException(
                "Central HTTPS fixture service is unavailable. Android never calls API-Football directly."
            )
        }
        // Fixture requests use the typed backend adapter so every provider response
        // is ingested into the canonical truth engine before Android receives it.
        // The adapter preserves API-Football's response/paging envelope for this parser.
        val route = when (path) {
            "/fixtures" -> "$cleanProxy/api/v1/providers/api-football/fixtures"
            "/leagues" -> "$cleanProxy/api/v1/providers/api-football/leagues"
            else -> "$cleanProxy/api/v1/proxy$path"
        }
        val sb = StringBuilder(route)
        if (query.isNotEmpty()) {
            sb.append("?")
            sb.append(
                query.entries.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
                }
            )
        }
        return sb.toString()
    }

    private suspend fun executeGetWithRetry(
        url: String,
        @Suppress("UNUSED_PARAMETER") apiKey: String?,
        proxyBearerToken: String?,
        maxAttempts: Int = 7
    ): Triple<Int, String?, Pair<Int?, Int?>> {
        if (!url.startsWith("https://", ignoreCase = true) || url.contains("api-sports.io", ignoreCase = true)) {
            throw SecurityException(
                "Blocked direct or insecure request. API-Football traffic must go through the authenticated HTTPS backend."
            )
        }
        var attempt = 0
        var lastError: IOException? = null
        val startedAt = System.currentTimeMillis()
        // Keep diagnostics to the route only. Never include query parameters, which
        // may contain identifiers or future credential-bearing values.
        val safeRoute = runCatching {
            url.substringAfter("://").substringAfter("/", "").substringBefore("?").let { "/$it" }
        }.getOrDefault("<unknown-route>")
        while (attempt < maxAttempts) {
            attempt++
            try {
                val reqBuilder = Request.Builder().url(url).get()
                if (!proxyBearerToken.isNullOrBlank()) {
                    reqBuilder.addHeader("Authorization", "Bearer ${proxyBearerToken.trim()}")
                }

                httpClient.newCall(reqBuilder.build()).execute().use { response ->
                    val rlRemaining = response.header("x-ratelimit-requests-remaining")?.toIntOrNull()
                    val rlLimit = response.header("x-ratelimit-requests-limit")?.toIntOrNull()
                    val body = response.body?.string()

                    if ((response.code == 429 || response.code in 500..599) && attempt < maxAttempts) {
                        delay(3_000L * (1L shl (attempt - 1)).coerceAtMost(4L))
                    } else {
                        return Triple(response.code, body, rlRemaining to rlLimit)
                    }
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt < maxAttempts) {
                    delay(2_000L * (1L shl (attempt - 1)).coerceAtMost(4L))
                }
            }
        }
        val elapsedMs = System.currentTimeMillis() - startedAt
        val cause = lastError
        throw IOException(
            "GET $safeRoute failed after $attempt/$maxAttempts attempts in ${elapsedMs}ms; " +
                "${cause?.javaClass?.simpleName ?: "IOException"}: ${cause?.localizedMessage ?: "no response"}",
            cause
        )
    }

    suspend fun testStatus(
        apiKey: String?,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballStatusResult = withContext(Dispatchers.IO) {
        if (proxyBaseUrl.isNullOrBlank() || !proxyBaseUrl.trim().startsWith("https://", ignoreCase = true)) {
            return@withContext ApiFootballStatusResult(
                isSuccess = false,
                statusCode = 400,
                latencyMs = 0,
                connectionStatus = ApiConnectionStatus.NOT_CONFIGURED,
                message = "Central HTTPS fixture service is required. Android never calls API-Football directly."
            )
        }

        val start = System.currentTimeMillis()
        try {
            // Test the public fixture route, not /proxy/status. The latter
            // requires an API-Football credential and incorrectly reports a healthy
            // public-source backend as unavailable on no-key deployments.
            val url = buildUrl("/fixtures", mapOf("ingest" to "false"), proxyBaseUrl)
            val (code, body, _) = executeGetWithRetry(url, apiKey = null, proxyBearerToken = proxyBearerToken, maxAttempts = 7)
            val latency = (System.currentTimeMillis() - start).toInt()
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballStatusResult(
                    isSuccess = false,
                    statusCode = code,
                    latencyMs = latency,
                    connectionStatus = ApiFootballReadiness.classifyHttpStatus(code),
                    message = "Backend fixture endpoint returned HTTP $code."
                )
            }
            val payload = JSONObject(body)
            val count = payload.optInt("count", payload.optJSONArray("response")?.length() ?: 0)
            val sources = payload.optJSONObject("sources")
            val sourceNames = sources?.keys()?.asSequence()?.filter { !it.endsWith("_error") }?.toList().orEmpty()
            ApiFootballStatusResult(
                isSuccess = true,
                statusCode = code,
                latencyMs = latency,
                connectionStatus = ApiConnectionStatus.CONNECTED,
                planName = if (sourceNames.isEmpty()) "Backend fixture service" else sourceNames.joinToString(", "),
                message = "Public fixture service reachable; $count fixtures returned."
            )
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - start).toInt()
            val safeMsg = redactBoth(
                e.localizedMessage ?: "Connection failed",
                apiKey,
                proxyBearerToken
            )
            ApiFootballStatusResult(
                isSuccess = false,
                statusCode = 0,
                latencyMs = latency,
                connectionStatus = ApiConnectionStatus.CONNECTION_ERROR,
                message = "Network error: $safeMsg"
            )
        }
    }

    suspend fun fetchCountries(
        apiKey: String?,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballCountry> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/countries", emptyMap(), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching countries")
            }
            parseCountriesResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchLeagues(
        apiKey: String?,
        country: String? = null,
        season: Int? = null,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<CompetitionEntity> = withContext(Dispatchers.IO) {
        val query = mutableMapOf<String, String>()
        if (!country.isNullOrBlank()) query["country"] = country
        if (season != null) query["season"] = season.toString()

        try {
            val url = buildUrl("/leagues", query, proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching leagues")
            }
            parseLeaguesResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchTeams(
        apiKey: String?,
        leagueId: String,
        season: String,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballTeam> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/teams", mapOf("league" to leagueId, "season" to season), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching teams")
            }
            parseTeamsResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchStandings(
        apiKey: String?,
        leagueId: String,
        season: String,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballStandingRow> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/standings", mapOf("league" to leagueId, "season" to season), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching standings")
            }
            parseStandingsResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchFixtureStatistics(
        apiKey: String?,
        fixtureId: String,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballFixtureStat> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/fixtures/statistics", mapOf("fixture" to fixtureId), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching fixture stats")
            }
            parseFixtureStatsResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchFixtureEvents(
        apiKey: String?,
        fixtureId: String,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballMatchEvent> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/fixtures/events", mapOf("fixture" to fixtureId), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching fixture events")
            }
            parseFixtureEventsResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchOdds(
        apiKey: String?,
        fixtureId: String,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null
    ): ApiFootballPagedResult<ApiFootballMarketOdd> = withContext(Dispatchers.IO) {
        try {
            val url = buildUrl("/odds", mapOf("fixture" to fixtureId), proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), 1, 1, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching odds")
            }
            parseOddsResponse(body, rl.first, rl.second)
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), 1, 1, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    suspend fun fetchFixtures(
        apiKey: String?,
        leagueId: String? = null,
        season: String? = null,
        date: String? = null,
        page: Int = 1,
        proxyBaseUrl: String? = null,
        proxyBearerToken: String? = null,
        maxAttempts: Int = 2
    ): ApiFootballPagedResult<FixtureEntity> = withContext(Dispatchers.IO) {
        val query = mutableMapOf<String, String>()
        if (!leagueId.isNullOrBlank()) query["league"] = leagueId
        if (!season.isNullOrBlank()) query["season"] = season
        if (!date.isNullOrBlank()) query["date"] = date
        if (page > 1) query["page"] = page.toString()

        try {
            // Public read-only fixture feed: no per-user token and no write-side ingestion.
            query["ingest"] = "false"
            val url = buildUrl("/fixtures", query, proxyBaseUrl)
            val (code, body, rl) = executeGetWithRetry(url, apiKey, proxyBearerToken, maxAttempts)
            if (code !in 200..299 || body.isNullOrBlank()) {
                return@withContext ApiFootballPagedResult(false, emptyList(), page, page, rl.first, rl.second, ApiFootballReadiness.classifyHttpStatus(code), "HTTP $code fetching fixtures")
            }
            parseFixturesResponse(body, nowIso(), rl.first, rl.second)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ApiFootballPagedResult(false, emptyList(), page, page, errorStatus = ApiConnectionStatus.CONNECTION_ERROR, errorMessage = redactBoth(e.localizedMessage ?: "Network error", apiKey, proxyBearerToken))
        }
    }

    companion object {
        const val API_FOOTBALL_BASE_URL = "https://v3.football.api-sports.io"

        val SUPPORTED_ENDPOINTS = listOf(
            "status",
            "countries",
            "leagues",
            "teams",
            "fixtures",
            "fixtures/statistics",
            "fixtures/events",
            "standings",
            "odds"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            // A single stalled request must finish early enough for the bounded
            // two-attempt fixture retry to complete inside the UI's 150-second
            // synchronization deadline. Allow 55 seconds for Render cold starts.
            .readTimeout(55, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()

        fun parseStatusResponse(
            jsonBody: String,
            httpCode: Int,
            latencyMs: Int,
            rlRemaining: Int?,
            rlLimit: Int?
        ): ApiFootballStatusResult {
            val root = JSONObject(jsonBody)
            val errors = root.optJSONObject("errors")
            if (errors != null && errors.length() > 0) {
                val firstKey = errors.keys().next()
                val errMsg = errors.optString(firstKey, "API error")
                return ApiFootballStatusResult(
                    isSuccess = false,
                    statusCode = httpCode,
                    latencyMs = latencyMs,
                    connectionStatus = ApiFootballReadiness.classifyHttpStatus(httpCode, errMsg),
                    rateLimitRemaining = rlRemaining,
                    rateLimitLimit = rlLimit,
                    message = "API-Football rejected request: $errMsg"
                )
            }
            val resp = root.optJSONObject("response")
            val sub = resp?.optJSONObject("subscription")
            val req = resp?.optJSONObject("requests")
            val plan = sub?.optString("plan")?.takeIf { it.isNotBlank() }
            val active = sub?.optBoolean("active")
            val current = req?.optInt("current", -1)?.takeIf { it >= 0 }
            val limitDay = req?.optInt("limit_day", -1)?.takeIf { it >= 0 }
            val remaining = rlRemaining ?: if (current != null && limitDay != null) (limitDay - current).coerceAtLeast(0) else null
            val status = if (remaining != null && remaining == 0 && limitDay != null && limitDay > 0) {
                ApiConnectionStatus.QUOTA_EXCEEDED
            } else {
                ApiConnectionStatus.CONNECTED
            }

            return ApiFootballStatusResult(
                isSuccess = status == ApiConnectionStatus.CONNECTED,
                statusCode = httpCode,
                latencyMs = latencyMs,
                connectionStatus = status,
                planName = plan,
                accountActive = active,
                requestsCurrent = current,
                requestsLimitDay = limitDay,
                rateLimitRemaining = remaining,
                rateLimitLimit = rlLimit ?: limitDay,
                message = if (status == ApiConnectionStatus.QUOTA_EXCEEDED) {
                    "Daily API quota exhausted ($current/$limitDay requests)."
                } else {
                    "Connected (${plan ?: "Active Plan"}${if (current != null && limitDay != null) ", $current/$limitDay requests today" else ""})"
                }
            )
        }

        fun parseCountriesResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballCountry> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballCountry>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                list.add(ApiFootballCountry(name, obj.optString("code", ""), obj.optString("flag", "")))
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseLeaguesResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<CompetitionEntity> {
            val root = JSONObject(jsonBody)
            val paging = root.optJSONObject("paging")
            val currentPage = paging?.optInt("current", 1) ?: 1
            val totalPages = paging?.optInt("total", 1) ?: 1
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), currentPage, totalPages, rlRemaining, rlLimit)

            val list = mutableListOf<CompetitionEntity>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val league = item.optJSONObject("league") ?: continue
                val country = item.optJSONObject("country")
                val seasons = item.optJSONArray("seasons")
                val latestSeason = if (seasons != null && seasons.length() > 0) {
                    var picked = seasons.optJSONObject(seasons.length() - 1)?.optInt("year", 2026) ?: 2026
                    for (s in 0 until seasons.length()) {
                        val sObj = seasons.optJSONObject(s) ?: continue
                        if (sObj.optBoolean("current", false)) {
                            picked = sObj.optInt("year", picked)
                            break
                        }
                    }
                    picked.toString()
                } else ""

                val leagueId = league.optInt("id", -1)
                val name = league.optString("name", "").trim()
                if (leagueId <= 0 || name.isEmpty()) continue
                val countryName = country?.optString("name", "International")?.ifBlank { "International" } ?: "International"
                val type = league.optString("type", "League")
                val logo = league.optString("logo", "")
                val lowerName = name.lowercase(Locale.US)

                list.add(
                    CompetitionEntity(
                        id = "af-$leagueId",
                        providerName = item.optString("_source", "API-Football v3"),
                        providerLeagueId = leagueId.toString(),
                        canonicalKey = canonicalize("$countryName|$name"),
                        name = name,
                        country = countryName,
                        type = type,
                        season = latestSeason,
                        logoUrl = logo,
                        syncEnabled = false,
                        isWomen = lowerName.contains("women") || lowerName.contains("femenina") || lowerName.contains("femminile") || lowerName.contains("frauen"),
                        isYouth = lowerName.contains("u17") || lowerName.contains("u18") || lowerName.contains("u19") || lowerName.contains("u20") || lowerName.contains("u21") || lowerName.contains("u23") || lowerName.contains("youth")
                    )
                )
            }
            return ApiFootballPagedResult(true, list, currentPage, totalPages, rlRemaining, rlLimit)
        }

        fun parseTeamsResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballTeam> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballTeam>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val team = obj.optJSONObject("team") ?: continue
                val venue = obj.optJSONObject("venue")
                val id = team.optInt("id", -1)
                val name = team.optString("name", "").trim()
                if (id <= 0 || name.isEmpty()) continue
                list.add(
                    ApiFootballTeam(
                        id = id,
                        name = name,
                        code = team.optString("code", ""),
                        country = team.optString("country", ""),
                        venueName = venue?.optString("name", "").orEmpty()
                    )
                )
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseStandingsResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballStandingRow> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballStandingRow>()
            val standingsOuter = array.optJSONObject(0)?.optJSONObject("league")?.optJSONArray("standings")
            val group = standingsOuter?.optJSONArray(0)
            if (group != null) {
                for (i in 0 until group.length()) {
                    val row = group.optJSONObject(i) ?: continue
                    val teamName = row.optJSONObject("team")?.optString("name", "").orEmpty()
                    val all = row.optJSONObject("all")
                    list.add(
                        ApiFootballStandingRow(
                            rank = row.optInt("rank", i + 1),
                            teamName = teamName,
                            played = all?.optInt("played", 0) ?: 0,
                            win = all?.optInt("win", 0) ?: 0,
                            draw = all?.optInt("draw", 0) ?: 0,
                            lose = all?.optInt("lose", 0) ?: 0,
                            points = row.optInt("points", 0),
                            goalsDiff = row.optInt("goalsDiff", 0)
                        )
                    )
                }
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseFixtureStatsResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballFixtureStat> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballFixtureStat>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val teamName = obj.optJSONObject("team")?.optString("name", "").orEmpty()
                val statsArr = obj.optJSONArray("statistics")
                val statsMap = mutableMapOf<String, String>()
                if (statsArr != null) {
                    for (j in 0 until statsArr.length()) {
                        val s = statsArr.optJSONObject(j) ?: continue
                        val k = s.optString("type", "")
                        if (k.isNotEmpty() && !s.isNull("value")) {
                            statsMap[k] = s.optString("value", "")
                        }
                    }
                }
                if (teamName.isNotEmpty()) list.add(ApiFootballFixtureStat(teamName, statsMap))
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseFixtureEventsResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballMatchEvent> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballMatchEvent>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                list.add(
                    ApiFootballMatchEvent(
                        minute = obj.optJSONObject("time")?.optInt("elapsed", 0) ?: 0,
                        teamName = obj.optJSONObject("team")?.optString("name", "").orEmpty(),
                        playerName = obj.optJSONObject("player")?.optString("name", "").orEmpty(),
                        type = obj.optString("type", ""),
                        detail = obj.optString("detail", "")
                    )
                )
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseOddsResponse(jsonBody: String, rlRemaining: Int? = null, rlLimit: Int? = null): ApiFootballPagedResult<ApiFootballMarketOdd> {
            val root = JSONObject(jsonBody)
            val array = root.optJSONArray("response") ?: return ApiFootballPagedResult(true, emptyList(), 1, 1, rlRemaining, rlLimit)
            val list = mutableListOf<ApiFootballMarketOdd>()
            val bookmakers = array.optJSONObject(0)?.optJSONArray("bookmakers")
            if (bookmakers != null) {
                for (b in 0 until bookmakers.length()) {
                    val bm = bookmakers.optJSONObject(b) ?: continue
                    val bmName = bm.optString("name", "Bookmaker")
                    val bets = bm.optJSONArray("bets") ?: continue
                    for (k in 0 until bets.length()) {
                        val bet = bets.optJSONObject(k) ?: continue
                        val betName = bet.optString("name", "")
                        val valuesArr = bet.optJSONArray("values") ?: continue
                        val pairs = mutableListOf<Pair<String, Double>>()
                        for (v in 0 until valuesArr.length()) {
                            val valObj = valuesArr.optJSONObject(v) ?: continue
                            val odd = valObj.optString("odd", "").toDoubleOrNull() ?: continue
                            pairs.add(valObj.optString("value", "") to odd)
                        }
                        if (betName.isNotEmpty() && pairs.isNotEmpty()) {
                            list.add(ApiFootballMarketOdd(bmName, betName, pairs))
                        }
                    }
                }
            }
            return ApiFootballPagedResult(true, list, 1, 1, rlRemaining, rlLimit)
        }

        fun parseFixturesResponse(
            jsonBody: String,
            retrievedTimestamp: String,
            rlRemaining: Int? = null,
            rlLimit: Int? = null
        ): ApiFootballPagedResult<FixtureEntity> {
            val root = JSONObject(jsonBody)
            val paging = root.optJSONObject("paging")
            val currentPage = paging?.optInt("current", 1) ?: 1
            val totalPages = paging?.optInt("total", 1) ?: 1
            // Accept both the API-Football-compatible response envelope and
            // the public adapter's explicit fixtures field. Prefer a non-empty response.
            val responseArray = root.optJSONArray("response")
            val array = if (responseArray != null && responseArray.length() > 0) {
                responseArray
            } else {
                root.optJSONArray("fixtures") ?: responseArray
            } ?: return ApiFootballPagedResult(true, emptyList(), currentPage, totalPages, rlRemaining, rlLimit)

            val list = mutableListOf<FixtureEntity>()
            var invalidRecordCount = 0
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i)
                val fixtureObj = item?.optJSONObject("fixture")
                val leagueObj = item?.optJSONObject("league")
                val teamsObj = item?.optJSONObject("teams")
                if (item == null || fixtureObj == null || leagueObj == null || teamsObj == null) {
                    invalidRecordCount++
                    continue
                }
                val goalsObj = item.optJSONObject("goals")
                val scoreObj = item.optJSONObject("score")
                val htObj = scoreObj?.optJSONObject("halftime")

                val fxId = fixtureObj.optInt("id", -1)
                val homeName = teamsObj.optJSONObject("home")?.optString("name", "")?.trim().orEmpty()
                val awayName = teamsObj.optJSONObject("away")?.optString("name", "")?.trim().orEmpty()
                if (fxId <= 0 || homeName.isEmpty() || awayName.isEmpty()) continue

                val isoDate = fixtureObj.optString("date", "")
                val datePart = if (isoDate.length >= 10) isoDate.substring(0, 10) else ""
                val timePart = if (isoDate.length >= 16) "${isoDate.substring(11, 16)} UTC" else "TBD"
                val venue = fixtureObj.optJSONObject("venue")?.optString("name", "TBD")?.ifBlank { "TBD" } ?: "TBD"
                val shortStatus = fixtureObj.optJSONObject("status")?.optString("short", "NS") ?: "NS"
                val status = when (shortStatus) {
                    "FT", "AET", "PEN" -> "FINISHED"
                    "1H", "2H", "HT", "ET", "LIVE", "P" -> "LIVE"
                    "PST", "CANC", "ABD", "AWD", "WO" -> shortStatus
                    else -> "UPCOMING"
                }

                val scoreHome = if (goalsObj != null && !goalsObj.isNull("home")) goalsObj.optInt("home") else null
                val scoreAway = if (goalsObj != null && !goalsObj.isNull("away")) goalsObj.optInt("away") else null
                val htHome = if (htObj != null && !htObj.isNull("home")) htObj.optInt("home") else null
                val htAway = if (htObj != null && !htObj.isNull("away")) htObj.optInt("away") else null

                list.add(
                    FixtureEntity(
                        id = if (item.optString("_source", "API-Football v3") == "API-Football v3") "af-fx-$fxId" else "pub-${item.optString("_source").lowercase(Locale.US)}-$fxId",
                        competition = leagueObj.optString("name", "Unknown League"),
                        homeTeamName = homeName,
                        awayTeamName = awayName,
                        kickoffTime = timePart,
                        dateString = datePart,
                        status = status,
                        venue = venue,
                        // API-Football fixtures do not provide expected goals. Zero is an unavailable sentinel.
                        xGHome = 0.0,
                        xGAway = 0.0,
                        providerSource = item.optString("_source", "API-Football v3"),
                        providerFixtureId = fxId.toString(),
                        season = leagueObj.optInt("season", 0).takeIf { it > 0 }?.toString().orEmpty(),
                        country = leagueObj.optString("country", ""),
                        scoreHome = scoreHome,
                        scoreAway = scoreAway,
                        htScoreHome = htHome,
                        htScoreAway = htAway,
                        retrievedTimestamp = retrievedTimestamp,
                        isLiveData = true
                    )
                )
            }
            val shapeDiagnostic = if (array.length() > 0 && list.isEmpty()) {
                "Received ${array.length()} records but parsed zero fixtures; ${invalidRecordCount} records lacked the expected nested fixture/league/teams structure."
            } else null
            return ApiFootballPagedResult(
                isSuccess = shapeDiagnostic == null,
                items = list,
                currentPage = currentPage,
                totalPages = totalPages,
                rateLimitRemaining = rlRemaining,
                rateLimitLimit = rlLimit,
                errorStatus = if (shapeDiagnostic != null) ApiConnectionStatus.CONNECTION_ERROR else null,
                errorMessage = shapeDiagnostic
            )
        }

        fun canonicalize(raw: String): String =
            raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_')
    }
}
