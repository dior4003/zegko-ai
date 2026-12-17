![Zegko AI Banner](assets/branding/github_banner_1280x640.png)

# Zegko AI v1.0.0.1 (Android + Web + Multimodal Telegram Bot)

## v4 da qo'shilgan yangi qismlar (`assistant/`)
- **`DeviceActions.kt`**:
  - `takeScreenshot()` — `libsu` orqali `screencap -p`. Root bo'lmasa xato/to'siq sababi va yechimi bilan qaytaradi.
  - `screenshotAndAnalyze(router)` — skrinshot olib, **Gemini Vision** (`VISION` capability) ga tahlil uchun yuboradi.
  - `searchWeb(context, query)` — `Intent.ACTION_WEB_SEARCH` (yoki brauzer fallback) orqali Google qidiruvni ochadi.
  - `openApp(context, name)` — o'rnatilgan ilovalarni nomi bo'yicha topib ochadi.
  - `readCrashLogs()` — `logcat` xatolarini xavfsiz o'qiydi va maxfiy tokenlarni yashiradi.
  - `VoiceSpeaker` (`TextToSpeech`) — javoblar hamda xato/to'siq xabarlarini ovozli o'qib beradi (yuqori paneldan yoqish/o'chirish mumkin).
- **`ActionRouter.kt`**:
  - Foydalanuvchi buyruqlarini (`"Skrinshot ol va Google'dan qidir"`, `"YouTube och"`, `"logcat o'qi"`, `"cmd:..."`, `"tg:..."`) to'g'ridan-to'g'ri bajaradi.
  - Har qanday to'siq (`ActionOutcome.Obstacle`) chiqqanda chatda sababi va yechimini ko'rsatib, TTS yoqilgan bo'lsa ovozli ogohlantiradi.
  - Qolgan kodlash/media vazifalarini esa `Orchestrator` (`Planner -> Coder -> Reviewer`) ga uzatadi.

## GitHub Actions build
Fayllarni GitHub `main` branch'iga yuklang — Actions avtomatik ravishda `zegko-ai-debug-apk`, `zegko-ai-web-preview` va `zegko-ai-telegram-bot` artefaktlarini yaratadi.


## Brending resurslari (`assets/branding/` va `app/src/main/res/`)
- `mipmap-mdpi` .. `mipmap-xxxhdpi` — Android `ic_launcher.png` va dumaloq `ic_launcher_round.png` (48px – 192px).
- `drawable/zegko_logo.png` — Ilova ichidagi logotip (256x256).
- `assets/branding/play_store_icon_512.png` — Play Store ikonkasi (512x512).
- `assets/branding/telegram_bot_avatar_512.png` — Telegram bot va kanal dumaloq avatari (512x512).
- `assets/branding/github_banner_1280x640.png` — GitHub social preview va README banneri (1280x640).
- `assets/branding/banner_1600x900.png` — Keng ekranli banner (1600x900).
- `assets/branding/banner_1200x400.png` — Web / header banneri (1200x400).
