package com.zegkoai.llm

import java.util.concurrent.ConcurrentHashMap

data class ProviderStatus(
    val id: String,
    val displayName: String,
    val providerLabel: String,
    val isFreeTier: Boolean,
    val capabilities: Set<ModelCapability>,
    val cooldownRemainingSec: Long
)

class FallbackRouter(private val providers: List<LLMProvider>) {

    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    fun statuses(): List<ProviderStatus> {
        val now = System.currentTimeMillis()
        return providers.map { p ->
            val remMs = (cooldownUntil[p.id] ?: 0L) - now
            ProviderStatus(
                id = p.id,
                displayName = p.displayName,
                providerLabel = p.providerLabel,
                isFreeTier = p.isFreeTier,
                capabilities = p.capabilities,
                cooldownRemainingSec = if (remMs > 0) remMs / 1000L else 0L
            )
        }
    }

    fun triggerCooldown(providerId: String, seconds: Long = 60L) {
        cooldownUntil[providerId] = System.currentTimeMillis() + seconds * 1000L
    }

    fun resetAllCooldowns() {
        cooldownUntil.clear()
    }

    suspend fun chat(
        messages: List<ChatMessage>,
        preferProviderId: String? = null,
        requiredCapabilities: Set<ModelCapability> = emptySet(),
        onFallback: ((failed: LLMProvider, next: LLMProvider?, code: Int) -> Unit)? = null
    ): LLMResponse {
        val now = System.currentTimeMillis()
        val inferredCaps = buildSet {
            add(ModelCapability.TEXT)
            addAll(requiredCapabilities)
            messages.forEach { msg ->
                msg.attachments.forEach { att -> add(att.requiredCapability()) }
            }
        }

        val capable = providers.filter { it.capabilities.containsAll(inferredCaps) }
        if (capable.isEmpty()) {
            throw ApiException(400, "Tanlangan fayl turini qo'llab-quvvatlaydigan model topilmadi: $inferredCaps")
        }

        val ordered = if (preferProviderId != null) {
            capable.sortedBy { if (it.id == preferProviderId) 0 else 1 }
        } else {
            capable
        }
        val available = ordered.filter { (cooldownUntil[it.id] ?: 0L) <= now }
        if (available.isEmpty()) {
            throw ApiException(429, "Mos AI modellarning limiti tugagan. Biroz kuting yoki tiklang.")
        }

        var lastError: Throwable? = null
        available.forEachIndexed { index, provider ->
            try {
                return provider.chat(messages)
            } catch (e: ApiException) {
                lastError = e
                val next = available.getOrNull(index + 1)
                when (e.code) {
                    404 -> triggerCooldown(provider.id, 60L * 60L)
                    429 -> triggerCooldown(provider.id, e.retryAfterSeconds.coerceAtLeast(30L))
                    402 -> triggerCooldown(provider.id, 24 * 60 * 60L)
                    503, 504 -> triggerCooldown(provider.id, 30L)
                    else -> throw e
                }
                onFallback?.invoke(provider, next, e.code)
            }
        }
        throw lastError ?: ApiException(500, "Noma'lum API xatosi")
    }
}
