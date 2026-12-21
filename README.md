# Skydive Pixel

Talk to your Pixel 11 Pro and let it drive the screen — completely offline, with no cloud API and no root. Nothing leaves the phone.

Built after seeing Paolo Rosson's local Skydive demo, adapted to run directly on Tensor G6 with Google's LiteRT-LM NPU runtime and faster local speech recognition.

## How it works

- **Fast path (no model):** Most commands never touch the NPU. An Accessibility service reads the live UI tree and handles navigation, scrolling, typing, search, app launches, ordinals ("open the second ramen"), and direct taps in a few tens of milliseconds.
- **Vision fallback (Tensor G6 NPU):** Questions about what's on screen ("what's the cheapest ramen on this menu?") and multi-step or ambiguous taps wake **Gemma 4 E2B IT** compiled specifically for Tensor G6 (`litertlm-android` 0.21.0 + `litert-npu-runtime-google-tensor` 2.5.0). Screenshots get numbered badges over clickable elements so the model picks an element ID instead of guessing raw coordinates (with a normalized coordinate fallback if needed). **Gemma 4 E4B IT** is also available in the Models tab on GPU/CPU.
- **Local speech-to-text:** Uses **sherpa-onnx** 2.0.4 with **Parakeet TDT 0.6B v3 int8** (fast EN/FR + 23 European languages) and **Silero VAD v5**. **Moonshine Tiny EN int8** is available if you want a smaller English-only download. Before downloading any STT model, it falls back to Android's built-in offline `SpeechRecognizer`.
- **Guardrails:** Payment, checkout, purchase, subscription, and banking/wallet actions are always blocked (English and French, hardcoded in [SafetyGuard.kt](app/src/main/java/com/skydive/pixel/core/SafetyGuard.kt)). Send, post, publish, delete, and call actions pause for a countdown (default 2.5s) where saying "stop" or hitting the STOP button cancels before the tap fires.

## Setup

Plug in your Pixel 11 Pro with USB debugging enabled, then:

```powershell
.\scripts\deploy-pixel.ps1
```

That grabs `sherpa-onnx-2.0.4.aar` if missing (also fetched automatically by Gradle), builds `app-debug.apk`, installs it, grants mic/notification permissions, and launches the app.

On the phone, turn on **Settings -> Accessibility -> Installed apps -> Skydive Pixel Voice Agent**.

### Models

Models live in `/sdcard/Android/data/com.skydive.pixel/files/models/`.

Fastest way is pushing them over USB from your PC:

```powershell
.\scripts\push-models.ps1
```

Flags: `-UseMoonshine` for the smaller English-only STT, `-SkipVlm` to skip the 3.29 GB Gemma 4 file. You can also download them straight from the **Models** tab inside the app.

## Tests

```powershell
.\gradlew.bat testDebugUnitTest
```
