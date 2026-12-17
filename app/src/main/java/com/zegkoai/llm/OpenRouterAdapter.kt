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

class OpenRouterAdapter(
    override val id: String,
    override val displayName: String,
    private val modelId: String,
    private val apiKeyProvider: () -> String,
    override val isFreeTier: Boolean = false,
    override val costPer1kTokens: Double = 0.0025,
    override val capabilities: Set<ModelCapability> = setOf(
        ModelCapability.TEXT,
        ModelCapability.VISION
    )
) : LLMProvider {

    override val providerLabel: String = "OpenRouter"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    override suspend fun chat(messages: List<ChatMessage>): LLMResponse = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw ApiException(402, "OpenRouter API kalit kiritilmagan")
        }

        val arr = JSONArray()
        messages.forEach { msg ->
            if (msg.attachments.isEmpty()) {
                arr.put(JSONObject().put("role", msg.role).put("content", msg.content))
            } else {
                val contentArr = JSONArray()
                contentArr.put(JSONObject().put("type", "text").put("text", msg.content))
                msg.attachments.forEach { att ->
                    if (att.textContent != null) {
                        contentArr.put(
                            JSONObject().put("type", "text")
                                .put("text", "\n[Fayl: ${att.fileName}]\n${att.textContent.take(12000)}")
                        )
                    } else if (att.mimeType.startsWith("image/") && att.base64Data.isNotEmpty()) {
                        contentArr.put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:${att.mimeType};base64,${att.base64Data}"))
                        )
                    }
                }
                arr.put(JSONObject().put("role", msg.role).put("content", contentArr))
            }
        }

        val bodyJson = JSONObject()
            .put("model", modelId)
            .put("messages", arr)
            .toString()

        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("HTTP-Referer", "https://github.com/zegko-ai")
            .header("X-Title", "Zegko AI")
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val retry = resp.header("Retry-After")?.toLongOrNull() ?: 60L
                throw ApiException(resp.code, "OpenRouter HTTP ${resp.code}: ${raw.take(200)}", retry)
            }
            val json = JSONObject(raw)
            val text = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            val tokens = json.optJSONObject("usage")?.optInt("total_tokens")
                ?: ((bodyJson.length + text.length) / 4)
            LLMResponse(id, displayName, text, tokens)
        }
    }
}
