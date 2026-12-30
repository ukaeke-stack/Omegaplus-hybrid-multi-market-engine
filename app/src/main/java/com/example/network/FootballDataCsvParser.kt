package com.example.network

import com.example.data.room.HistoricalMatchEntity
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

data class HistoricalImportSummary(
    val sourceName: String,
    val totalRowsSeen: Int,
    val validMatches: List<HistoricalMatchEntity>,
    val rejectedRows: Int,
    val statisticallyUsableCount: Int,
    val chronologicallyVerifiedCount: Int,
    val trainingEligibleCount: Int,
    val sha256Hex: String? = null,
    val sourceVersion: String = "user-imported",
    val originalFilename: String = "",
    val duplicateCount: Int = 0
)

/**
 * Parses genuine Football-Data.co.uk historical CSV files and World Football Data (WFD)
 * CSV/ZIP archives without fabricating missing kickoff times or timestamps.
 */
object FootballDataCsvParser {

    const val STATUS_IMPORTED_ONLY = "IMPORTED_ONLY"
    const val STATUS_STATISTICALLY_USABLE = "STATISTICALLY_USABLE"
    const val STATUS_CHRONOLOGICALLY_VERIFIED = "CHRONOLOGICALLY_VERIFIED"
    const val STATUS_TRAINING_ELIGIBLE = "TRAINING_ELIGIBLE"

    fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun parseCsv(
        csvContent: String,
        sourceName: String,
        defaultCompetition: String = "Unknown",
        defaultSeason: String = ""
    ): HistoricalImportSummary {
        val lines = csvContent.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 2) {
            return HistoricalImportSummary(sourceName, 0, emptyList(), 0, 0, 0, 0)
        }

        val headers = splitCsvLine(lines.first()).map { it.trim().removePrefix("\uFEFF") }
        val headerMap = headers.withIndex().associate { (idx, name) -> name.lowercase(Locale.US) to idx }

        val importTimestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val valid = mutableListOf<HistoricalMatchEntity>()
        var rejected = 0
        var statUsable = 0
        var chronoVerified = 0
        var trainEligible = 0

        for (line in lines.drop(1)) {
            val cols = splitCsvLine(line)
            fun col(vararg aliases: String): String? {
                for (alias in aliases) {
                    val idx = headerMap[alias.lowercase(Locale.US)]
                    if (idx != null && idx < cols.size) {
                        val v = cols[idx].trim()
                        if (v.isNotEmpty()) return v
                    }
                }
                return null
            }

            val home = col("HomeTeam", "home_team", "Home", "team_home")
            val away = col("AwayTeam", "away_team", "Away", "team_away")
            val rawDate = col("Date", "match_date", "date")
            val ftHome = col("FTHG", "home_score", "HG", "ft_home")?.toIntOrNull()
            val ftAway = col("FTAG", "away_score", "AG", "ft_away")?.toIntOrNull()

            if (home == null || away == null || rawDate == null || ftHome == null || ftAway == null || ftHome < 0 || ftAway < 0) {
                rejected++
                continue
            }

            val normalizedDate = normalizeDate(rawDate)
            if (normalizedDate == null) {
                rejected++
                continue
            }

            val kickoff = col("Time", "kickoff_time", "kickoff")
            val comp = col("Div", "competition", "tournament", "league") ?: defaultCompetition
            val country = col("country", "nation") ?: inferCountryFromDiv(comp)
            val season = col("season") ?: defaultSeason.ifBlank { inferSeason(normalizedDate) }
            val recordId = col("match_id", "id") ?: "${ApiFootballClient.canonicalize(comp)}_${normalizedDate}_${ApiFootballClient.canonicalize(home)}_vs_${ApiFootballClient.canonicalize(away)}"

            val htHome = col("HTHG", "ht_home", "half_time_home")?.toIntOrNull()
            val htAway = col("HTAG", "ht_away", "half_time_away")?.toIntOrNull()
            val hc = col("HC", "home_corners")?.toIntOrNull()
            val ac = col("AC", "away_corners")?.toIntOrNull()
            val hy = col("HY", "home_yellow_cards")?.toIntOrNull()
            val ay = col("AY", "away_yellow_cards")?.toIntOrNull()
            val hr = col("HR", "home_red_cards")?.toIntOrNull()
            val ar = col("AR", "away_red_cards")?.toIntOrNull()
            val srcTs = col("source_timestamp", "updated_at")

            // Never invent missing kickoff times; only mark TRAINING_ELIGIBLE when precise kickoff time exists.
            val chronology = if (!kickoff.isNullOrBlank()) {
                chronoVerified++
                trainEligible++
                STATUS_TRAINING_ELIGIBLE
            } else {
                statUsable++
                STATUS_STATISTICALLY_USABLE
            }

            val id = "${ApiFootballClient.canonicalize(sourceName)}:$recordId"
            valid.add(
                HistoricalMatchEntity(
                    id = id,
                    source = sourceName,
                    sourceRecordId = recordId,
                    competition = comp,
                    country = country,
                    season = season,
                    homeTeam = home,
                    awayTeam = away,
                    matchDate = normalizedDate,
                    kickoffTime = kickoff,
                    halfTimeHome = htHome,
                    halfTimeAway = htAway,
                    fullTimeHome = ftHome,
                    fullTimeAway = ftAway,
                    cornersHome = hc,
                    cornersAway = ac,
                    yellowCardsHome = hy,
                    yellowCardsAway = ay,
                    redCardsHome = hr,
                    redCardsAway = ar,
                    sourceTimestamp = srcTs,
                    importTimestamp = importTimestamp,
                    dataQualityStatus = "VALIDATED",
                    chronologyStatus = chronology
                )
            )
        }

