package com.zegkoai.orchestrator

import com.zegkoai.llm.AgentRole
import com.zegkoai.llm.ChatMessage
import com.zegkoai.llm.FallbackRouter
import com.zegkoai.llm.MediaAttachment
import com.zegkoai.security.CommandGuard

data class AgentMessageItem(
    val roleLabel: String,
    val modelName: String,
    val text: String,
    val isSystem: Boolean = false
)

data class TaskState(
    val goal: String,
    var plan: String = "",
    var lastDiff: String = "",
    var lastError: String = "",
    var lastReview: String = "",
    var round: Int = 1,
    val maxRounds: Int = 3,
    var totalTokens: Int = 0
)

class Orchestrator(private val router: FallbackRouter) {

    suspend fun runCycle(
        goal: String,
        currentDiff: String,
        recentLog: String,
        attachments: List<MediaAttachment> = emptyList(),
        onEvent: (AgentMessageItem, AgentRole?) -> Unit
    ): TaskState {
        val state = TaskState(
            goal = goal,
            lastDiff = currentDiff.take(4000),
            lastError = CommandGuard.redactSecrets(recentLog.take(2000))
        )

        // 1. PLANNER (receives attachments so it can inspect screenshots, PDFs, voice/video)
        val planResp = router.chat(
            messages = listOf(
                ChatMessage("system", "Sen qisqa va aniq Planner agentsan. O'zbek tilida maksimal 4 qatorli reja tuz."),
                ChatMessage(
                    role = "user",
                    content = "Vazifa: ${state.goal}\nOxirgi log: ${state.lastError}",
                    attachments = attachments
                )
            ),
            preferProviderId = if (attachments.isNotEmpty()) "gemini-flash" else "claude-sonnet",
            onFallback = { failed, next, code ->
                onEvent(
                    AgentMessageItem(
                        "Fallback",
                        "Router",
                        "${failed.displayName} HTTP $code -> ${next?.displayName ?: "zaxira yo'q"}",
                        isSystem = true
                    ),
                    null
                )
            }
        )
        state.plan = planResp.text
        state.totalTokens += planResp.estimatedTokens
        onEvent(AgentMessageItem("Planner", planResp.modelName, planResp.text), AgentRole.PLANNER)

        // 2. CODER <-> REVIEWER loop
        while (state.round <= state.maxRounds) {
            val coderResp = router.chat(
                messages = listOf(
                    ChatMessage("system", "Sen tejamkor Coder agentsan. Minimal patch/diff yoki FFmpeg buyruq yoz."),
                    ChatMessage("user", "Maqsad: ${state.goal}\nReja: ${state.plan}\nOxirgi izoh: ${state.lastError}")
                ),
                preferProviderId = "gemini-flash",
                onFallback = { failed, next, code ->
                    onEvent(
                        AgentMessageItem(
                            "Fallback",
                            "Router",
                            "${failed.displayName} HTTP $code -> ${next?.displayName ?: "zaxira yo'q"}",
                            isSystem = true
                        ),
                        null
                    )
                }
            )
            state.lastDiff = coderResp.text
            state.totalTokens += coderResp.estimatedTokens
            onEvent(AgentMessageItem("Coder (R${state.round})", coderResp.modelName, coderResp.text), AgentRole.CODER)

            val reviewResp = router.chat(
                messages = listOf(
                    ChatMessage("system", "Sen qattiqqo'l Reviewer agentsan. Faqat JSON qaytar: {\"status\":\"APPROVED|FIX\",\"note\":\"...\"}"),
                    ChatMessage("user", "Vazifa: ${state.goal}\nNatija:\n${state.lastDiff}")
                ),
                preferProviderId = "gpt-4o",
                onFallback = { failed, next, code ->
                    onEvent(
                        AgentMessageItem(
                            "Fallback",
                            "Router",
                            "${failed.displayName} HTTP $code -> ${next?.displayName ?: "zaxira yo'q"}",
                            isSystem = true
                        ),
                        null
                    )
                }
            )
            state.lastReview = reviewResp.text
            state.totalTokens += reviewResp.estimatedTokens
            onEvent(AgentMessageItem("Reviewer (R${state.round})", reviewResp.modelName, reviewResp.text), AgentRole.REVIEWER)

            if (reviewResp.text.contains("APPROVED", ignoreCase = true)) break
            state.lastError = reviewResp.text
            state.round += 1
        }
        return state
    }
}
