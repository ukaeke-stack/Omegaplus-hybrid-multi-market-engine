package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.room.CommandEntity
import com.example.data.room.FixtureEntity
import com.example.data.room.OmegaDatabase
import com.example.data.room.PredictionEntity
import com.example.data.room.SelectionBasketEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OmegaDatabaseTest {

    private lateinit var database: OmegaDatabase

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, OmegaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun closeDb() {
        database.close()
    }

    @Test
    fun testFixtureAndPredictionInsertionAndQuery() = runBlocking {
        val dao = database.omegaDao()
        val fixture = FixtureEntity(
            id = "fx-test-1",
            competition = "Premier League",
            homeTeamName = "Arsenal",
            awayTeamName = "Chelsea",
            kickoffTime = "20:00",
            dateString = "2026-12-29",
            status = "UPCOMING",
            venue = "Emirates Stadium",
            xGHome = 1.95,
            xGAway = 1.10
        )
        dao.insertFixtures(listOf(fixture))

        val prediction = PredictionEntity(
            id = "pred-test-1",
            fixtureId = "fx-test-1",
            marketName = "Over/Under 2.5",
            selection = "Over 2.5 Goals",
            probability = 0.65,
            oddsDecimal = 1.68,
            modelName = "Poisson-DixonColes-v2.4",
            confidence = "High",
            status = "PENDING",
            competition = "Premier League",
            homeTeam = "Arsenal",
            awayTeam = "Chelsea",
            matchDate = "2026-12-29",
            modelVersion = "v2.4",
            sourceProvenance = "Poisson Engine",
            creationTimestamp = "2026-12-29 12:00:00",
            settlementStatus = "PENDING",
            trainingEligibility = true
        )
        dao.insertPrediction(prediction)

        val retrievedPredictions = dao.getPredictionsForFixture("fx-test-1")
        assertEquals(1, retrievedPredictions.size)
        assertEquals("Over 2.5 Goals", retrievedPredictions[0].selection)
        assertEquals(0.65, retrievedPredictions[0].probability, 0.001)

        val historical = dao.getAllHistoricalPredictions().first()
        assertTrue("Historical vault must contain prediction", historical.isNotEmpty())
    }


    private fun basketItem(id: String, market: String = "Over/Under 2.5") = SelectionBasketEntity(
        id = id,
        fixtureId = "fixture-1",
        competition = "Premier League",
        homeTeamId = "ars",
        homeTeamName = "Arsenal",
        homeTeamShortName = "ARS",
        homeTeamLogoUrl = "https://example.test/ars.png",
        homeTeamLeaguePosition = 1,
        homeTeamFormCsv = "W,D,W",
        awayTeamId = "che",
        awayTeamName = "Chelsea",
        awayTeamShortName = "CHE",
        awayTeamLogoUrl = "https://example.test/che.png",
        awayTeamLeaguePosition = 5,
        awayTeamFormCsv = "D,L,W",
        kickoffTime = "20:00",
        dateString = "2026-12-30",
        fixtureStatus = "UPCOMING",
        scoreHome = null,
        scoreAway = null,
        venue = "Emirates Stadium",
        xGHome = 1.8,
        xGAway = 1.2,
        isLiveData = true,
        providerSource = "api-football",
        marketName = market,
        selection = "Over 2.5 Goals",
        probability = 0.67,
        oddsDecimal = 1.42,
        modelName = "Poisson-DixonColes-v3.0",
        confidence = "High",
        predictionStatus = "PENDING",
        settledResult = null,
        selectedAt = "2026-12-30 10:00"
    )

    @Test
    fun selectionBasketSnapshotsPersistAndCanBeReplacedOrCleared() = runBlocking {
        val dao = database.omegaDao()
        dao.upsertSelectionBasketItem(basketItem("fixture-1|Over/Under 2.5|Over 2.5 Goals"))

        val saved = dao.observeSelectionBasket().first()
        assertEquals(1, saved.size)
        assertEquals("Arsenal", saved.first().homeTeamName)
        assertEquals("Chelsea", saved.first().awayTeamName)
        assertEquals("Over 2.5 Goals", saved.first().selection)
        assertEquals(1.8, saved.first().xGHome, 0.001)

        dao.replaceSelectionBasket(
            listOf(
                basketItem("fixture-1|Over/Under 2.5|Over 2.5 Goals"),
                basketItem("fixture-1|1X2|Over 2.5 Goals", "1X2")
            )
        )
        assertEquals(2, dao.observeSelectionBasket().first().size)

        dao.clearSelectionBasket()
        assertTrue(dao.observeSelectionBasket().first().isEmpty())
    }

    @Test
    fun testCommandPersistence() = runBlocking {
        val dao = database.omegaDao()
        val command = CommandEntity(
            id = "cmd-test-1",
            commandText = "Analyse Over 2.5 games",
            parsedIntent = "Over 2.5 Filter",
            timestamp = "2026-12-29 12:00",
            status = "Completed",
            resultsCount = 3,
            summary = "Success"
        )
        dao.insertCommand(command)

        val commands = dao.getAllCommands().first()
        assertEquals(1, commands.size)
        assertEquals("Analyse Over 2.5 games", commands[0].commandText)
    }
}
