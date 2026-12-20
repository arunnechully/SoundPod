package com.github.soundpod.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class StoredYouTubeSession(
    val cookies: String? = null,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val authUser: String? = null,
    val pageId: String? = null,
    val apiKey: String? = null,
    val accountName: String? = null,
    val accountHandle: String? = null,
    val accountAvatarUrl: String? = null,
    val lastSyncAt: Long? = null,
    val autoSyncOnLaunch: Boolean = false,
    val syncListenHistory: Boolean = false,
)

object YouTubeAuthStorage {
    private const val PREFS_NAME = "youtube_auth"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "soundpod_youtube_auth_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128

    private const val KEY_COOKIES = "cookies_enc"
    private const val KEY_VISITOR_DATA = "visitor_data_enc"
    private const val KEY_DATA_SYNC_ID = "data_sync_id_enc"
    private const val KEY_AUTH_USER = "auth_user"
    private const val KEY_PAGE_ID = "page_id_enc"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_ACCOUNT_NAME = "account_name"
    private const val KEY_ACCOUNT_HANDLE = "account_handle"
    private const val KEY_ACCOUNT_AVATAR = "account_avatar"
    private const val KEY_LAST_SYNC_AT = "last_sync_at"
    private const val KEY_AUTO_SYNC = "auto_sync_on_launch"
    private const val KEY_SYNC_LISTEN_HISTORY = "sync_listen_history"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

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

    private fun encrypt(plainText: String?): String? {
        if (plainText.isNullOrBlank()) return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivEncoded = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataEncoded = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "$ivEncoded:$dataEncoded"
        }.getOrNull()
    }

    private fun decrypt(stored: String?): String? {
        if (stored.isNullOrBlank()) return null
        val separator = stored.indexOf(':')
        if (separator <= 0) return null
        return runCatching {
            val iv = Base64.decode(stored.substring(0, separator), Base64.NO_WRAP)
            val cipherBytes = Base64.decode(stored.substring(separator + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateSecretKey(),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            )
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()
    }

    fun load(context: Context): StoredYouTubeSession {
        val sp = prefs(context)
        val rawCookies = sp.getString(KEY_COOKIES, null)
        val cookies = decrypt(rawCookies)
        if (rawCookies != null && cookies == null) {
            // Stored ciphertext can no longer be decrypted (e.g., keystore reset).
            clear(context)
            return StoredYouTubeSession()
        }
        return StoredYouTubeSession(
            cookies = cookies,
            visitorData = decrypt(sp.getString(KEY_VISITOR_DATA, null)),
            dataSyncId = decrypt(sp.getString(KEY_DATA_SYNC_ID, null)),
            authUser = sp.getString(KEY_AUTH_USER, null),
            pageId = decrypt(sp.getString(KEY_PAGE_ID, null)),
            apiKey = sp.getString(KEY_API_KEY, null),
            accountName = sp.getString(KEY_ACCOUNT_NAME, null),
            accountHandle = sp.getString(KEY_ACCOUNT_HANDLE, null),
            accountAvatarUrl = sp.getString(KEY_ACCOUNT_AVATAR, null),
            lastSyncAt = sp.getLong(KEY_LAST_SYNC_AT, -1L).takeIf { it > 0L },
            autoSyncOnLaunch = sp.getBoolean(KEY_AUTO_SYNC, false),
            syncListenHistory = sp.getBoolean(KEY_SYNC_LISTEN_HISTORY, false),
        )
    }

    fun save(context: Context, session: StoredYouTubeSession) {
        prefs(context).edit {
            val encCookies = encrypt(session.cookies)
            val encVisitorData = encrypt(session.visitorData)
            val encDataSyncId = encrypt(session.dataSyncId)
            val encPageId = encrypt(session.pageId)

            if (encCookies != null) putString(KEY_COOKIES, encCookies) else remove(KEY_COOKIES)
            if (encVisitorData != null) putString(KEY_VISITOR_DATA, encVisitorData) else remove(
                KEY_VISITOR_DATA
            )
            if (encDataSyncId != null) putString(KEY_DATA_SYNC_ID, encDataSyncId) else remove(
                KEY_DATA_SYNC_ID
            )
            if (encPageId != null) putString(KEY_PAGE_ID, encPageId) else remove(KEY_PAGE_ID)

            putString(KEY_AUTH_USER, session.authUser)
            putString(KEY_API_KEY, session.apiKey)
            putString(KEY_ACCOUNT_NAME, session.accountName)
            putString(KEY_ACCOUNT_HANDLE, session.accountHandle)
            putString(KEY_ACCOUNT_AVATAR, session.accountAvatarUrl)
            if (session.lastSyncAt != null && session.lastSyncAt > 0L) {
                putLong(KEY_LAST_SYNC_AT, session.lastSyncAt)
            } else {
                remove(KEY_LAST_SYNC_AT)
            }
            putBoolean(KEY_AUTO_SYNC, session.autoSyncOnLaunch)
            putBoolean(KEY_SYNC_LISTEN_HISTORY, session.syncListenHistory)
        }
    }

    fun clear(context: Context) {
        val sp = prefs(context)
        val autoSync = sp.getBoolean(KEY_AUTO_SYNC, false)
        val syncHistory = sp.getBoolean(KEY_SYNC_LISTEN_HISTORY, false)
        sp.edit {
            clear()
            putBoolean(KEY_AUTO_SYNC, autoSync)
            putBoolean(KEY_SYNC_LISTEN_HISTORY, syncHistory)
        }
    }
}
