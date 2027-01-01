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
    fun testOmegaSyncWorkerHasCentralBackendWithoutUserConfiguration() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureCredentialStore(context)
        store.removeApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL)
        store.saveBackendProxyUrl("")

        assertEquals(SecureCredentialStore.DEFAULT_BACKEND_BASE_URL, store.getBackendProxyUrl())
        assertTrue("New installs must have an HTTPS public fixture endpoint", store.getBackendProxyUrl().orEmpty().startsWith("https://"))

    }
}
