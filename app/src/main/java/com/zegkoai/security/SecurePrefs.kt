package com.zegkoai.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecurePrefs(context: Context) {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "zegko_secure_keys",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    var geminiApiKey: String
        get() = prefs.getString("gemini_key", "").orEmpty()
        set(value) = prefs.edit().putString("gemini_key", value.trim()).apply()

    var openRouterApiKey: String
        get() = prefs.getString("openrouter_key", "").orEmpty()
        set(value) = prefs.edit().putString("openrouter_key", value.trim()).apply()

    var telegramBotToken: String
        get() = prefs.getString("tg_bot_token", "").orEmpty()
        set(value) = prefs.edit().putString("tg_bot_token", value.trim()).apply()

    var telegramChannelId: String
        get() = prefs.getString("tg_channel_id", "").orEmpty()
        set(value) = prefs.edit().putString("tg_channel_id", value.trim()).apply()

    var telegramAutoPost: Boolean
        get() = prefs.getBoolean("tg_auto_post", false)
        set(value) = prefs.edit().putBoolean("tg_auto_post", value).apply()

    var telegramRequireApproval: Boolean
        get() = prefs.getBoolean("tg_require_approval", true)
        set(value) = prefs.edit().putBoolean("tg_require_approval", value).apply()
}
