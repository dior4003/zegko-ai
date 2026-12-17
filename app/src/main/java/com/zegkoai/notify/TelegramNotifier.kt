package com.zegkoai.notify

import com.zegkoai.llm.ChatMessage
import com.zegkoai.llm.FallbackRouter
import com.zegkoai.security.CommandGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TelegramResult(val ok: Boolean, val detail: String)

class TelegramNotifier(
    private val botTokenProvider: () -> String,
    private val chatIdProvider: () -> String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun draftCreativePost(
        router: FallbackRouter,
        goal: String,
        summary: String
    ): String {
        val safeSummary = CommandGuard.redactSecrets(summary.take(1500))
        val resp = router.chat(
            messages = listOf(
                ChatMessage(
                    "system",
                    "Sen o'zbek tilidagi texnik Telegram kanal muharririsan. " +
                        "Berilgan dasturlash yangiligidan 3-5 qatorli kreativ, tushunarli post yoz. " +
                        "Parol, API kalit yoki shaxsiy fayl yo'llarini hech qachon yozma."
                ),
                ChatMessage("user", "Vazifa: $goal\nXulosa: $safeSummary")
            ),
            preferProviderId = "gemini-flash"
        )
        return CommandGuard.redactSecrets(resp.text.trim()).take(3500)
    }

    suspend fun sendPost(rawText: String): TelegramResult = withContext(Dispatchers.IO) {
        val token = botTokenProvider().trim()
        val chatId = chatIdProvider().trim()
        if (token.isEmpty() || chatId.isEmpty()) {
            return@withContext TelegramResult(false, "Telegram Bot Token yoki Channel ID kiritilmagan")
        }

        val safeText = CommandGuard.redactSecrets(rawText).take(3900)
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("text", safeText)
            .put("disable_web_page_preview", true)
            .toString()

        val req = Request.Builder()
            .url("https://api.telegram.org/bot$token/sendMessage")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    TelegramResult(true, "Kanalga muvaffaqiyatli joylandi!")
                } else {
                    TelegramResult(false, "Telegram HTTP ${resp.code}: ${resp.body?.string().orEmpty().take(160)}")
                }
            }
        }.getOrElse { e ->
            TelegramResult(false, "Ulanish xatosi: ${e.message}")
        }
    }
}
