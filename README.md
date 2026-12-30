# DayLens AI

Offline-first Android personal productivity, digital wellbeing, health, and AI reflection coach built with Kotlin, Jetpack Compose (Material 3), Room, WorkManager, Android Health Connect, and least-privilege Google Drive sync.

---

## 1. Architecture & Features Overview

- **Offline-First Room Storage (`DayLensDatabase`)**: All plans, voice/text check-ins, app usage snapshots, Health Connect summaries, AI chat history, generated reports, and sync queue state persist locally in SQLite via Room.
- **Deterministic 100-Point Daily Rubric (`DailyScoreCalculator`)**: Computed strictly in Kotlin (never hallucinated by an LLM) across five customizable pillars that normalize to 100:
  - **Plan Completion** (default `30` pts, priority-weighted)
  - **Productive / Deep Work** (default `25` pts)
  - **Digital Discipline** (default `15` pts, distracting + total screen + late-night penalties)
  - **Health** (default `15` pts, steps, sleep, workouts)
  - **Consistency & Check-Ins** (default `15` pts)
- **Multilingual AI Coach (Uzbek `uz` / English `en` / Russian `ru`)**: Supports Google Gemini REST and any OpenAI-compatible REST endpoint (including local LAN Ollama/LM Studio). Includes tomorrow-plan critique & revision, multi-clause natural-language activity parsing (with deterministic offline fallback in `NaturalLanguageActivityParser`), and strict `AiJsonParser` schema repair.
- **Hierarchical Reports (`PDF`, `Markdown`, `JSON`)**:
  - **Daily** -> **Weekly** (aggregates <= 7 daily rollups) -> **Monthly** (aggregates 4–5 weekly nodes) -> **Yearly** (aggregates 12 monthly nodes), with Pearson correlations and **Private Day** (`isPrivateDay`) redaction.
- **Least-Privilege Google Drive Sync (`drive.file` scope)**:
  - Uploads only files created by DayLens AI using `https://www.googleapis.com/auth/drive.file` into:
    - `DayLensAI/Reports/YYYY/Daily/` (`YYYY-MM-DD_report.{pdf,md,json}`)
    - `DayLensAI/Reports/YYYY/Weekly/` (`YYYY-Www_report.{pdf,md,json}`)
    - `DayLensAI/Reports/YYYY/Monthly/` (`YYYY-MM_report.{pdf,md,json}`)
    - `DayLensAI/Reports/YYYY/Yearly/` (`YYYY_report.{pdf,md,json}`)
    - `DayLensAI/Backups/` (`daylens_backup_v1_YYYY-MM-DD.json`)

---

## 2. One-Time Google Cloud Console Setup (for Google Drive Sync)

DayLens AI uses Android OAuth (`package name + SHA-1` verification). **No OAuth client secret is ever embedded in code.**

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create/select a project.
2. **Enable Google Drive API**:
   - Go to **APIs & Services -> Library**, search for **Google Drive API**, and click **Enable**.
3. **Configure OAuth Consent Screen**:
   - Go to **APIs & Services -> OAuth consent screen**.
   - Choose **External** (Testing mode) -> fill in App name (`DayLens AI`), User support email, and Developer contact email.
   - Under **Scopes**, add:
     ```text
     https://www.googleapis.com/auth/drive.file
     ```
   - Under **Test users**, add your own Gmail account.
4. **Create OAuth 2.0 Client ID -> Android**:
   - Go to **APIs & Services -> Credentials -> Create Credentials -> OAuth client ID**.
   - Application type: **Android**
   - Package name: `com.daylens.ai`
   - Get your **debug SHA-1 fingerprint** with either command:
     ```bash
     ./gradlew signingReport
     ```
     or directly via `keytool`:
     ```bash
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android
     ```
     *(On Windows PowerShell, use `%USERPROFILE%\.android\debug.keystore`.)*
   - Paste the `SHA1` hex value into the Android OAuth client form and click **Create**.

---

## 3. Phone Permissions & Reliability Checklist

After installing on a real Android phone (Android 8.0+ / API 26+, target Android 16 / API 36), grant these permissions so automatic tracking and nightly reports run reliably:

1. **Usage Access** *(required for Screen Time & App Category tracking)*:
   - `Settings -> Apps -> Special app access -> Usage access -> DayLens AI -> Allow`
2. **Android Health Connect** *(required for Steps, Sleep, Workouts, Heart Rate)*:
   - Open DayLens AI `Settings` (or Health card) and grant read permissions in **Health Connect** for Steps, Active Calories, Exercise, Sleep, and Heart Rate.
3. **Notifications & Exact Alarms** *(required for Plan Reminders & Proactive Nudges)*:
   - Allow **Notifications** (`POST_NOTIFICATIONS`) when prompted.
   - Allow **Alarms & reminders** (`Settings -> Apps -> DayLens AI -> Alarms & reminders -> Allow setting alarms and reminders`).
4. **Disable Aggressive OEM Battery Optimization** *(Xiaomi/MIUI, Samsung OneUI, Oppo/Realme, Vivo)*:
   - `Settings -> Apps -> DayLens AI -> Battery -> Unrestricted` (or disable battery optimization) so nightly `WorkManager` report generation (`22:30` default) and Drive sync are not killed in the background.

---

## 4. Build, Install & Configure AI Keys

1. **Run unit tests** (pure JVM):
   ```bash
   ./gradlew testDebugUnitTest
   ```
2. **Build & install the Debug APK onto your connected Android phone**:
   ```bash
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
3. **Enter your AI API Key inside the app**:
   - Open DayLens AI -> **Settings** tab.
   - Choose **Google Gemini API** (default model `gemini-2.5-flash`) or **OpenAI-Compatible REST** (e.g. `https://api.openai.com/v1` + `gpt-4o-mini`, or a local LAN Ollama URL).
   - Paste your API key and tap Save. Keys are encrypted locally via **Android Keystore AES-256-GCM** (`KeystoreSecretStore`) and are never included in JSON backups or logs.