        return HistoricalImportSummary(
            sourceName = sourceName,
            totalRowsSeen = lines.size - 1,
            validMatches = valid,
            rejectedRows = rejected,
            statisticallyUsableCount = statUsable,
            chronologicallyVerifiedCount = chronoVerified,
            trainingEligibleCount = trainEligible
        )
    }

    fun parseZipStream(inputStream: InputStream, sourceName: String): HistoricalImportSummary {
        val rawBytes = inputStream.readBytes()
        val sha256 = computeSha256(rawBytes)
        val combinedMatches = mutableListOf<HistoricalMatchEntity>()
        var totalRows = 0
        var totalRejected = 0
        var statCount = 0
        var chronoCount = 0
        var trainCount = 0

        ZipInputStream(rawBytes.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.endsWith(".csv", ignoreCase = true)) {
                    val text = BufferedReader(InputStreamReader(zis, Charsets.UTF_8)).readText()
                    val parsed = parseCsv(
                        csvContent = text,
                        sourceName = sourceName,
                        defaultCompetition = entry.name.substringAfterLast('/').removeSuffix(".csv")
                    )
                    totalRows += parsed.totalRowsSeen
                    totalRejected += parsed.rejectedRows
                    statCount += parsed.statisticallyUsableCount
                    chronoCount += parsed.chronologicallyVerifiedCount
                    trainCount += parsed.trainingEligibleCount
                    combinedMatches.addAll(parsed.validMatches)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        return HistoricalImportSummary(
            sourceName = sourceName,
            totalRowsSeen = totalRows,
            validMatches = combinedMatches,
            rejectedRows = totalRejected,
            statisticallyUsableCount = statCount,
            chronologicallyVerifiedCount = chronoCount,
            trainingEligibleCount = trainCount,
            sha256Hex = sha256
        )
    }

    private fun splitCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.clear()
                }
                else -> sb.append(ch)
            }
        }
        result.add(sb.toString())
        return result
    }

    private fun normalizeDate(raw: String): String? {
        val trimmed = raw.trim()
        if (Regex("^\\d{4}-\\d{2}-\\d{2}").matches(trimmed)) {
            return trimmed.substring(0, 10)
        }
        val patterns = listOf("dd/MM/yyyy", "dd/MM/yy", "MM/dd/yyyy", "yyyy/MM/dd")
        val out = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
                val parsed = parser.parse(trimmed) ?: continue
                return out.format(parsed)
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun inferSeason(isoDate: String): String {
        val year = isoDate.take(4).toIntOrNull() ?: return ""
        val month = isoDate.drop(5).take(2).toIntOrNull() ?: 8
        return if (month >= 7) "$year-${year + 1}" else "${year - 1}-$year"
    }

    private fun inferCountryFromDiv(div: String): String = when (div.uppercase(Locale.US)) {
        "E0", "E1", "E2", "E3", "EC" -> "England"
        "SC0", "SC1", "SC2", "SC3" -> "Scotland"
        "SP1", "SP2" -> "Spain"
        "D1", "D2" -> "Germany"
        "I1", "I2" -> "Italy"
        "F1", "F2" -> "France"
        "N1" -> "Netherlands"
        "P1" -> "Portugal"
        "B1" -> "Belgium"
        "T1" -> "Turkey"
        "G1" -> "Greece"
        else -> ""
    }
}
