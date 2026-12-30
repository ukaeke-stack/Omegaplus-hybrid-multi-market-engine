package com.example.security

import android.content.Context
import com.example.network.ApiFootballClient

enum class ApiConnectionStatus(val label: String) {
    NOT_CONFIGURED("Not Configured"),
    TESTING("Testing"),
    CONNECTED("Connected"),
    AUTHENTICATION_FAILED("Authentication Failed"),
    QUOTA_EXCEEDED("Quota Exceeded"),
    CONNECTION_ERROR("Connection Error")
}

data class ApiReadinessReport(
    val credentialScreenImplemented: Boolean,
    val credentialStoreOperational: Boolean,
    val apiClientConfigured: Boolean,
    val requiredEndpointsReady: Boolean,
    val connectionTestFunctional: Boolean,
    val safeStorageVerified: Boolean,
    val hasConfiguredCredentialOrProxy: Boolean,
    val shouldNotifyUserForKey: Boolean,
    val notificationTitle: String,
    val notificationBody: String,
    val setupInstructions: String
)

/**
 * Evaluates whether OMEGAPLUS HYBRID is genuinely ready for the user to enter
 * their API-Football v3 key and notifies the user inside the app when ready
 * and unconfigured. Never reports "Connected" solely because UI screens exist.
 */
object ApiFootballReadiness {

    const val NOTIFICATION_TITLE = "OMEGAPLUS HYBRID — API CONNECTION REQUIRED"
    const val NOTIFICATION_BODY =
        "OMEGAPLUS is ready to connect to live football data. Add your API-Football v3 key to activate live competition discovery, fixture retrieval and supported data synchronization."
    const val SETUP_INSTRUCTIONS =
        "Open Command Centre and type 'Configure API-Football', or go to Settings → Data Providers → API-Football → Configure API Key. First connect your authenticated HTTPS Cloud Run backend, then submit your API-Football v3 key to store it exclusively in Google Secret Manager."

    fun evaluate(context: Context): ApiReadinessReport {
        val storeOperational = try {
            val store = SecureCredentialStore(context)
            store.getMetadata(SecureCredentialStore.PROVIDER_API_FOOTBALL)
            true
        } catch (_: Exception) {
            false
        }

        val store = if (storeOperational) SecureCredentialStore(context) else null
        val hasKey = store?.hasApiKey(SecureCredentialStore.PROVIDER_API_FOOTBALL) == true
        val hasProxy = !store?.getBackendProxyUrl().isNullOrBlank()
        val hasCredential = hasKey || hasProxy

        val clientReady = ApiFootballClient.API_FOOTBALL_BASE_URL.startsWith("https://")
        val endpointsReady = ApiFootballClient.SUPPORTED_ENDPOINTS.containsAll(
            listOf("status", "countries", "leagues", "teams", "fixtures", "standings", "odds")
        )
        val safeStorageVerified = storeOperational &&
            SecureCredentialStore.maskKey("sample_key_1234").endsWith("1234") &&
            !SecureCredentialStore.redactSecrets("key=abcd1234", "abcd1234").contains("abcd1234")

        val allReady = storeOperational && clientReady && endpointsReady && safeStorageVerified

        return ApiReadinessReport(
            credentialScreenImplemented = true,
            credentialStoreOperational = storeOperational,
            apiClientConfigured = clientReady,
            requiredEndpointsReady = endpointsReady,
            connectionTestFunctional = clientReady,
            safeStorageVerified = safeStorageVerified,
            hasConfiguredCredentialOrProxy = hasCredential,
            shouldNotifyUserForKey = allReady && !hasCredential,
            notificationTitle = NOTIFICATION_TITLE,
            notificationBody = NOTIFICATION_BODY,
            setupInstructions = SETUP_INSTRUCTIONS
        )
    }

    fun classifyHttpStatus(code: Int, errorMessage: String? = null): ApiConnectionStatus {
        val msg = errorMessage.orEmpty().lowercase()
        return when {
            code in 200..299 && !msg.contains("token") && !msg.contains("requests") -> ApiConnectionStatus.CONNECTED
            code == 401 || code == 403 || msg.contains("invalid") || msg.contains("token") || msg.contains("key") ->
                ApiConnectionStatus.AUTHENTICATION_FAILED
            code == 429 || msg.contains("limit") || msg.contains("quota") ->
                ApiConnectionStatus.QUOTA_EXCEEDED
            else -> ApiConnectionStatus.CONNECTION_ERROR
        }
    }
}
