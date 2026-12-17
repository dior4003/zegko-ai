package com.zegkoai.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiAdapter(
    override val id: String,
    override val displayName: String,
    private val modelId: String,
    private val apiKeyProvider: () -> String,
    override val isFreeTier: Boolean = true,
    override val costPer1kTokens: Double = 0.0005,
    override val capabilities: Set<ModelCapability> = setOf(
        ModelCapability.TEXT,
        ModelCapability.VISION,
        ModelCapability.DOCUMENT,
        ModelCapability.AUDIO,
        ModelCapability.VIDEO
    )
) : LLMProvider {

    override val providerLabel: String = "Google AI Studio"

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    override suspend fun chat(messages: List<ChatMessage>): LLMResponse = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw ApiException(402, "Gemini API kalit kiritilmagan")
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=$apiKey"
        val contents = JSONArray()
        messages.forEach { msg ->
            val role = if (msg.role == "assistant") "model" else "user"
            val parts = JSONArray()
            parts.put(JSONObject().put("text", msg.content))
            msg.attachments.forEach { att ->
                if (att.textContent != null) {
                    parts.put(JSONObject().put("text", "\n[Fayl: ${att.fileName}]\n${att.textContent.take(12000)}"))
                } else if (att.base64Data.isNotEmpty()) {
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", att.mimeType)
                                .put("data", att.base64Data)
                        )
                    )
                }
            }
            contents.put(JSONObject().put("role", role).put("parts", parts))
        }

        val bodyJson = JSONObject().put("contents", contents).toString()
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val retry = resp.header("Retry-After")?.toLongOrNull() ?: 60L
                throw ApiException(resp.code, "Gemini HTTP ${resp.code}: ${raw.take(200)}", retry)
            }
            val json = JSONObject(raw)
            val text = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
            val tokens = json.optJSONObject("usageMetadata")?.optInt("totalTokenCount")
                ?: ((bodyJson.length + text.length) / 4)
            LLMResponse(id, displayName, text, tokens)
        }
    }
}
