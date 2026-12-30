package com.example.data.room

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OmegaDao {
    // Fixtures
    @Query("SELECT * FROM fixtures ORDER BY dateString ASC, kickoffTime ASC")
    fun getAllFixtures(): Flow<List<FixtureEntity>>

    @Query("SELECT * FROM fixtures WHERE id = :fixtureId LIMIT 1")
    suspend fun getFixtureById(fixtureId: String): FixtureEntity?

    @Query("SELECT * FROM fixtures WHERE status = 'FINISHED' AND scoreHome IS NOT NULL AND scoreAway IS NOT NULL")
    suspend fun getFinishedFixturesOnce(): List<FixtureEntity>

    @Query("SELECT COUNT(*) FROM fixtures")
    suspend fun getFixtureCount(): Int

    @Query("SELECT COUNT(*) FROM fixtures WHERE isLiveData = 1")
    suspend fun getLiveFixtureCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFixtures(fixtures: List<FixtureEntity>)

    // Predictions (append-only vault)
    @Query("SELECT * FROM predictions WHERE fixtureId = :fixtureId")
    suspend fun getPredictionsForFixture(fixtureId: String): List<PredictionEntity>

    @Query("SELECT * FROM predictions ORDER BY creationTimestamp DESC")
    fun getAllHistoricalPredictions(): Flow<List<PredictionEntity>>

    @Query("SELECT * FROM predictions WHERE settlementStatus = :status ORDER BY creationTimestamp DESC")
    fun getPredictionsBySettlement(status: String): Flow<List<PredictionEntity>>

    @Query("SELECT * FROM predictions WHERE settlementStatus = 'PENDING'")
    suspend fun getPendingPredictionsOnce(): List<PredictionEntity>

    @Query("SELECT COUNT(*) FROM predictions WHERE settlementStatus = 'PENDING'")
    suspend fun getPendingPredictionsCount(): Int

    @Query("SELECT COUNT(*) FROM predictions WHERE settlementStatus != 'PENDING'")
    suspend fun getSettledPredictionsCount(): Int

    @Query("SELECT COUNT(*) FROM predictions")
    suspend fun getPredictionCount(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPredictions(predictions: List<PredictionEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPrediction(prediction: PredictionEntity)

    @Query("UPDATE predictions SET actualOutcome = :outcome, settlementStatus = :status WHERE id = :predictionId AND settlementStatus = 'PENDING'")
    suspend fun settlePrediction(predictionId: String, outcome: String, status: String): Int


    // Selection Basket — persist full fixture and prediction snapshots.
    @Query("SELECT * FROM selection_basket ORDER BY selectedAt ASC")
    fun observeSelectionBasket(): Flow<List<SelectionBasketEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSelectionBasketItem(item: SelectionBasketEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSelectionBasketItems(items: List<SelectionBasketEntity>)

    @Query("DELETE FROM selection_basket WHERE id = :itemId")
    suspend fun deleteSelectionBasketItem(itemId: String)

    @Query("DELETE FROM selection_basket")
    suspend fun clearSelectionBasket()

    @androidx.room.Transaction
    suspend fun replaceSelectionBasket(items: List<SelectionBasketEntity>) {
        clearSelectionBasket()
        if (items.isNotEmpty()) upsertSelectionBasketItems(items)
    }

    // Commands
    @Query("SELECT * FROM commands ORDER BY timestamp DESC")
    fun getAllCommands(): Flow<List<CommandEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCommand(command: CommandEntity)

    // Bookings
    @Query("SELECT * FROM bookings ORDER BY timestamp DESC")
    fun getAllBookings(): Flow<List<BookingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooking(booking: BookingEntity)

    // Audit Logs
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 200")
    fun getAllAuditLogs(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(log: AuditLogEntity)

    // Competition Registry
    @Query("SELECT * FROM competitions ORDER BY country ASC, name ASC")
    fun getAllCompetitions(): Flow<List<CompetitionEntity>>

    @Query("SELECT * FROM competitions WHERE syncEnabled = 1")
    suspend fun getEnabledCompetitionsOnce(): List<CompetitionEntity>

    @Query("SELECT COUNT(*) FROM competitions")
    suspend fun getCompetitionCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCompetitions(competitions: List<CompetitionEntity>)

    @Query("UPDATE competitions SET syncEnabled = :enabled WHERE id = :id")
    suspend fun setCompetitionSyncEnabled(id: String, enabled: Boolean)

    @Query("UPDATE competitions SET lastSyncedTimestamp = :timestamp WHERE id = :id")
    suspend fun updateCompetitionLastSynced(id: String, timestamp: String)

    // Historical Matches
    @Query("SELECT * FROM historical_matches ORDER BY matchDate DESC LIMIT 250")
    fun getRecentHistoricalMatches(): Flow<List<HistoricalMatchEntity>>

    @Query("SELECT * FROM historical_matches ORDER BY matchDate ASC")
    suspend fun getAllHistoricalMatchesOnce(): List<HistoricalMatchEntity>

    @Query("SELECT COUNT(*) FROM historical_matches")
    suspend fun getHistoricalMatchCount(): Int

    @Query("SELECT COUNT(*) FROM historical_matches WHERE chronologyStatus = :status")
    suspend fun getHistoricalCountByStatus(status: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHistoricalMatches(matches: List<HistoricalMatchEntity>): List<Long>

    // Provider States
    @Query("SELECT * FROM provider_states ORDER BY providerName ASC")
    fun getAllProviderStates(): Flow<List<ProviderStateEntity>>

    @Query("SELECT * FROM provider_states WHERE providerName = :name LIMIT 1")
    suspend fun getProviderState(name: String): ProviderStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProviderState(state: ProviderStateEntity)

    @Query("UPDATE provider_states SET isPaused = :paused WHERE providerName = :name")
    suspend fun setProviderPaused(name: String, paused: Boolean)

    // Model Versions
    @Query("SELECT * FROM model_versions ORDER BY isChampion DESC, trainedAt DESC")
    fun getAllModelVersions(): Flow<List<ModelVersionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModelVersions(models: List<ModelVersionEntity>)

    @Query("UPDATE model_versions SET isChampion = 0, status = 'Archived' WHERE isChampion = 1 AND family = :family")
    suspend fun archiveCurrentChampion(family: String)

    // Training Jobs
    @Query("SELECT * FROM training_jobs ORDER BY startedAt DESC LIMIT 50")
    fun getAllTrainingJobs(): Flow<List<TrainingJobEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrainingJob(job: TrainingJobEntity)
}
