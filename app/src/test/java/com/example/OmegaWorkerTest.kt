package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.room.OmegaDatabase
import com.example.security.SecureCredentialStore
import com.example.worker.OmegaSyncWorker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OmegaWorkerTest {

    @Test
    fun testOmegaSyncWorkerLogsSkippedHonestlyWhenUnconfigured() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        store.removeApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
        store.saveBackendProxyUrl("")

        val success = OmegaSyncWorker.performSynchronization(context)
        assertTrue("performSynchronization must return true when gracefully skipped", success)

        val database = OmegaDatabase.getDatabase(context)
        val logs = database.omegaDao().getAllAuditLogs().first()
        val syncLog = logs.firstOrNull { it.id.startsWith("sync-unconf-") }

        assertNotNull("Worker must write its own unconfigured-sync audit record", syncLog)
        assertTrue("Sync audit category must be identifiable", syncLog!!.category.contains("Sync"))
        assertEquals("Unconfigured sync must be recorded as skipped", "Skipped", syncLog.status)
    }
}
