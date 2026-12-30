package com.example.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class FootballDataLeagueCsv(
    val divisionCode: String,
    val displayName: String,
    val country: String
)

/**
 * Fetches publicly documented Football-Data.co.uk historical CSV files over HTTPS.
 * Gracefully reports HTTP/network failures without fabricating records.
 */
class FootballDataSyncHelper(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    val supportedLeagues = listOf(
        FootballDataLeagueCsv("E0", "Premier League", "England"),
        FootballDataLeagueCsv("E1", "Championship", "England"),
        FootballDataLeagueCsv("SP1", "La Liga", "Spain"),
        FootballDataLeagueCsv("D1", "Bundesliga", "Germany"),
        FootballDataLeagueCsv("I1", "Serie A", "Italy"),
        FootballDataLeagueCsv("F1", "Ligue 1", "France"),
        FootballDataLeagueCsv("N1", "Eredivisie", "Netherlands"),
        FootballDataLeagueCsv("P1", "Primeira Liga", "Portugal")
    )

    suspend fun fetchSeasonCsv(
        league: FootballDataLeagueCsv,
        seasonCode: String = "2425"
    ): Result<HistoricalImportSummary> = withContext(Dispatchers.IO) {
        val url = "https://www.football-data.co.uk/mmz4281/$seasonCode/${league.divisionCode}.csv"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/csv")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${response.code} fetching ${league.divisionCode} ($seasonCode)")
                    )
                }
                val bytes = response.body?.bytes()
                    ?: return@withContext Result.failure(IllegalStateException("Empty CSV response"))
                val sha = FootballDataCsvParser.computeSha256(bytes)
                val parsed = FootballDataCsvParser.parseCsv(
                    csvContent = bytes.toString(Charsets.UTF_8),
                    sourceName = "FOOTBALL_DATA_CO_UK_${seasonCode}_${league.divisionCode}",
                    defaultCompetition = league.displayName,
                    defaultSeason = seasonCode
                ).copy(sha256Hex = sha)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
