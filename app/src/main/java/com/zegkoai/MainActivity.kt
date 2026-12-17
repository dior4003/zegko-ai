package com.zegkoai

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zegkoai.assistant.ActionOutcome
import com.zegkoai.assistant.ActionRouter
import com.zegkoai.assistant.VoiceSpeaker
import com.zegkoai.llm.*
import com.zegkoai.media.MediaCommandBuilder
import com.zegkoai.media.MediaHelper
import com.zegkoai.notify.TelegramNotifier
import com.zegkoai.orchestrator.AgentMessageItem
import com.zegkoai.orchestrator.Orchestrator
import com.zegkoai.security.CommandGuard
import com.zegkoai.security.CommandRisk
import com.zegkoai.security.SecurePrefs
import kotlinx.coroutines.launch

private val BgDark = Color(0xFF091020)
private val SurfaceDark = Color(0xFF0F172A)
private val CardDark = Color(0xFF152238)
private val AccentBlue = Color(0xFF2563EB)
private val AccentGreen = Color(0xFF10B981)
private val AccentRose = Color(0xFFF43F5E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val securePrefs = SecurePrefs(this)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = BgDark,
                    surface = SurfaceDark,
                    primary = AccentBlue
                )
            ) {
                ZegkoAiApp(securePrefs)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZegkoAiApp(securePrefs: SecurePrefs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val router = remember {
        FallbackRouter(
            listOf(
                GeminiAdapter("gemini-flash", "Gemini Flash", "gemini-3.8-flash", { securePrefs.geminiApiKey }, true, 0.0005),
                GeminiAdapter("gemini-lite", "Gemini Flash-Lite", "gemini-3.5-flash-lite", { securePrefs.geminiApiKey }, true, 0.0002),
                OpenRouterAdapter("claude-sonnet", "Claude Sonnet", "anthropic/claude-3.5-sonnet", { securePrefs.openRouterApiKey }, false, 0.003),
                OpenRouterAdapter("gpt-4o", "GPT-4o", "openai/gpt-4o", { securePrefs.openRouterApiKey }, false, 0.0025)
            )
        )
    }
    val orchestrator = remember { Orchestrator(router) }
    val telegram = remember { TelegramNotifier({ securePrefs.telegramBotToken }, { securePrefs.telegramChannelId }) }
    val actionRouter = remember { ActionRouter(context, router, telegram) }
    val speaker = remember { VoiceSpeaker(context) }

    DisposableEffect(Unit) {
        onDispose { speaker.shutdown() }
    }

    var tab by remember { mutableIntStateOf(0) }
    var promptInput by remember { mutableStateOf("") }
    var isRunning by remember { mutableStateOf(false) }
    var ttsEnabled by remember { mutableStateOf(true) }
    var tokensUsed by remember { mutableIntStateOf(0) }
    var attachedMedia by remember { mutableStateOf<MediaAttachment?>(null) }
    var logs by remember { mutableStateOf(listOf("Tizim tayyor. Assistant + Voice + TTS + Media + Telegram faol.")) }
    var messages by remember {
        mutableStateOf(
            listOf(
                AgentMessageItem(
                    "Assistant",
                    "Zegko AI v1.0.0.1",
                    "Buyruq bering: 'Skrinshot ol va Google'dan qidir', 'YouTube och', 'Oxirgi logcat xatosini o'qi' yoki kod yozish vazifasini ayting. To'siq yoki xato chiqsa darhol xabar beraman.",
                    isSystem = true
                )
            )
        )
    }
    var pendingRootCmd by remember { mutableStateOf<String?>(null) }
    var pendingTelegramDraft by remember { mutableStateOf<String?>(null) }

    var geminiKeyText by remember { mutableStateOf(securePrefs.geminiApiKey) }
    var openRouterKeyText by remember { mutableStateOf(securePrefs.openRouterApiKey) }
    var tgTokenText by remember { mutableStateOf(securePrefs.telegramBotToken) }
    var tgChannelText by remember { mutableStateOf(securePrefs.telegramChannelId) }
    var tgAutoPost by remember { mutableStateOf(securePrefs.telegramAutoPost) }
    var tgRequireApproval by remember { mutableStateOf(securePrefs.telegramRequireApproval) }
    var draftText by remember { mutableStateOf("") }
    var tgStatus by remember { mutableStateOf("") }
    var modelStatuses by remember { mutableStateOf(router.statuses()) }

    fun refreshStatuses() { modelStatuses = router.statuses() }

    fun reportObstacle(title: String, reason: String, fixHint: String) {
        val text = "⚠️ $title\nSabab: $reason\nYechim: $fixHint"
        messages = messages + AgentMessageItem("To'siq / Xato", "Assistant", text, isSystem = true)
        logs = listOf("[obstacle] $title: $reason") + logs
        if (ttsEnabled) speaker.speak("$title. $reason")
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            MediaHelper.readAttachment(context, uri)
                .onSuccess { att ->
                    attachedMedia = att
                    logs = listOf("[media] Biriktirildi: ${att.fileName}") + logs
                }
                .onFailure { err ->
                    reportObstacle("Fayl ochilmadi", err.message ?: "Noma'lum xato", "12 MB dan kichik fayl tanlang.")
                }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                promptInput = spoken
                logs = listOf("[voice] $spoken") + logs
            }
        }
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark),
                title = {
                    Column {
                        Text("Zegko AI v1.0.0.1", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
                        Text("Token: $tokensUsed • Assistant + Voice", fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                },
                actions = {
                    IconButton(onClick = { ttsEnabled = !ttsEnabled }) {
                        Icon(
                            if (ttsEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                            contentDescription = "Ovozli javob",
                            tint = if (ttsEnabled) AccentGreen else Color(0xFF64748B)
                        )
                    }
                    IconButton(onClick = { pendingRootCmd = "rm -rf /data/local/tmp/cache/*" }) {
                        Icon(Icons.Default.Security, contentDescription = "Root sinov", tint = AccentRose)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SurfaceDark) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.AutoAwesome, null) }, label = { Text("Agent") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1; refreshStatuses() }, icon = { Icon(Icons.Default.Layers, null) }, label = { Text("Modellar") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Send, null) }, label = { Text("Telegram") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Terminal, null) }, label = { Text("Root/Log") })
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            when (tab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(messages) { item ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = CardDark),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(
                                        "${item.roleLabel}${if (item.modelName.isNotBlank()) " • ${item.modelName}" else ""}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (item.isSystem) Color(0xFFFBBF24) else AccentGreen
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(item.text, fontSize = 13.sp, color = Color(0xFFE2E8F0))
                                }
                            }
                        }
                    }

                    attachedMedia?.let { att ->
                        Spacer(Modifier.height(6.dp))
                        AssistChip(
                            onClick = { attachedMedia = null },
                            label = { Text("${att.fileName} (${att.requiredCapability().name}) ×", fontSize = 11.sp) },
                            leadingIcon = { Icon(Icons.Default.AttachFile, null, modifier = Modifier.size(16.dp)) }
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            filePicker.launch(arrayOf("image/*", "video/*", "audio/*", "application/pdf", "text/*"))
                        }) {
                            Icon(Icons.Default.AttachFile, contentDescription = "Fayl biriktirish", tint = Color(0xFF94A3B8))
                        }
                        IconButton(onClick = {
                            runCatching {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "uz-UZ")
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Buyrug'ingizni ayting...")
                                }
                                voiceLauncher.launch(intent)
                            }.onFailure {
                                reportObstacle("Ovozli kiritish ishlamadi", "Qurilmada Speech Recognition topilmadi.", "Google ilovasini yoqing yoki matn bilan yozing.")
                            }
                        }) {
                            Icon(Icons.Default.Mic, contentDescription = "Ovozli buyruq", tint = AccentBlue)
                        }
                        OutlinedTextField(
                            value = promptInput,
                            onValueChange = { promptInput = it },
                            placeholder = { Text("Buyruq yozing yoki ayting...", fontSize = 13.sp) },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        Spacer(Modifier.width(6.dp))
                        Button(
                            enabled = !isRunning && (promptInput.isNotBlank() || attachedMedia != null),
                            onClick = {
                                val text = promptInput.trim().ifBlank { "Biriktirilgan faylni tahlil qil." }
                                val mediaList = listOfNotNull(attachedMedia)
                                promptInput = ""
                                attachedMedia = null
                                isRunning = true
                                messages = messages + AgentMessageItem("Siz", mediaList.firstOrNull()?.fileName.orEmpty(), text)
                                scope.launch {
                                    try {
                                        // 1) Try direct device command first (screenshot, Google search, open app, logcat, etc.)
                                        val directOutcome = if (mediaList.isEmpty()) actionRouter.tryExecuteDirect(text) else null
                                        if (directOutcome != null) {
                                            when (directOutcome) {
                                                is ActionOutcome.Success -> {
                                                    messages = messages + AgentMessageItem(directOutcome.title, "Qurilma", directOutcome.detail)
                                                    logs = listOf("[ok] ${directOutcome.title}") + logs
                                                    if (ttsEnabled) speaker.speak("${directOutcome.title}. ${directOutcome.detail.take(140)}")
                                                }
                                                is ActionOutcome.Obstacle -> {
                                                    reportObstacle(directOutcome.title, directOutcome.reason, directOutcome.fixHint)
                                                }
                                                is ActionOutcome.NeedsApproval -> {
                                                    pendingRootCmd = directOutcome.command
                                                    messages = messages + AgentMessageItem("Tasdiq kutilmoqda", "Xavfsizlik", directOutcome.reason, isSystem = true)
                                                    if (ttsEnabled) speaker.speak("Bu buyruq uchun tasdiqlashingiz kerak.")
                                                }
                                            }
                                            return@launch
                                        }

                                        // 2) Otherwise run full multi-agent coding / multimodal pipeline
                                        val st = orchestrator.runCycle(
                                            goal = text,
                                            currentDiff = "",
                                            recentLog = logs.firstOrNull().orEmpty(),
                                            attachments = mediaList
                                        ) { ev, _ ->
                                            messages = messages + ev
                                            refreshStatuses()
                                        }
                                        tokensUsed += st.totalTokens

                                        if (tgAutoPost && securePrefs.telegramBotToken.isNotBlank() && securePrefs.telegramChannelId.isNotBlank()) {
                                            val postDraft = telegram.draftCreativePost(
                                                router = router,
                                                goal = text,
                                                summary = "Reja: ${st.plan}\nReviewer: ${st.lastReview}"
                                            )
                                            if (tgRequireApproval) {
                                                pendingTelegramDraft = postDraft
                                            } else {
                                                val res = telegram.sendPost(postDraft)
                                                logs = listOf("[telegram] ${res.detail}") + logs
                                            }
                                        }
                                    } catch (e: Exception) {
                                        reportObstacle("Bajarishda xatolik", e.message ?: "Noma'lum xato", "Internet va API kalitlarni tekshiring.")
                                    } finally {
                                        isRunning = false
                                        refreshStatuses()
                                    }
                                }
                            }
                        ) { Text(if (isRunning) "..." else "Go") }
                    }
                }

                1 -> {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Text("API Kalitlar (shifrlangan)", fontWeight = FontWeight.SemiBold, color = Color.White)
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = geminiKeyText,
                                onValueChange = { geminiKeyText = it },
                                label = { Text("Gemini API Key") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = openRouterKeyText,
                                onValueChange = { openRouterKeyText = it },
                                label = { Text("OpenRouter API Key (Claude / GPT)") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    securePrefs.geminiApiKey = geminiKeyText
                                    securePrefs.openRouterApiKey = openRouterKeyText
                                    logs = listOf("API kalitlar shifrlangan xotiraga saqlandi.") + logs
                                }) { Text("Saqlash") }
                                OutlinedButton(onClick = {
                                    router.resetAllCooldowns()
                                    refreshStatuses()
                                }) { Text("Limitlarni tiklash") }
                            }
                        }
                        items(modelStatuses) { st ->
                            Card(colors = CardDefaults.cardColors(containerColor = CardDark)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(st.displayName, fontWeight = FontWeight.Medium, color = Color.White)
                                        Text(st.capabilities.joinToString(" • ") { it.name }, fontSize = 10.sp, color = Color(0xFF94A3B8))
                                    }
                                    Text(
                                        if (st.cooldownRemainingSec > 0) "${st.cooldownRemainingSec}s" else "Tayyor",
                                        fontSize = 11.sp,
                                        color = if (st.cooldownRemainingSec > 0) AccentRose else AccentGreen
                                    )
                                }
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            Text("Telegram Kanal & AI Post", fontWeight = FontWeight.SemiBold, color = Color.White)
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = tgTokenText,
                                onValueChange = { tgTokenText = it },
                                label = { Text("Bot Token (@BotFather)") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = tgChannelText,
                                onValueChange = { tgChannelText = it },
                                label = { Text("Channel ID (@kanal yoki -100...)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Sikl tugaganda AI post tayyorlash", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                                Switch(checked = tgAutoPost, onCheckedChange = { tgAutoPost = it })
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Joylashtirishdan oldin tasdiqlash", fontSize = 13.sp, color = Color(0xFFE2E8F0))
                                Switch(checked = tgRequireApproval, onCheckedChange = { tgRequireApproval = it })
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(onClick = {
                                securePrefs.telegramBotToken = tgTokenText
                                securePrefs.telegramChannelId = tgChannelText
                                securePrefs.telegramAutoPost = tgAutoPost
                                securePrefs.telegramRequireApproval = tgRequireApproval
                                tgStatus = "Telegram sozlamalari saqlandi."
                            }) { Text("Sozlamalarni saqlash") }
                        }
                        item {
                            HorizontalDivider(color = Color(0xFF273245))
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = draftText,
                                onValueChange = { draftText = it },
                                label = { Text("Qo'lda yoki AI post matni") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 3
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        tgStatus = "AI post yozmoqda..."
                                        runCatching {
                                            draftText = telegram.draftCreativePost(
                                                router,
                                                "Zegko AI loyihasidagi oxirgi yangilanish",
                                                messages.takeLast(3).joinToString("\n") { "${it.roleLabel}: ${it.text}" }
                                            )
                                            tgStatus = "Kreativ post tayyor!"
                                        }.onFailure { tgStatus = "Xato: ${it.message}" }
                                    }
                                }) { Text("AI post tuzish") }
                                Button(
                                    enabled = draftText.isNotBlank(),
                                    onClick = {
                                        scope.launch {
                                            val res = telegram.sendPost(draftText)
                                            tgStatus = res.detail
                                            logs = listOf("[telegram] ${res.detail}") + logs
                                        }
                                    }
                                ) { Text("Kanalga yuborish") }
                            }
                            if (tgStatus.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(tgStatus, fontSize = 12.sp, color = AccentGreen)
                            }
                        }
                    }
                }

                3 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scope.launch {
                                    val res = CommandGuard.execute("logcat -d -t 20 *:E")
                                    logs = listOf("[${res.exitCode}] ${res.output.take(300)}") + logs
                                }
                            }
                        ) { Text("logcat") }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                pendingRootCmd = MediaCommandBuilder.trimVideo(
                                    "/sdcard/Movies/input.mp4",
                                    "00:00:05",
                                    "10",
                                    "/sdcard/Movies/clip.mp4"
                                )
                            }
                        ) { Text("FFmpeg") }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = { pendingRootCmd = "rm -rf /data/local/tmp/cache/*" }
                        ) { Text("su test") }
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(logs) { line ->
                            Card(colors = CardDefaults.cardColors(containerColor = CardDark)) {
                                Text(
                                    line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color(0xFFCBD5E1),
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingTelegramDraft?.let { preview ->
        AlertDialog(
            onDismissRequest = { pendingTelegramDraft = null },
            title = { Text("Telegram kanalga post tasdig'i") },
            text = { Text(preview, fontSize = 13.sp) },
            confirmButton = {
                Button(onClick = {
                    pendingTelegramDraft = null
                    scope.launch {
                        val res = telegram.sendPost(preview)
                        logs = listOf("[telegram] ${res.detail}") + logs
                    }
                }) { Text("Joylashtirish") }
            },
            dismissButton = {
                TextButton(onClick = { pendingTelegramDraft = null }) { Text("Bekor qilish") }
            }
        )
    }

    pendingRootCmd?.let { cmd ->
        val risk = CommandGuard.classify(cmd)
        AlertDialog(
            onDismissRequest = { pendingRootCmd = null },
            title = { Text("Buyruqni tasdiqlash") },
            text = {
                Text(
                    if (risk == CommandRisk.BLOCKED) "Bu buyruq xavfsizlik filtri tomonidan bloklangan:\n$cmd"
                    else "Quyidagi buyruqni bir marta bajarishga ruxsat berasizmi?\n\n$cmd"
                )
            },
            confirmButton = {
                if (risk != CommandRisk.BLOCKED) {
                    Button(onClick = {
                        val toRun = cmd
                        pendingRootCmd = null
                        scope.launch {
                            val res = CommandGuard.execute(toRun, userApproved = true)
                            if (res.exitCode == 0) {
                                logs = listOf("[approved:0] ${res.output}") + logs
                            } else {
                                reportObstacle("Buyruq xato bilan tugadi", res.output.take(220), "Root ruxsatini va buyruq parametrlarini tekshiring.")
                            }
                        }
                    }) { Text("Tasdiqlash") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    logs = listOf("Buyruq rad etildi: $cmd") + logs
                    pendingRootCmd = null
                }) { Text("Bekor qilish") }
            }
        )
    }
}
