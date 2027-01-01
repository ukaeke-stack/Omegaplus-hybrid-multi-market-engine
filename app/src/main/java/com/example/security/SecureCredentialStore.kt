package com.example.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ProviderCredentialMetadata(
    val providerId: String,
    val hasKey: Boolean,
    val maskedPreview: String?,
    val storageMode: String,
    val lastSuccessTimestamp: String?,
    val lastError: String?,
    val subscriptionPlan: String?,
    val accountActive: Boolean?,
    val rateLimitRemaining: Int?,
    val rateLimitLimit: Int?,
    val requestsToday: Int?
)

/**
 * Backend-first credential helper using Android Keystore-backed AES-256-GCM encryption.
 *
 * Architecture:
 * - API-Football v3 credentials are owned by the authenticated HTTPS backend vault.
 *   New API-Football keys must NOT be permanently stored on Android.
 * - Local Keystore storage is retained primarily for [PROVIDER_BACKEND_TOKEN] (the
 *   admin/session bearer token) and one-way migration/removal of any legacy local
 *   [PROVIDER_API_FOOTBALL] key.
 * - Never logs, prints, or stores plaintext credentials in Room, audit logs, or backups.
 */
class SecureCredentialStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val useKeystore: Boolean = isAndroidKeystoreAvailable()

    private fun isAndroidKeystoreAvailable(): Boolean {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun getOrCreateKeystoreSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun saveApiKey(providerId: String, rawKey: String): Boolean {
        // Security requirement: API-Football API keys must NEVER be stored on Android
        // (SharedPreferences, Keystore, Room, logs, or backups). They belong exclusively
        // in Google Secret Manager behind the authenticated Cloud Run backend.
        if (providerId == PROVIDER_API_FOOTBALL) {
            return false
        }
        val sanitized = rawKey.trim()
        if (sanitized.length < 8) return false

        return try {
            val masked = maskKey(sanitized)
            if (useKeystore) {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreSecretKey())
                val iv = cipher.iv
                val encrypted = cipher.doFinal(sanitized.toByteArray(StandardCharsets.UTF_8))
                prefs.edit {
                    putString(keyCiphertext(providerId), Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    putString(keyIv(providerId), Base64.encodeToString(iv, Base64.NO_WRAP))
                    putString(keyMasked(providerId), masked)
                    putString(keyStorageMode(providerId), STORAGE_MODE_KEYSTORE)
                    remove(keyFallback(providerId))
                }
            } else {
                // Only reached in local JVM unit tests where AndroidKeyStore provider is unavailable.
                val encoded = Base64.encodeToString(sanitized.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                prefs.edit {
                    putString(keyFallback(providerId), encoded)
                    putString(keyMasked(providerId), masked)
                    putString(keyStorageMode(providerId), STORAGE_MODE_JVM_TEST)
                    remove(keyCiphertext(providerId))
                    remove(keyIv(providerId))
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getApiKey(providerId: String): String? {
        return try {
            if (useKeystore) {
                val ctB64 = prefs.getString(keyCiphertext(providerId), null) ?: return null
                val ivB64 = prefs.getString(keyIv(providerId), null) ?: return null
                val ciphertext = Base64.decode(ctB64, Base64.NO_WRAP)
                val iv = Base64.decode(ivB64, Base64.NO_WRAP)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreSecretKey(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            } else {
                val encoded = prefs.getString(keyFallback(providerId), null) ?: return null
                String(Base64.decode(encoded, Base64.NO_WRAP), StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun hasApiKey(providerId: String): Boolean {
        return prefs.contains(keyMasked(providerId)) &&
            (prefs.contains(keyCiphertext(providerId)) || prefs.contains(keyFallback(providerId)))
    }

    fun getMaskedPreview(providerId: String): String? {
        return prefs.getString(keyMasked(providerId), null)
    }

    fun removeApiKey(providerId: String) {
        prefs.edit {
            remove(keyCiphertext(providerId))
            remove(keyIv(providerId))
            remove(keyFallback(providerId))
            remove(keyMasked(providerId))
            remove(keyStorageMode(providerId))
            remove(keyLastSuccess(providerId))
            remove(keyLastError(providerId))
            remove(keyPlan(providerId))
            remove(keyAccountActive(providerId))
            remove(keyRateRemaining(providerId))
            remove(keyRateLimit(providerId))
            remove(keyRequestsToday(providerId))
        }
    }

    fun updateProviderTelemetry(
        providerId: String,
        lastSuccessTimestamp: String? = null,
        lastError: String? = null,
        subscriptionPlan: String? = null,
        accountActive: Boolean? = null,
        rateLimitRemaining: Int? = null,
        rateLimitLimit: Int? = null,
        requestsToday: Int? = null
    ) {
        prefs.edit {
            if (lastSuccessTimestamp != null) putString(keyLastSuccess(providerId), lastSuccessTimestamp)
            if (lastError != null) {
                putString(keyLastError(providerId), redactSecrets(lastError, getApiKey(providerId)))
            } else if (lastSuccessTimestamp != null) {
                remove(keyLastError(providerId))
            }
            if (subscriptionPlan != null) putString(keyPlan(providerId), subscriptionPlan)
            if (accountActive != null) putBoolean(keyAccountActive(providerId), accountActive)
            if (rateLimitRemaining != null) putInt(keyRateRemaining(providerId), rateLimitRemaining)
            if (rateLimitLimit != null) putInt(keyRateLimit(providerId), rateLimitLimit)
            if (requestsToday != null) putInt(keyRequestsToday(providerId), requestsToday)
        }
    }

    fun getMetadata(providerId: String): ProviderCredentialMetadata {
        val hasKey = hasApiKey(providerId)
        val hasProxy = !getBackendProxyUrl().isNullOrBlank()
        val mode = when {
            hasProxy -> "HTTPS Backend Proxy Configured"
            hasKey -> prefs.getString(keyStorageMode(providerId), STORAGE_MODE_KEYSTORE) ?: STORAGE_MODE_KEYSTORE
            else -> "Not Configured"
        }
        return ProviderCredentialMetadata(
            providerId = providerId,
            hasKey = hasKey,
            maskedPreview = getMaskedPreview(providerId),
            storageMode = mode,
            lastSuccessTimestamp = prefs.getString(keyLastSuccess(providerId), null),
            lastError = prefs.getString(keyLastError(providerId), null),
            subscriptionPlan = prefs.getString(keyPlan(providerId), null),
            accountActive = if (prefs.contains(keyAccountActive(providerId))) prefs.getBoolean(keyAccountActive(providerId), false) else null,
            rateLimitRemaining = if (prefs.contains(keyRateRemaining(providerId))) prefs.getInt(keyRateRemaining(providerId), -1).takeIf { it >= 0 } else null,
            rateLimitLimit = if (prefs.contains(keyRateLimit(providerId))) prefs.getInt(keyRateLimit(providerId), -1).takeIf { it >= 0 } else null,
            requestsToday = if (prefs.contains(keyRequestsToday(providerId))) prefs.getInt(keyRequestsToday(providerId), -1).takeIf { it >= 0 } else null
        )
    }

    /**
     * Optional HTTPS backend proxy & ML training service URL. Rejected if non-HTTPS.
     */
    fun saveBackendProxyUrl(url: String): Boolean {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            prefs.edit { remove(KEY_BACKEND_PROXY_URL) }
            return true
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        prefs.edit { putString(KEY_BACKEND_PROXY_URL, trimmed) }
        return true
    }

    fun getBackendProxyUrl(): String? = prefs.getString(KEY_BACKEND_PROXY_URL, null) ?: DEFAULT_BACKEND_BASE_URL

    fun saveBackendAuthToken(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            removeApiKey(PROVIDER_BACKEND_TOKEN)
            return true
        }
        return saveApiKey(PROVIDER_BACKEND_TOKEN, trimmed)
    }

    fun getBackendAuthToken(): String? = getApiKey(PROVIDER_BACKEND_TOKEN)

    companion object {
        const val PROVIDER_API_FOOTBALL = "api_football_v3"
        const val PROVIDER_BACKEND_TOKEN = "omega_backend_token"
        const val DEFAULT_BACKEND_BASE_URL = "https://omegaplus-hybrid-backend-g57z.onrender.com"
        const val STORAGE_MODE_KEYSTORE = "Android Keystore (AES-256-GCM Local)"
        const val STORAGE_MODE_JVM_TEST = "JVM Test Store"

        private const val PREFS_NAME = "omegaplus_secure_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "omegaplus_cred_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BACKEND_PROXY_URL = "backend_proxy_url"

        fun maskKey(raw: String): String {
            val clean = raw.trim()
            if (clean.length <= 4) return "••••"
            return "••••••••" + clean.takeLast(4)
        }

        fun redactSecrets(message: String, secret: String?): String {
            if (secret.isNullOrBlank() || secret.length < 4) return message
            return message.replace(secret, "[REDACTED]")
        }

        private fun keyCiphertext(p: String) = "${p}_ct"
        private fun keyIv(p: String) = "${p}_iv"
        private fun keyFallback(p: String) = "${p}_jvm_b64"
        private fun keyMasked(p: String) = "${p}_masked"
        private fun keyStorageMode(p: String) = "${p}_mode"
        private fun keyLastSuccess(p: String) = "${p}_last_ok"
        private fun keyLastError(p: String) = "${p}_last_err"
        private fun keyPlan(p: String) = "${p}_plan"
        private fun keyAccountActive(p: String) = "${p}_active"
        private fun keyRateRemaining(p: String) = "${p}_rl_rem"
        private fun keyRateLimit(p: String) = "${p}_rl_lim"
        private fun keyRequestsToday(p: String) = "${p}_req_today"
    }
}
