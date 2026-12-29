package com.example.core.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local Android KeyStore AES-256-GCM encrypted vault for optional user-supplied API keys
 * (OpenAI, DeepSeek, Anthropic, Custom endpoints, AcoustID) and watermark secrets.
 * Keys are never stored in plaintext, never logged, and excluded from cloud backups.
 */
object SecureKeyVault {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "uao_api_key_vault_v1"
    private const val PREFS_NAME = "uao_secure_vault_enc"
    private const val META_PREFS_NAME = "uao_secure_vault_meta"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_PREFIX_SEP = ":"

    interface VaultKeyProvider {
        fun getOrCreateSecretKey(): SecretKey
    }

    private val defaultKeyProvider = object : VaultKeyProvider {
        override fun getOrCreateSecretKey(): SecretKey {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = ks.getKey(KEY_ALIAS, null)
            if (existing is SecretKey) return existing

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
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
    }

    @Volatile
    private var keyProvider: VaultKeyProvider = defaultKeyProvider

    @VisibleForTesting
    internal fun setKeyProviderForTesting(provider: VaultKeyProvider?) {
        keyProvider = provider ?: defaultKeyProvider
    }

    private fun getOrCreateKey(): SecretKey = keyProvider.getOrCreateSecretKey()

    fun storeSecret(context: Context, keyId: String, rawSecret: String): Boolean {
        val trimmed = rawSecret.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val metaPrefs = context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
        if (trimmed.isEmpty()) {
            prefs.edit { remove(keyId) }
            metaPrefs.edit {
                remove("${keyId}_mask")
                remove("${keyId}_updated")
            }
            return true
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
                IV_PREFIX_SEP +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs.edit { putString(keyId, encoded) }
            metaPrefs.edit {
                putString("${keyId}_mask", maskKey(trimmed))
                putLong("${keyId}_updated", System.currentTimeMillis())
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun rotateSecret(context: Context, keyId: String, newSecret: String): Boolean =
        storeSecret(context, keyId, newSecret)

    fun hasSecret(context: Context, keyId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(keyId, null).isNullOrBlank()
    }

    fun readSecret(context: Context, keyId: String): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(keyId, null) ?: return null
        val sep = stored.indexOf(IV_PREFIX_SEP)
        if (sep <= 0) return null
        return try {
            val iv = Base64.decode(stored.substring(0, sep), Base64.NO_WRAP)
            val data = Base64.decode(stored.substring(sep + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun maskedPreview(context: Context, keyId: String): String {
        if (!hasSecret(context, keyId)) return "Not configured"
        val metaPrefs = context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
        return metaPrefs.getString("${keyId}_mask", null) ?: "Configured (AES-256-GCM)"
    }

    fun lastUpdatedMs(context: Context, keyId: String): Long {
        val metaPrefs = context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
        return metaPrefs.getLong("${keyId}_updated", 0L)
    }

    fun clearSecret(context: Context, keyId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { remove(keyId) }
        context.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                remove("${keyId}_mask")
                remove("${keyId}_updated")
            }
    }

    fun maskKey(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return "Not configured"
        if (clean.length <= 6) return "••••••"
        return "${clean.take(3)}••••${clean.takeLast(3)}"
    }

    private val bearerRegex = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{8,}""")
    private val tokenPatternRegex = Regex("""\b(?:sk-[A-Za-z0-9_-]{8,}|AIza[A-Za-z0-9_-]{12,})""")

    fun redactSecrets(text: String, candidateSecrets: List<String?>): String {
        var sanitized = text
        candidateSecrets.filterNotNull().map { it.trim() }.filter { it.length >= 4 }.forEach { secret ->
            if (secret in sanitized) {
                sanitized = sanitized.replace(secret, "[REDACTED_KEY]")
            }
        }
        sanitized = bearerRegex.replace(sanitized, "Bearer [REDACTED_KEY]")
        sanitized = tokenPatternRegex.replace(sanitized, "[REDACTED_KEY]")
        return sanitized
    }
}
