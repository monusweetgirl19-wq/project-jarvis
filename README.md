# C.Y.R.U.S. — Cognitive Yield-based Responsive Utility System

A free, open-source Android AI assistant built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **Android Keystore**, **OpenRouter free-model auto-fallback**, **WhatsApp & Instagram NotificationListener read/reply**, and **optional bundled offline `"Hey Cyrus"` wake-word detection (`sherpa-onnx` Zipformer KWS)**.

Zero paid APIs. Zero subscriptions. Zero Termux. Zero developer setup.

---

## Quick Start (`v1.1.1` Stability Mode)

1. **Install the APK** (`CYRUS-arm64-debug.apk` for modern phones, or `CYRUS-debug.apk` universal) on Android 8.0+ (API 26–35).
2. Open **C.Y.R.U.S.** → tap **Setup** (or the gear icon):
   - **Microphone** — tap-to-speak voice input (and optional *"Hey Cyrus"* wake word).
   - **Display Over Other Apps** — minimal static floating button above other apps.
   - **Notifications** — shows a clear status indicator when active.
   - *(Optional)* **Notification Access** — lets C.Y.R.U.S. read and reply to **WhatsApp** & **Instagram** messages on command.
   - *(Optional)* **Accessibility Service** — global actions only (Home, Back, Recents, Notifications, Quick Settings, Screenshot). Never reads screen text.
3. **Add your free OpenRouter API key** (see guide below) in **Settings → AI Engine → Save Key → Test**.
4. **Stability Defaults:** All flashy animations are removed, and **Wake Word (`"Hey Cyrus"`)** + **Screen-Edge Glow** default to **OFF** so baseline voice, chat, and notifications run rock-solid first. If an unexpected crash ever occurs, C.Y.R.U.S. saves the stack trace locally and shows a **Last Crash Report** banner with a **Copy** button.

---

## OpenRouter API Key Setup & Troubleshooting Guide

1. **Create a free key:** Go to [openrouter.ai/keys](https://openrouter.ai/keys), sign in, click **Create Key**, give it a name (e.g. `CYRUS`), leave the credit limit blank (free models cost `$0`), and copy the full key starting with `sk-or-v1-...`.
2. **Enable free model privacy policy (most common reason free keys fail!):**
   - Go to [openrouter.ai/settings/privacy](https://openrouter.ai/settings/privacy).
   - Turn ON **"Enable free endpoints that may publish prompts"** (OpenRouter blocks free models with `HTTP 404: No endpoints found matching your data policy` if this is off).
3. **Paste cleanly in C.Y.R.U.S.:**
   - Open **Settings → AI Engine — OpenRouter**.
   - Paste the key (do not type `Bearer `; the app also strips accidental quotes/newlines/`Bearer ` prefixes automatically).
   - Tap **Save Key**, then tap **Test**.
4. **Check other toggles:**
   - Keep **Free Models Only (Safety Guard)** **ON** (`$0` guaranteed).
   - Make sure **Offline Local AI Mode** is **OFF** (if it's ON, C.Y.R.U.S. never calls OpenRouter).
   - Tap the **Refresh** icon next to **Model Priority** so retired models are replaced with current free models (top priority: `openrouter/free`).
5. **What `Test` / errors mean:**
   - **`Key verified • X free chat models ready`** — Key works!
   - **`HTTP 401`** — Invalid, revoked, or truncated key. Generate a fresh one at `openrouter.ai/keys`.
   - **`HTTP 404 / data policy`** — Enable free endpoints at `openrouter.ai/settings/privacy`.
   - **`HTTP 429`** — Free-tier rate limit (~20 req/min, ~50 req/day on new accounts with `$0` credits). Wait a minute or let auto-fallback switch models.

---

## Highlights

- **Minimal Stability UI:** Static status orb, static floating button (tap to listen, long-press to open app), and zero full-screen animated overlay windows.
- **In-App Local Crash Reporter:** Saves the last uncaught exception to `filesDir/last_crash.txt` (never uploaded) with **View**, **Copy**, and **Dismiss** controls on the main screen.
- **Hardened Offline `"Hey Cyrus"` Wake Word (`sherpa-onnx` v2.0.4, optional):** Bundles the `5.1 MB` int8 English **Zipformer GigaSpeech 3.3M** keyword spotter with 11 verified BPE phonetic variants for `"Hey Cyrus"`. Disabled by default in `v1.1.1` stability mode; synchronized native calls prevent use-after-free crashes when enabled.
- **OpenRouter Free-Model Auto-Fallback:** Verifies real `$0` pricing, prioritizes **`openrouter/free`** + live text chat models, excludes audio/music endpoints, validates keys against `/api/v1/key`, and auto-switches on HTTP 429/402/5xx/timeouts.
- **WhatsApp & Instagram Read & Reply:** Official Android `NotificationListenerService` + `RemoteInput` inline replies with **Confirm Before Sending** enabled by default.
- **Native Device Actions:** Open apps, set alarms & timers, toggle flashlight/torch, run system diagnostics (battery/RAM/storage), web search, open URLs, read clipboard.
- **Persistent Room Memory Core:** Local SQLite memory with heuristic fact capture and full CRUD Manager screen.
- **Thread-Safe British English TTS & Hardened `SpeechRecognizer`:** Runs TTS voice IPC off the main thread and resets stuck recognizer instances automatically.

---

## Building from Source

```bash
./gradlew :core:testDebugUnitTest :ai:testDebugUnitTest :memory:testDebugUnitTest :deviceintegration:testDebugUnitTest
./gradlew :app:assembleDebug                    # Universal APK
./gradlew :app:assembleDebug -PabiSplit=arm64   # Slim arm64-v8a APK
```

`wakeword/build.gradle.kts` automatically downloads `sherpa-onnx-static-link-onnxruntime-2.0.4.aar` on first build if it isn't already present in `wakeword/libs/`.
