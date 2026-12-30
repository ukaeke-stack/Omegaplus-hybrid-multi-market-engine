package com.example.data

import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OmegaAiRepository {
    private val generativeModel by lazy {
        try {
            Firebase.ai.generativeModel("gemini-2.5-flash")
        } catch (e: Exception) {
            null
        }
    }

    suspend fun generateMatchScoutingReport(
        homeTeam: String,
        awayTeam: String,
        competition: String,
        xGHome: Double,
        xGAway: Double
    ): String {
        return withContext(Dispatchers.IO) {
            val model = generativeModel ?: return@withContext buildFallbackReport(homeTeam, awayTeam, competition, xGHome, xGAway)
            try {
                val prompt = """
                    You are the senior tactical intelligence engine of OMEGAPLUS Hybrid Multi-Market Football Platform. 
                    Provide a professional tactical analysis and multi-market prediction insight for the match:
                    Match: $homeTeam vs $awayTeam
                    Competition: $competition
                    Home xG: $xGHome | Away xG: $xGAway
                    
                    Please structure your report into:
                    1. Tactical Matchup & Key Battles
                    2. Expected Match Flow & Tempo
                    3. Multi-Market Probability Insights (1X2, Over/Under 2.5, BTTS, Corners)
                    4. Statistical Confidence & Risk Assessment
                """.trimIndent()

                val response = model.generateContent(prompt)
                response.text ?: buildFallbackReport(homeTeam, awayTeam, competition, xGHome, xGAway)
            } catch (e: Exception) {
                buildFallbackReport(homeTeam, awayTeam, competition, xGHome, xGAway)
            }
        }
    }

    private fun buildFallbackReport(homeTeam: String, awayTeam: String, competition: String, xGHome: Double, xGAway: Double): String {
        val preds = com.example.intelligence.OmegaPredictionEngine.generatePredictions(xGHome, xGAway)
        val lines = preds.joinToString("\n") { p ->
            val pct = String.format(java.util.Locale.US, "%.1f%%", p.probability * 100.0)
            "- **${p.marketName} (${p.selection}):** $pct (fair odds ${p.oddsDecimal}, model: ${p.modelName})"
        }
        return """
            ### OMEGAPLUS Mathematical Summary (Generative AI Unavailable)
            
            **Note:** Narrative AI scouting (`Firebase.ai`) is not configured or unreachable in this build. No fabricated commentary or external ML ensemble output is shown.
            
            **Fixture:** $homeTeam vs $awayTeam ($competition)
            **Input Expected Goals:** $homeTeam ($xGHome) - $awayTeam ($xGAway)
            
            **On-Device Poisson / Dixon-Coles Derived Probabilities:**
            $lines
            
            *Non-goal markets (corners, cards, shots, 1H) require verified historical data and are intentionally omitted.*
        """.trimIndent()
    }
}
