package com.daylens.ai.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/AndroidKeyStore-backed AES-256-GCM encrypted store for user API keys,
 * OAuth tokens, and salted PIN hashes. Never exports secrets to JSON backups or logs.
 */
class KeystoreSecretStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun setGeminiApiKey(key: String) = putEncrypted(KEY_GEMINI_API, key.trim())
    fun getGeminiApiKey(): String = getDecrypted(KEY_GEMINI_API)

    fun setOpenAiApiKey(key: String) = putEncrypted(KEY_OPENAI_API, key.trim())
    fun getOpenAiApiKey(): String = getDecrypted(KEY_OPENAI_API)

    fun setDriveAccessToken(token: String, expiryEpochMs: Long) {
        putEncrypted(KEY_DRIVE_TOKEN, token)
        prefs.edit().putLong(KEY_DRIVE_EXPIRY, expiryEpochMs).apply()
    }

    fun getValidDriveAccessToken(): String? {
        val expiry = prefs.getLong(KEY_DRIVE_EXPIRY, 0L)
        if (System.currentTimeMillis() >= expiry - 60_000L) return null
        return getDecrypted(KEY_DRIVE_TOKEN).takeIf { it.isNotBlank() }
    }

    fun clearDriveToken() {
        prefs.edit().remove(KEY_DRIVE_TOKEN).remove(KEY_DRIVE_EXPIRY).apply()
    }

    fun setPin(pin: String) {
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        val hash = hashPin(pin, saltBytes)
        putEncrypted(KEY_PIN_HASH, "$saltB64:$hash")
    }

    fun hasPinConfigured(): Boolean = getDecrypted(KEY_PIN_HASH).contains(":")

    fun verifyPin(pin: String): Boolean {
        val stored = getDecrypted(KEY_PIN_HASH)
        if (!stored.contains(":")) return false
        val parts = stored.split(":", limit = 2)
        val salt = Base64.decode(parts[0], Base64.NO_WRAP)
        val expectedHash = parts[1]
        return MessageDigest.isEqual(
            hashPin(pin, salt).toByteArray(Charsets.UTF_8),
            expectedHash.toByteArray(Charsets.UTF_8)
        )
    }

    fun clearPin() {
        prefs.edit().remove(KEY_PIN_HASH).apply()
    }

    private fun hashPin(pin: String, salt: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        val hashed = digest.digest(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(hashed, Base64.NO_WRAP)
    }

    private fun putEncrypted(prefKey: String, plaintext: String) {
        if (plaintext.isEmpty()) {
            prefs.edit().remove(prefKey).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val payload = Base64.encodeToString(iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        prefs.edit().putString(prefKey, payload).apply()
    }

    private fun getDecrypted(prefKey: String): String {
        val payload = prefs.getString(prefKey, null) ?: return ""
        val parts = payload.split(".", limit = 2)
        if (parts.size != 2) return ""
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "daylens_ai_master_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "daylens_secure_vault"

        private const val KEY_GEMINI_API = "enc_gemini_api_key"
        private const val KEY_OPENAI_API = "enc_openai_api_key"
        private const val KEY_DRIVE_TOKEN = "enc_drive_token"
        private const val KEY_DRIVE_EXPIRY = "drive_token_expiry_ms"
        private const val KEY_PIN_HASH = "enc_pin_hash"
    }
}
