# J.A.R.V.I.S. — Free, Open-Source Android AI Assistant

A futuristic, Iron Man / Gemini Live inspired personal AI assistant for Android built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **Android Keystore**, **OpenRouter free-model auto-fallback**, and **bundled offline "Hey Jarvis" wake-word detection (openWakeWord + ONNX Runtime)**.

Zero paid APIs. Zero subscriptions. Zero Termux. Zero developer setup.

---

## Quick Start (Zero Developer Setup)

1. **Install the APK** (`JARVIS-debug.apk`) on your Android phone or tablet (Android 8.0 / API 26 or newer; Android 14–15 supported).
2. Open **JARVIS** and tap **Setup** (or the gear icon):
   - **Grant Microphone** — enables voice input and offline *"Hey Jarvis"* wake-word detection.
   - **Grant Display Over Other Apps** — enables the floating Arc Reactor bubble and Gemini-style screen-edge listening glow.
   - **Grant Notifications** — displays a clear foreground indicator whenever the microphone is active.
   - *(Optional)* **Enable Accessibility Service** — strictly for global actions (`go home`, `go back`, `open notifications`, `quick settings`, `take a screenshot`). JARVIS sets `canRetrieveWindowContent="false"` and **never** reads your screen, messages, or passwords.
3. **Add your free OpenRouter API key**:
   - Create a free account at [openrouter.ai](https://openrouter.ai) and generate an API key at [openrouter.ai/keys](https://openrouter.ai/keys).
   - Paste it into **Settings → AI Engine → OpenRouter API Key** and tap **Save Key**.
   - Your key is encrypted locally using **Android Keystore (AES-256-GCM)** and is redacted from all logs.
   - JARVIS automatically discovers verified **$0 / free** models from OpenRouter and switches between them automatically if a model hits HTTP 429 rate limits, quota exhaustion, or temporary downtime.
4. **Minimize to the floating bubble** and tap it anywhere — or say **"Hey Jarvis"** hands-free!

---

## Key Features Implemented

### 1. Floating Arc Reactor Bubble (`:overlay`, `:animations`)
- Custom lightweight Canvas-rendered miniature Arc Reactor floating above other apps.
- Draggable anywhere on screen with smooth edge-snapping and persisted position.
- Configurable size (48–88 dp), opacity (40–100%), accent theme, and start-on-boot toggle.
- Live microphone-active indicator dot.

### 2. Animated Wake-Up & Gemini-Style Screen-Edge Glow (`:animations`, `:overlay`)
- Full-screen transparent overlay (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) that **never blocks touches** in other apps.
- Rotating `SweepGradient` glowing borders around all four screen edges, reacting in real time to microphone amplitude.
- Expanding circular shockwave + outward particle burst and procedural `AudioTrack` sci-fi wake chime.
- Distinct visual states: `IDLE` (zero redraws for battery savings), `ACTIVATING`, `LISTENING`, `PROCESSING`, `SPEAKING`, and `ERROR`.

### 3. Offline "Hey Jarvis" Wake Word (`:wakeword`)
- Bundles official **openWakeWord v0.5.1** ONNX models directly inside the APK (`3.6 MB` total):
  - `melspectrogram.onnx`
  - `embedding_model.onnx`
  - `hey_jarvis_v0.1.onnx`
- Runs 100% offline via **ONNX Runtime for Android** (`com.microsoft.onnxruntime:onnxruntime-android`).
- Configurable sensitivity slider, consecutive-frame smoothing, cooldown debounce, and automatic microphone handoff to Android `SpeechRecognizer`.
- Clearly displays a foreground notification while microphone monitoring is active.

### 4. OpenRouter Free-Model Discovery & Automatic Fallback (`:ai`)
- Calls OpenRouter's live `/api/v1/models` endpoint and **strictly verifies zero pricing** (`prompt == 0`, `completion == 0`, and `request/image == 0` if present). Never trusts a `:free` suffix alone.
- **Free Models Only** safety guard is **ON by default** so paid requests cannot be sent without explicit user confirmation.
- Intelligent fallback manager handles:
  - `HTTP 429` (rate limit) — honors `Retry-After` or exponential backoff.
  - `HTTP 402` (quota exhausted) — applies extended cooldown and switches immediately.
  - `HTTP 404` (removed model) — marks unavailable and moves on.
  - `HTTP 5xx`, timeouts, empty responses — short cooldown and instant retry on next model.
  - `HTTP 401/403` (invalid API key) — aborts immediately with a clear error message.
- Re-checks cooled-down models every 60 seconds and posts subtle fallback banners in the main UI.
- Full model priority UI: reorder up/down, enable/disable, view live health/latency/cooldowns, refresh free models, and reset cooldowns.

### 5. Local / Offline Fallback (`:ai`)
- When offline, in Local AI Mode, or before an API key is configured, JARVIS remains functional with:
  - Native Android commands (open apps, alarms, settings, time, date, clipboard).
  - Safe local arithmetic evaluator (e.g., *"What is 128 * 24?"*).
  - Saved memory recall & greetings.
  - Hardware capability analyzer (RAM, CPU cores, free storage) explaining whether your device can run an optional quantized 1B–3B local model (such as MediaPipe `.task` or `llama.cpp` `.gguf`). Note: multi-gigabyte LLM weights are **not** bundled inside the APK to keep downloads fast and usable on all devices.

### 6. Voice Input & British English Output (`:voice`)
- Uses Android's built-in **`SpeechRecognizer`** (live RMS reactivity, partial transcripts, auto-punctuation, interruption).
- Uses Android's built-in **`TextToSpeech`** preferring **British English (`en-GB`)** offline voices when installed, with selectable system voices, adjustable speech rate and pitch, stop-speaking interruption, and optional hands-free auto-listen loop.

### 7. Persistent Memory Core (`:memory`)
- Local **Room SQLite** database storing conversations, messages, long-term memories, and rolling session summaries.
- Zero-token local heuristic extractor captures explicit facts (e.g., *"Remember that I prefer dark coffee"*, *"My name is …"*).
- Dedicated **Memory Manager** screen: search, add, edit, pin, delete memories, toggle memory on/off, or clear chat history.

### 8. Native Android System Integration (`:deviceintegration`)
- Open installed apps by name (`"Open YouTube"`).
- Set alarms via Android intents (`"Set an alarm for 7:30 AM called gym"`).
- Open system settings (`"Open Wi-Fi settings"`, `"Open Bluetooth settings"`, `"Open Settings"`).
- Tell current time and date.
- Web search (`"Search the web for …"`) and open URLs (`"Open openrouter.ai"`).
- Read clipboard on user action.
- Optional Accessibility global actions (Home, Back, Recents, Notifications, Quick Settings, Screenshot).

---

## Architecture (10 Modular Gradle Projects)

```
jarvis/
├── app/                # Application orchestrator, MainActivity, JarvisMainScreen, manifest & icons
├── core/               # StateFlow hub, DataStore settings, Android Keystore vault, logger, permissions
├── animations/         # ArcReactorOrb, EdgeGlowView, FloatingBubbleVisual, WakeUpParticleBurst, SFX
├── memory/             # Room SQLite DB, entities, DAOs, repository, heuristic extractor
├── ai/                 # OpenRouter client, strict free discovery, ModelFallbackManager, LocalAiEngine
├── voice/              # Android SpeechRecognizer & TextToSpeech (British English preference)
├── wakeword/           # Bundled openWakeWord v0.5.1 ONNX models + AudioRecord streaming engine
├── deviceintegration/  # Command parser, native intent executor, opt-in AccessibilityService
├── overlay/            # Foreground service, native Arc Reactor bubble, edge glow overlay, BootReceiver
└── settings/           # Settings dashboard (6 sections) & MemoryManagerScreen
```

---

## Privacy & Permissions Summary

| Permission | Why It Is Needed | Required? |
|---|---|---|
| `INTERNET` / `ACCESS_NETWORK_STATE` | Communicate with OpenRouter free models and check connectivity. | Yes (for cloud AI) |
| `RECORD_AUDIO` | Voice commands and offline *"Hey Jarvis"* wake word. | For voice |
| `SYSTEM_ALERT_WINDOW` | Floating bubble and non-blocking screen-edge listening glow. | For overlay |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MICROPHONE` | Keeps bubble and wake-word running with a visible notification. | For overlay/wake word |
| `POST_NOTIFICATIONS` | Shows clear active-microphone status on Android 13+. | Recommended |
| `RECEIVE_BOOT_COMPLETED` | Optional "Start on Boot" support. | Optional |
| `SET_ALARM` | Launch clock alarm intent when requested. | Optional |
| Accessibility Service | Global nav actions only (cannot read screen text). | Optional |

---

## Building from Source

Requirements: JDK 17+, Android SDK 35 (`build-tools;35.0.0`, `platforms;android-35`), Gradle 8.8+.

```bash
gradle :app:assembleDebug
gradle :core:testDebugUnitTest :ai:testDebugUnitTest :memory:testDebugUnitTest :deviceintegration:testDebugUnitTest
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`.
