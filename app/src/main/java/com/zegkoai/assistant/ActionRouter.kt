package com.zegkoai.assistant

import android.content.Context
import com.zegkoai.llm.FallbackRouter
import com.zegkoai.notify.TelegramNotifier
import com.zegkoai.security.CommandGuard
import com.zegkoai.security.CommandRisk

class ActionRouter(
    private val context: Context,
    private val router: FallbackRouter,
    private val telegram: TelegramNotifier
) {
    /**
     * Detects direct phone/assistant commands quickly without wasting tokens,
     * returns null if the prompt should go to the multi-agent coding pipeline.
     */
    suspend fun tryExecuteDirect(rawPrompt: String): ActionOutcome? {
        val lower = rawPrompt.trim().lowercase()

        // Screenshot + search/analyze
        if ((lower.contains("skrinshot") || lower.contains("skinshot") || lower.contains("screenshot")) &&
            (lower.contains("qidir") || lower.contains("tahlil") || lower.contains("search") || lower.contains("google"))
        ) {
            return DeviceActions.screenshotAndAnalyze(router)
        }

        // Screenshot only
        if (lower.contains("skrinshot") || lower.contains("skinshot") || lower.contains("screenshot")) {
            return DeviceActions.takeScreenshot().first
        }

        // Web search
        if (lower.contains("google") || lower.contains("qidir")) {
            val cleaned = rawPrompt
                .replace(Regex("(google\\s*dan|googledan|google|qidirib ber|qidir|search)", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { rawPrompt.trim() }
            return DeviceActions.searchWeb(context, cleaned)
        }

        // Open app
        if (lower.endsWith(" och") || lower.startsWith("och ") || lower.contains("ilovasini och") || lower.startsWith("open ")) {
            val cleaned = rawPrompt
                .replace(Regex("(ilovasini och|ilovani och|\\boch\\b|\\bopen\\b)", RegexOption.IGNORE_CASE), "")
                .trim()
            return DeviceActions.openApp(context, cleaned)
        }

        // Crash logs
        if (lower.contains("logcat") || lower.contains("xato log") || lower.contains("crash")) {
            return DeviceActions.readCrashLogs()
        }

        // Direct shell command prefixed with "cmd:" or "su:"
        if (lower.startsWith("cmd:") || lower.startsWith("su:")) {
            val cmd = rawPrompt.substringAfter(":").trim()
            return when (CommandGuard.classify(cmd)) {
                CommandRisk.BLOCKED -> ActionOutcome.Obstacle(
                    title = "Xavfli buyruq bloklandi",
                    reason = "Tizim qismlarini o'zgartiruvchi buyruqqa ruxsat yo'q: $cmd",
                    fixHint = "Xavfsizroq buyruqdan foydalaning."
                )
                CommandRisk.NEEDS_APPROVAL -> ActionOutcome.NeedsApproval(
                    command = cmd,
                    reason = "Bu buyruq tizimga o'zgartirish kiritishi mumkin — qo'lda tasdiqlang."
                )
                CommandRisk.SAFE_AUTO -> {
                    val res = CommandGuard.execute(cmd)
                    if (res.exitCode == 0) ActionOutcome.Success("Buyruq bajarildi", res.output.take(1500))
                    else ActionOutcome.Obstacle("Buyruq xatosi (${res.exitCode})", res.output.take(300), "Buyruq sintaksisi va root ruxsatini tekshiring.")
                }
            }
        }

        // Send directly to Telegram channel
        if (lower.startsWith("tg:") || lower.contains("kanalga yubor")) {
            val body = rawPrompt.removePrefix("tg:").trim()
            val res = telegram.sendPost(body)
            return if (res.ok) ActionOutcome.Success("Telegram kanalga yuborildi", res.detail)
            else ActionOutcome.Obstacle("Telegram xatosi", res.detail, "Telegram bo'limida Bot Token va Channel ID ni tekshiring.")
        }

        return null
    }
}
