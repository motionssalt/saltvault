package com.motionssalt.saltvault.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { DARK, LIGHT, SYSTEM }

/**
 * Hardware-backed Android Keystore (AES-256-GCM) storage for sensitive values:
 * admin Bearer token, Telegram API ID/hash (fetched from Worker after admin auth),
 * and TDLib's local database encryption key.
 */
class SecureStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return "v1:${Base64.encodeToString(iv, Base64.NO_WRAP)}:${Base64.encodeToString(ct, Base64.NO_WRAP)}"
    }

    private fun decrypt(encoded: String): String? {
        val parts = encoded.split(':')
        if (parts.size != 3 || parts[0] != "v1") return null
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val ct = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun putSecret(key: String, value: String?) {
        if (value.isNullOrEmpty()) prefs.edit().remove(key).apply()
        else prefs.edit().putString(key, encrypt(value)).apply()
    }

    private fun getSecret(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        return decrypt(raw)
    }

    var workerUrl: String
        get() = prefs.getString("worker_url", DEFAULT_WORKER_URL) ?: DEFAULT_WORKER_URL
        set(value) = prefs.edit().putString("worker_url", value.trim().trimEnd('/').ifBlank { DEFAULT_WORKER_URL }).apply()

    var adminToken: String?
        get() = getSecret("admin_token")
        set(value) = putSecret("admin_token", value)

    var telegramApiId: Int
        get() = getSecret("tg_api_id")?.toIntOrNull() ?: 0
        set(value) = putSecret("tg_api_id", if (value > 0) value.toString() else null)

    var telegramApiHash: String?
        get() = getSecret("tg_api_hash")
        set(value) = putSecret("tg_api_hash", value?.trim())

    var safDownloadTreeUri: String?
        get() = prefs.getString("saf_download_tree", null)
        set(value) = if (value == null) prefs.edit().remove("saf_download_tree").apply()
        else prefs.edit().putString("saf_download_tree", value).apply()

    var themeMode: ThemeMode
        get() = runCatching {
            ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.DARK.name) ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        set(value) = prefs.edit().putString("theme_mode", value.name).apply()

    var notificationRationaleShown: Boolean
        get() = prefs.getBoolean("notif_rationale_shown", false)
        set(value) = prefs.edit().putBoolean("notif_rationale_shown", value).apply()

    /** Random 32-byte encryption key for TDLib's encrypted SQLite database, wrapped by Android Keystore. */
    fun getOrCreateTdLibDbKey(): ByteArray {
        val existing = getSecret("tdlib_db_key")
        if (!existing.isNullOrBlank()) {
            return Base64.decode(existing, Base64.NO_WRAP)
        }
        val key = ByteArray(32)
        SecureRandom().nextBytes(key)
        putSecret("tdlib_db_key", Base64.encodeToString(key, Base64.NO_WRAP))
        return key
    }

    fun clearAdminSession() {
        adminToken = null
    }

    companion object {
        const val DEFAULT_WORKER_URL = "https://saltvault.motionssalt.workers.dev"
        private const val PREFS_NAME = "saltvault_secure_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "saltvault_master_aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
