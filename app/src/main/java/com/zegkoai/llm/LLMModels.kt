package com.zegkoai.llm

enum class AgentRole(val label: String) {
    PLANNER("Planner"),
    CODER("Coder"),
    REVIEWER("Reviewer")
}

enum class ModelCapability {
    TEXT,
    VISION,
    DOCUMENT,
    AUDIO,
    VIDEO
}

data class MediaAttachment(
    val fileName: String,
    val mimeType: String,
    val base64Data: String,
    val textContent: String? = null
) {
    fun requiredCapability(): ModelCapability = when {
        mimeType.startsWith("image/") -> ModelCapability.VISION
        mimeType.startsWith("video/") -> ModelCapability.VIDEO
        mimeType.startsWith("audio/") -> ModelCapability.AUDIO
        mimeType == "application/pdf" -> ModelCapability.DOCUMENT
        else -> ModelCapability.TEXT
    }
}

data class ChatMessage(
    val role: String,
    val content: String,
    val attachments: List<MediaAttachment> = emptyList()
)

data class LLMResponse(
    val providerId: String,
    val modelName: String,
    val text: String,
    val estimatedTokens: Int
)

class ApiException(
    val code: Int,
    override val message: String,
    val retryAfterSeconds: Long = 60L
) : Exception(message)

interface LLMProvider {
    val id: String
    val displayName: String
    val providerLabel: String
    val isFreeTier: Boolean
    val costPer1kTokens: Double
    val capabilities: Set<ModelCapability>

    suspend fun chat(messages: List<ChatMessage>): LLMResponse
}
