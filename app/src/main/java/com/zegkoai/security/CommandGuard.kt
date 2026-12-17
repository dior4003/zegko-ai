package com.zegkoai.security

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class CommandRisk {
    SAFE_AUTO,
    NEEDS_APPROVAL,
    BLOCKED
}

data class CommandResult(
    val risk: CommandRisk,
    val exitCode: Int,
    val output: String
)

object CommandGuard {

    private val blockedPatterns = listOf(
        Regex("/dev/block", RegexOption.IGNORE_CASE),
        Regex("\\bdd\\s+if=", RegexOption.IGNORE_CASE),
        Regex("\\bmkfs\\b", RegexOption.IGNORE_CASE),
        Regex("\\bformat\\b", RegexOption.IGNORE_CASE),
        Regex("rm\\s+-rf\\s+(/\\s*$|/system\\s*$|/boot\\s*$|/data\\s*$|/sdcard\\s*$)", RegexOption.IGNORE_CASE),
        Regex(">(\\s*)/dev/", RegexOption.IGNORE_CASE)
    )

    private val safePrefixes = listOf(
        "ls", "cat ", "head ", "tail ", "pwd", "whoami", "id",
        "ps", "df", "du ", "git status", "git diff", "git log",
        "logcat -d", "dmesg | tail"
    )

    private val secretRegexes = listOf(
        Regex("AIza[0-9A-Za-z\\-_]{20,}"),
        Regex("sk-[0-9A-Za-z\\-_]{16,}"),
        Regex("ghp_[0-9A-Za-z]{20,}"),
        Regex("\\b[0-9]{8,11}:[0-9A-Za-z\\-_]{30,}\\b"),
        Regex("Bearer\\s+[0-9A-Za-z\\-._~+/]+=*", RegexOption.IGNORE_CASE)
    )

    fun classify(command: String): CommandRisk {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return CommandRisk.BLOCKED
        if (blockedPatterns.any { it.containsMatchIn(trimmed) }) return CommandRisk.BLOCKED
        if (trimmed.contains(";") || trimmed.contains("&&") || trimmed.contains("||") || trimmed.contains("$(")) {
            return CommandRisk.NEEDS_APPROVAL
        }
        return if (safePrefixes.any { trimmed == it.trim() || trimmed.startsWith(it) }) {
            CommandRisk.SAFE_AUTO
        } else {
            CommandRisk.NEEDS_APPROVAL
        }
    }

    fun redactSecrets(input: String): String {
        var result = input
        secretRegexes.forEach { rx ->
            result = result.replace(rx, "[REDACTED]")
        }
        return result
    }

    suspend fun execute(command: String, userApproved: Boolean = false): CommandResult =
        withContext(Dispatchers.IO) {
            val risk = classify(command)
            when {
                risk == CommandRisk.BLOCKED -> CommandResult(
                    risk = risk,
                    exitCode = -1,
                    output = "Bloklangan xavfli buyruq: tizim yo'llarini o'zgartirish taqiqlangan."
                )
                risk == CommandRisk.NEEDS_APPROVAL && !userApproved -> CommandResult(
                    risk = risk,
                    exitCode = -2,
                    output = "Foydalanuvchi tasdig'i talab qilinadi."
                )
                else -> {
                    val res = Shell.cmd(command).exec()
                    val joined = (res.out + res.err).joinToString("\n")
                    CommandResult(
                        risk = risk,
                        exitCode = res.code,
                        output = redactSecrets(joined.ifBlank { "(bo'sh natija)" })
                    )
                }
            }
        }
}
