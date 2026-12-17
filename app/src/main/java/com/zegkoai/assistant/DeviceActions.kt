package com.zegkoai.assistant

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.speech.tts.TextToSpeech
import android.util.Base64
import com.zegkoai.llm.ChatMessage
import com.zegkoai.llm.FallbackRouter
import com.zegkoai.llm.MediaAttachment
import com.zegkoai.llm.ModelCapability
import com.zegkoai.security.CommandGuard
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

sealed class ActionOutcome {
    data class Success(val title: String, val detail: String) : ActionOutcome()
    data class Obstacle(val title: String, val reason: String, val fixHint: String) : ActionOutcome()
    data class NeedsApproval(val command: String, val reason: String) : ActionOutcome()
}

class VoiceSpeaker(context: Context) {
    private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ready = true
        }
    }

    fun speak(text: String) {
        if (!ready || text.isBlank()) return
        val locale = Locale("uz", "UZ")
        val langRes = tts.setLanguage(locale)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale("ru", "RU"))
        }
        tts.speak(text.take(280), TextToSpeech.QUEUE_FLUSH, null, "zegko_${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}

object DeviceActions {

    suspend fun takeScreenshot(): Pair<ActionOutcome, File?> = withContext(Dispatchers.IO) {
        val hasRoot = runCatching { Shell.getShell().isRoot }.getOrDefault(false)
        if (!hasRoot) {
            return@withContext ActionOutcome.Obstacle(
                title = "Skrinshot olinmadi",
                reason = "Telefonda root (Magisk/KernelSU) ruxsati berilmagan.",
                fixHint = "Zegko AI ga root ruxsat bering yoki Android Accessibility Service ruxsatini ulang."
            ) to null
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "Zegko AI"
        )
        dir.mkdirs()
        val outFile = File(dir, "screen_${System.currentTimeMillis()}.png")
        val res = Shell.cmd("screencap -p \"${outFile.absolutePath}\"").exec()

        if (res.isSuccess && outFile.exists() && outFile.length() > 0L) {
            ActionOutcome.Success(
                title = "Skrinshot olindi",
                detail = outFile.name
            ) to outFile
        } else {
            val err = CommandGuard.redactSecrets((res.err + res.out).joinToString(" ").take(200))
            ActionOutcome.Obstacle(
                title = "Skrinshot xatosi",
                reason = err.ifBlank { "screencap fayl yaratmadi (exit=${res.code})." },
                fixHint = "Xotira ruxsatini va /sdcard/Pictures papkasini tekshiring."
            ) to null
        }
    }

    suspend fun screenshotAndAnalyze(router: FallbackRouter): ActionOutcome {
        val (shotOutcome, file) = takeScreenshot()
        if (shotOutcome !is ActionOutcome.Success || file == null) {
            return shotOutcome
        }
        return try {
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            if (bytes.size > 10 * 1024 * 1024) {
                return ActionOutcome.Obstacle(
                    title = "Skrinshot juda katta",
                    reason = "Fayl hajmi ${bytes.size / (1024 * 1024)} MB.",
                    fixHint = "Rasmni siqib qayta urinib ko'ring."
                )
            }
            val att = MediaAttachment(
                fileName = file.name,
                mimeType = "image/png",
                base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
            )
            val resp = router.chat(
                messages = listOf(
                    ChatMessage(
                        role = "user",
                        content = "Ushbu skrinshotda nima borligini o'zbek tilida qisqa tushuntir va agar xatolik yoki savol ko'rinsa yechimini yoz.",
                        attachments = listOf(att)
                    )
                ),
                preferProviderId = "gemini-flash",
                requiredCapabilities = setOf(ModelCapability.VISION)
            )
            ActionOutcome.Success(
                title = "Skrinshot tahlil qilindi (${resp.modelName})",
                detail = resp.text.trim()
            )
        } catch (e: Exception) {
            ActionOutcome.Obstacle(
                title = "AI tahlil xatosi",
                reason = e.message ?: "Noma'lum xato",
                fixHint = "Modellar bo'limida Gemini yoki OpenRouter API kalitini tekshiring."
            )
        }
    }

    fun searchWeb(context: Context, query: String): ActionOutcome {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return ActionOutcome.Obstacle(
                title = "Qidiruv so'zi yo'q",
                reason = "Bo'sh qidiruv so'rovi berildi.",
                fixHint = "Masalan: 'Google dan Kotlin Coroutines qidir' deb ayting."
            )
        }
        return runCatching {
            val webIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra(SearchManager.QUERY, clean)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (webIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(webIntent)
            } else {
                val browserIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/search?q=${Uri.encode(clean)}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(browserIntent)
            }
            ActionOutcome.Success("Google qidiruv ochildi", clean)
        }.getOrElse { e ->
            ActionOutcome.Obstacle(
                title = "Qidiruv ochilmadi",
                reason = e.message ?: "Brauzer topilmadi.",
                fixHint = "Telefoningizda Chrome yoki boshqa brauzer o'rnatilganligini tekshiring."
            )
        }
    }

    fun openApp(context: Context, appQuery: String): ActionOutcome {
        val target = appQuery.trim().lowercase()
        if (target.isEmpty()) {
            return ActionOutcome.Obstacle("Ilova nomi yo'q", "Qaysi ilovani ochish aytilmadi.", "Ilova nomini aniq ayting.")
        }
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val matched = apps.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            val pkg = it.activityInfo.packageName.lowercase()
            label.contains(target) || pkg.contains(target)
        } ?: return ActionOutcome.Obstacle(
            title = "Ilova topilmadi",
            reason = "'$appQuery' nomli ilova o'rnatilmagan.",
            fixHint = "Ilova nomini aniqroq yozing yoki Play Store'dan o'rnating."
        )

        return runCatching {
            val launch = pm.getLaunchIntentForPackage(matched.activityInfo.packageName)
                ?: return ActionOutcome.Obstacle("Ochib bo'lmadi", "Launch intent topilmadi.", "Ilovani qo'lda tekshiring.")
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            ActionOutcome.Success("Ilova ochildi", matched.loadLabel(pm).toString())
        }.getOrElse { e ->
            ActionOutcome.Obstacle("Ilovani ochishda xato", e.message ?: "Noma'lum xato", "Ilova ruxsatlarini tekshiring.")
        }
    }

    suspend fun readCrashLogs(): ActionOutcome {
        val res = CommandGuard.execute("logcat -d -t 25 *:E")
        return if (res.exitCode == 0) {
            ActionOutcome.Success("Oxirgi xato loglari", res.output.take(1500))
        } else {
            ActionOutcome.Obstacle(
                title = "Logcat o'qilmadi",
                reason = res.output.take(250),
                fixHint = "Root (libsu) ruxsatini tekshiring."
            )
        }
    }
}
