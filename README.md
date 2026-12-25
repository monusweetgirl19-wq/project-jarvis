# C.Y.R.U.S. — Cognitive Yield-based Responsive Utility System

A futuristic, free, open-source Android AI assistant built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room**, **Android Keystore**, **OpenRouter free-model auto-fallback**, **WhatsApp & Instagram NotificationListener read/reply**, and **bundled offline `"Hey Cyrus"` wake-word detection (`sherpa-onnx` Zipformer KWS)**.

Zero paid APIs. Zero subscriptions. Zero Termux. Zero developer setup.

---

## Quick Start

1. **Install the APK** (`CYRUS-arm64-debug.apk` for modern phones, or `CYRUS-debug.apk` universal) on Android 8.0+ (API 26–35).
2. Open **C.Y.R.U.S.** → tap **Setup** (or the gear icon):
   - **Microphone** — voice input & offline *"Hey Cyrus"* wake word.
   - **Display Over Other Apps** — floating Arc Reactor orb & GPU screen-edge listening glow.
   - **Notifications** — shows a clear indicator when the microphone is active.
   - *(Optional)* **Notification Access** — lets C.Y.R.U.S. read and reply to **WhatsApp** & **Instagram** messages on command.
   - *(Optional)* **Accessibility Service** — global actions only (Home, Back, Recents, Notifications, Quick Settings, Screenshot). Never reads screen text.
3. **Add your free OpenRouter API key** from [openrouter.ai/keys](https://openrouter.ai/keys) in **Settings → AI Engine → Save Key** and tap **Test** (verifies against OpenRouter's authenticated `/api/v1/key` endpoint).
4. **Minimize to the floating orb** — tap it or say **"Hey Cyrus"** anytime! (Long-press the orb or tap the notification to open the full app.)

---

## Highlights

- **Background-Only Floating Orb & GPU Edge Glow:** Saying **"Hey Cyrus"** or tapping the orb keeps you inside your current app — the orb shows its **thinking animation**, screen edges light up smoothly (hardware-accelerated, `View.GONE` when idle), and C.Y.R.U.S. listens and speaks aloud over any app.
- **Offline `"Hey Cyrus"` Wake Word (`sherpa-onnx` v2.0.4):** Bundles the `5.1 MB` int8 English **Zipformer GigaSpeech 3.3M** keyword spotter with BPE tokens for `"Hey Cyrus"` and phonetic variants — runs 100% locally with zero retraining or cloud APIs.
- **OpenRouter Free-Model Auto-Fallback:** Verifies real `$0` pricing, prioritizes **`openrouter/free`** + live text chat models, excludes audio/music endpoints, validates keys against `/api/v1/key`, and auto-switches on HTTP 429/402/5xx/timeouts.
- **WhatsApp & Instagram Read & Reply:** Official Android `NotificationListenerService` + `RemoteInput` inline replies with **Confirm Before Sending** enabled by default.
- **Native Device Actions:** Open apps, set alarms & timers, toggle flashlight/torch, run system diagnostics (battery/RAM/storage), web search, open URLs, read clipboard.
- **Persistent Room Memory Core:** Local SQLite memory with heuristic fact capture and full CRUD Manager screen.
- **British English TTS & `SpeechRecognizer`:** Adjustable rate/pitch, voice picker, interruptible speech.

---

## Building from Source

```bash
./gradlew :core:testDebugUnitTest :ai:testDebugUnitTest :memory:testDebugUnitTest :deviceintegration:testDebugUnitTest
./gradlew :app:assembleDebug                    # Universal APK
./gradlew :app:assembleDebug -PabiSplit=arm64   # Slim arm64-v8a APK
```

`wakeword/build.gradle.kts` automatically downloads `sherpa-onnx-static-link-onnxruntime-2.0.4.aar` on first build if it isn't already present in `wakeword/libs/`.
