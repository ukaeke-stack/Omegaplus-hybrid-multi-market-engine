package com.example.data.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FixtureEntity::class,
        PredictionEntity::class,
        CommandEntity::class,
        BookingEntity::class,
        AuditLogEntity::class,
        CompetitionEntity::class,
        HistoricalMatchEntity::class,
        ProviderStateEntity::class,
        ModelVersionEntity::class,
        TrainingJobEntity::class,
        SelectionBasketEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class OmegaDatabase : RoomDatabase() {
    abstract fun omegaDao(): OmegaDao

    companion object {
        @Volatile
        private var INSTANCE: OmegaDatabase? = null

        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx) == column) return true
                }
            }
            return false
        }

        private fun addColumnIfMissing(db: SupportSQLiteDatabase, table: String, column: String, sqlDef: String) {
            if (!hasColumn(db, table, column)) {
                db.execSQL("ALTER TABLE `$table` ADD COLUMN `$column` $sqlDef")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "predictions", "competition", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "predictions", "homeTeam", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "predictions", "awayTeam", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "predictions", "matchDate", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "predictions", "modelVersion", "TEXT NOT NULL DEFAULT 'v1.0'")
                addColumnIfMissing(db, "predictions", "sourceProvenance", "TEXT NOT NULL DEFAULT 'Poisson-DixonColes Engine'")
                addColumnIfMissing(db, "predictions", "creationTimestamp", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "predictions", "actualOutcome", "TEXT DEFAULT NULL")
                addColumnIfMissing(db, "predictions", "settlementStatus", "TEXT NOT NULL DEFAULT 'PENDING'")
                addColumnIfMissing(db, "predictions", "trainingEligibility", "INTEGER NOT NULL DEFAULT 1")

                db.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_fixtureId` ON `predictions` (`fixtureId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_settlementStatus` ON `predictions` (`settlementStatus`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_predictions_marketName` ON `predictions` (`marketName`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_fixtures_dateString` ON `fixtures` (`dateString`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_fixtures_competition` ON `fixtures` (`competition`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Extend fixtures table safely while preserving all existing records
                addColumnIfMissing(db, "fixtures", "providerSource", "TEXT NOT NULL DEFAULT 'seed'")
                addColumnIfMissing(db, "fixtures", "providerFixtureId", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "fixtures", "season", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "fixtures", "country", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "fixtures", "scoreHome", "INTEGER DEFAULT NULL")
                addColumnIfMissing(db, "fixtures", "scoreAway", "INTEGER DEFAULT NULL")
                addColumnIfMissing(db, "fixtures", "htScoreHome", "INTEGER DEFAULT NULL")
                addColumnIfMissing(db, "fixtures", "htScoreAway", "INTEGER DEFAULT NULL")
                addColumnIfMissing(db, "fixtures", "retrievedTimestamp", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "fixtures", "isLiveData", "INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_fixtures_providerSource_providerFixtureId` ON `fixtures` (`providerSource`, `providerFixtureId`)")

                // Competition registry
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `competitions` (
                        `id` TEXT NOT NULL,
                        `providerName` TEXT NOT NULL,
                        `providerLeagueId` TEXT NOT NULL,
                        `canonicalKey` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `country` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `season` TEXT NOT NULL,
                        `logoUrl` TEXT NOT NULL,
                        `syncEnabled` INTEGER NOT NULL,
                        `isWomen` INTEGER NOT NULL,
                        `isYouth` INTEGER NOT NULL,
                        `lastSyncedTimestamp` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_competitions_country` ON `competitions` (`country`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_competitions_canonicalKey` ON `competitions` (`canonicalKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_competitions_providerName_providerLeagueId` ON `competitions` (`providerName`, `providerLeagueId`)")

                // Historical match records with explicit chronology classification
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `historical_matches` (
                        `id` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `sourceRecordId` TEXT NOT NULL,
                        `competition` TEXT NOT NULL,
                        `country` TEXT NOT NULL,
                        `season` TEXT NOT NULL,
                        `homeTeam` TEXT NOT NULL,
                        `awayTeam` TEXT NOT NULL,
                        `matchDate` TEXT NOT NULL,
                        `kickoffTime` TEXT,
                        `halfTimeHome` INTEGER,
                        `halfTimeAway` INTEGER,
                        `fullTimeHome` INTEGER NOT NULL,
                        `fullTimeAway` INTEGER NOT NULL,
                        `cornersHome` INTEGER,
                        `cornersAway` INTEGER,
                        `yellowCardsHome` INTEGER,
                        `yellowCardsAway` INTEGER,
                        `redCardsHome` INTEGER,
                        `redCardsAway` INTEGER,
                        `sourceTimestamp` TEXT,
                        `importTimestamp` TEXT NOT NULL,
                        `dataQualityStatus` TEXT NOT NULL,
                        `chronologyStatus` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_historical_matches_matchDate` ON `historical_matches` (`matchDate`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_historical_matches_competition` ON `historical_matches` (`competition`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_historical_matches_chronologyStatus` ON `historical_matches` (`chronologyStatus`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_historical_matches_source_sourceRecordId` ON `historical_matches` (`source`, `sourceRecordId`)")

                // Provider health telemetry
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `provider_states` (
                        `providerName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `lastSuccessTimestamp` TEXT NOT NULL,
                        `lastError` TEXT NOT NULL,
                        `requestCount` INTEGER NOT NULL,
                        `rateLimitRemaining` INTEGER,
                        `rateLimitLimit` INTEGER,
                        `subscriptionPlan` TEXT NOT NULL,
                        `competitionsCount` INTEGER NOT NULL,
                        `fixturesCount` INTEGER NOT NULL,
                        `isPaused` INTEGER NOT NULL,
                        PRIMARY KEY(`providerName`)
                    )
                    """.trimIndent()
                )

                // Model version registry
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `model_versions` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `family` TEXT NOT NULL,
                        `version` TEXT NOT NULL,
                        `marketsSupported` TEXT NOT NULL,
                        `logLoss` REAL,
                        `brierScore` REAL,
                        `accuracy` REAL,
                        `calibrationError` REAL,
                        `datasetSize` INTEGER NOT NULL,
                        `eligibleTrainingRecords` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `trainedAt` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `isChampion` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                // Training jobs log
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `training_jobs` (
                        `id` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `startedAt` TEXT NOT NULL,
                        `finishedAt` TEXT,
                        `datasetVersion` TEXT NOT NULL,
                        `sampleCount` INTEGER NOT NULL,
                        `brierScore` REAL,
                        `logLoss` REAL,
                        `notes` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }


        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `selection_basket` (
                        `id` TEXT NOT NULL,
                        `fixtureId` TEXT NOT NULL,
                        `competition` TEXT NOT NULL,
                        `homeTeamId` TEXT NOT NULL,
                        `homeTeamName` TEXT NOT NULL,
                        `homeTeamShortName` TEXT NOT NULL,
                        `homeTeamLogoUrl` TEXT NOT NULL,
                        `homeTeamLeaguePosition` INTEGER NOT NULL,
                        `homeTeamFormCsv` TEXT NOT NULL,
                        `awayTeamId` TEXT NOT NULL,
                        `awayTeamName` TEXT NOT NULL,
                        `awayTeamShortName` TEXT NOT NULL,
                        `awayTeamLogoUrl` TEXT NOT NULL,
                        `awayTeamLeaguePosition` INTEGER NOT NULL,
                        `awayTeamFormCsv` TEXT NOT NULL,
                        `kickoffTime` TEXT NOT NULL,
                        `dateString` TEXT NOT NULL,
                        `fixtureStatus` TEXT NOT NULL,
                        `scoreHome` INTEGER,
                        `scoreAway` INTEGER,
                        `venue` TEXT NOT NULL,
                        `xGHome` REAL NOT NULL,
                        `xGAway` REAL NOT NULL,
                        `isLiveData` INTEGER NOT NULL,
                        `providerSource` TEXT NOT NULL,
                        `marketName` TEXT NOT NULL,
                        `selection` TEXT NOT NULL,
                        `probability` REAL NOT NULL,
                        `oddsDecimal` REAL NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `confidence` TEXT NOT NULL,
                        `predictionStatus` TEXT NOT NULL,
                        `settledResult` TEXT,
                        `selectedAt` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_selection_basket_fixtureId_marketName_selection` " +
                        "ON `selection_basket` (`fixtureId`, `marketName`, `selection`)"
                )
            }
        }

        fun getDatabase(context: Context): OmegaDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    OmegaDatabase::class.java,
                    "omegaplus_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
