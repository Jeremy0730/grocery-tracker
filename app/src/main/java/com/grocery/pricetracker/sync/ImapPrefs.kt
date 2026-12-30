package com.grocery.pricetracker.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ImapConfig(
    val host: String = "",
    val port: Int = 993,
    val useSsl: Boolean = true,
    val email: String = "",
    val password: String = "",
    val folder: String = "INBOX",
    val senderFilter: String = "coles",
    val lastSyncAtMillis: Long = 0L,
) {
    val isConfigured: Boolean
        get() = host.isNotBlank() && email.isNotBlank() && password.isNotBlank() && port in 1..65535
}

/**
 * Stores IMAP e-receipt settings locally. The app password is encrypted using an
 * AndroidKeyStore AES-GCM key so it is never stored in plaintext in SharedPreferences.
 */
object ImapPrefs {
    private const val PREFS = "imap_receipt_sync"
    private const val KEY_ALIAS = "grocery_tracker_imap_pw_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    private const val K_HOST = "host"
    private const val K_PORT = "port"
    private const val K_SSL = "ssl"
    private const val K_EMAIL = "email"
    private const val K_PW_ENC = "pw_enc"
    private const val K_FOLDER = "folder"
    private const val K_SENDER = "sender"
    private const val K_LAST_SYNC = "last_sync"

    fun load(context: Context): ImapConfig {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enc = sp.getString(K_PW_ENC, null)
        val password = if (!enc.isNullOrBlank()) decrypt(enc).orEmpty() else ""
        return ImapConfig(
            host = sp.getString(K_HOST, "").orEmpty(),
            port = sp.getInt(K_PORT, 993),
            useSsl = sp.getBoolean(K_SSL, true),
            email = sp.getString(K_EMAIL, "").orEmpty(),
            password = password,
            folder = sp.getString(K_FOLDER, "INBOX").orEmpty().ifBlank { "INBOX" },
            senderFilter = sp.getString(K_SENDER, "coles").orEmpty().ifBlank { "coles" },
            lastSyncAtMillis = sp.getLong(K_LAST_SYNC, 0L),
        )
    }

    fun save(context: Context, config: ImapConfig) {
        val enc = if (config.password.isNotBlank()) encrypt(config.password) else null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(K_HOST, config.host.trim())
            .putInt(K_PORT, config.port.coerceIn(1, 65535))
            .putBoolean(K_SSL, config.useSsl)
            .putString(K_EMAIL, config.email.trim())
            .putString(K_PW_ENC, enc)
            .putString(K_FOLDER, config.folder.trim().ifBlank { "INBOX" })
            .putString(K_SENDER, config.senderFilter.trim().ifBlank { "coles" })
            .apply()
    }

    fun markSynced(context: Context, atMillis: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(K_LAST_SYNC, atMillis)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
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

    private fun encrypt(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ct.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size < 14) return null
        val ivLen = combined[0].toInt() and 0xFF
        if (combined.size <= 1 + ivLen) return null
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ct = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrNull()
}
