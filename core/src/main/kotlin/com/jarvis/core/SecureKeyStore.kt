package com.jarvis.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encrypted storage for API keys.
 * Avoids deprecated EncryptedSharedPreferences while ensuring keys are never stored in plaintext.
 */
class SecureKeyStore(context: Context) {

    private val lock = Any()
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _hasApiKey = MutableStateFlow(getApiKey().isNotBlank())
    val hasApiKey: StateFlow<Boolean> = _hasApiKey.asStateFlow()

    fun saveApiKey(apiKey: String) {
        val trimmed = apiKey
            .replace("\r", "")
            .replace("\n", "")
            .trim()
            .removeSurrounding("\"")
            .removeSurrounding("'")
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return
        }
        synchronized(lock) {
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
                val iv = cipher.iv
                val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
                prefs.edit()
                    .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .apply()
                _hasApiKey.value = true
            } catch (t: Throwable) {
                JarvisLogger.e(TAG, "Failed to encrypt API key with AndroidKeyStore", t)
                throw IllegalStateException("Could not securely store API key on this device.", t)
            }
        }
    }

    fun getApiKey(): String = synchronized(lock) {
        val ivBase64 = prefs.getString(KEY_IV, null) ?: return ""
        val cipherBase64 = prefs.getString(KEY_CIPHERTEXT, null) ?: return ""
        return try {
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            val encrypted = Base64.decode(cipherBase64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (t: Throwable) {
            JarvisLogger.w(TAG, "Unable to decrypt stored API key; clearing corrupted entry", t)
            clearApiKeyLocked()
            ""
        }
    }

    fun getMaskedApiKey(): String {
        val key = getApiKey()
        if (key.isBlank()) return ""
        return if (key.length <= 12) {
            "••••••••"
        } else {
            "${key.take(8)}••••••••${key.takeLast(4)}"
        }
    }

    fun clearApiKey() = synchronized(lock) {
        clearApiKeyLocked()
    }

    private fun clearApiKeyLocked() {
        prefs.edit().remove(KEY_IV).remove(KEY_CIPHERTEXT).apply()
        _hasApiKey.value = false
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = runCatching { keyStore.getKey(KEY_ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing

        runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "SecureKeyStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "jarvis_openrouter_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "jarvis_secure_vault"
        private const val KEY_IV = "or_key_iv"
        private const val KEY_CIPHERTEXT = "or_key_ct"
    }
}
