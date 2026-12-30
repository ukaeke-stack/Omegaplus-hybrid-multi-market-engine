package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.room.OmegaDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OmegaDatabaseMigrationTest {

    @Test
    fun testMigration1To2To3PreservesDataAndCreatesV3Tables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_v3_db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE `fixtures` (`id` TEXT NOT NULL, `competition` TEXT NOT NULL, `homeTeamName` TEXT NOT NULL, `awayTeamName` TEXT NOT NULL, `kickoffTime` TEXT NOT NULL, `dateString` TEXT NOT NULL, `status` TEXT NOT NULL, `venue` TEXT NOT NULL, `xGHome` REAL NOT NULL, `xGAway` REAL NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `predictions` (`id` TEXT NOT NULL, `fixtureId` TEXT NOT NULL, `marketName` TEXT NOT NULL, `selection` TEXT NOT NULL, `probability` REAL NOT NULL, `oddsDecimal` REAL NOT NULL, `modelName` TEXT NOT NULL, `confidence` TEXT NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `commands` (`id` TEXT NOT NULL, `commandText` TEXT NOT NULL, `parsedIntent` TEXT NOT NULL, `timestamp` TEXT NOT NULL, `status` TEXT NOT NULL, `resultsCount` INTEGER NOT NULL, `summary` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `bookings` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `bookmaker` TEXT NOT NULL, `selectionsCount` INTEGER NOT NULL, `combinedOdds` REAL NOT NULL, `timestamp` TEXT NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE TABLE `audit_logs` (`id` TEXT NOT NULL, `timestamp` TEXT NOT NULL, `category` TEXT NOT NULL, `action` TEXT NOT NULL, `operator` TEXT NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`id`))")

                    db.execSQL("INSERT INTO `fixtures` VALUES ('f1', 'Premier League', 'Arsenal', 'Chelsea', '15:00', '2026-12-29', 'UPCOMING', 'Emirates', 1.8, 1.1)")
                    db.execSQL("INSERT INTO `commands` VALUES ('c1', 'Analyse games', 'Intent', '2026-12-29', 'Success', 3, 'Summary')")
                    db.execSQL("INSERT INTO `predictions` VALUES ('p1', 'f1', '1X2', 'Home Win', 0.55, 1.85, 'Model1', 'High', 'PENDING')")
                    db.execSQL("INSERT INTO `bookings` VALUES ('b1', 'LOCAL-1234', 'Local Share', 2, 3.5, '2026-12-29', 'Active')")
                    db.execSQL("INSERT INTO `audit_logs` VALUES ('a1', '2026-12-29', 'Sync', 'Started', 'user', 'OK')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase

        // Run v1 -> v2 -> v3 migrations sequentially
        OmegaDatabase.MIGRATION_1_2.migrate(db)
        OmegaDatabase.MIGRATION_2_3.migrate(db)

        // Verify v1 rows survived
        db.query("SELECT id, marketName, selection, competition, settlementStatus FROM predictions WHERE id = 'p1'").use { c ->
            assertTrue("Prediction record must survive v1->v2->v3", c.moveToFirst())
            assertEquals("1X2", c.getString(1))
            assertEquals("PENDING", c.getString(4))
        }
        db.query("SELECT id, providerSource, isLiveData FROM fixtures WHERE id = 'f1'").use { c ->
            assertTrue("Fixture record must survive v1->v2->v3", c.moveToFirst())
            assertEquals("seed", c.getString(1))
            assertEquals(0, c.getInt(2))
        }
        db.query("SELECT COUNT(*) FROM commands").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM bookings").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM audit_logs").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
        }

        // Verify all 5 new v3 tables exist and are queryable
        val newTables = listOf("competitions", "historical_matches", "provider_states", "model_versions", "training_jobs")
        for (table in newTables) {
            db.query("SELECT COUNT(*) FROM `$table`").use { c ->
                assertTrue("Table $table must exist after MIGRATION_2_3", c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }

        db.close()
    }
}
