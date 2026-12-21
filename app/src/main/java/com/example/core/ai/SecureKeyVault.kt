package com.example.core.ai

import android.content.Context
import androidx.core.content.edit
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local Android KeyStore AES-256-GCM encrypted vault for optional user-supplied API keys
 * (OpenAI, Anthropic, AcoustID, custom remote endpoints).
 * Keys are never stored in plaintext, never logged, and excluded from cloud backups.
 */
object SecureKeyVault {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "uao_api_key_vault_v1"
    private const val PREFS_NAME = "uao_secure_vault_enc"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_PREFIX_SEP = ":"

    private fun getOrCreateKey(): SecretKey {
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

    fun storeSecret(context: Context, keyId: String, rawSecret: String): Boolean {
        val trimmed = rawSecret.trim()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (trimmed.isEmpty()) {
            prefs.edit { remove(keyId) }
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
            true
        } catch (_: Exception) {
            false
        }
    }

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

    fun clearSecret(context: Context, keyId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { remove(keyId) }
    }

    fun maskKey(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return "Not configured"
        if (clean.length <= 6) return "••••••"
        return "${clean.take(3)}••••${clean.takeLast(3)}"
    }
}
