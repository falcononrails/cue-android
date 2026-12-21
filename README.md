# Skydive Pixel

A **100% local, offline, privacy-first voice-controlled Android agent** engineered specifically for the **Google Pixel 11 Pro (Tensor G6 NPU)** — inspired by Paolo Rosson's local Skydive demo, upgraded with native Tensor G6 acceleration, Set-of-Mark visual grounding, and ultra-fast local speech recognition.

**Nothing ever leaves your phone.** No cloud API, no screenshots sent to a server, no root required.

## Why This Stack Beats the Original on Pixel 11 Pro

| Layer | Choice | Why |
|---|---|---|
| **Fast Path (no AI)** | Android `AccessibilityNodeInfo` Tree Router | Handles navigation, scrolling, app launches, typing/search, ordinals (`"first result"`), and direct UI taps in **~10–50ms** without waking any model. |
| **Vision-Language Model (NPU)** | **Gemma 4 E2B IT** (`gemma-4-E2B-it_Google_Tensor_G6.litertlm`, Apache 2.0) via **LiteRT-LM 0.21.0** + `litert-npu-runtime-google-tensor:2.5.0` | AOT-compiled natively for **Google Tensor G6 TPU/NPU** (both vision encoder and text prefill/decode). Zero root, official Google runtime. |
| **Visual Grounding** | **Set-of-Mark (SoM)** numbered bounding-box overlay (`[1]`, `[2]`, ...) + compact UI tree | Near-100% pixel-accurate `tap_id` selection, with normalized `[0..1000]` `tap_xy` fallback for canvas/map/photo targets. |
| **Optional VLM Upgrade** | **Gemma 4 E4B IT** (`gemma-4-E4B-it.litertlm`) | Higher reasoning accuracy on GPU/CPU fallback. |
| **Speech-to-Text (~0.1s)** | **sherpa-onnx v2.0.4** + **NVIDIA Parakeet TDT 0.6B v3 int8** + **Silero VAD v5** | ~100ms offline transcription across **English, French, and 23 European languages**. Optional **Moonshine Tiny EN** preset + built-in Android offline STT zero-download fallback. |
| **Safety Guardrails** | Hardcoded `SafetyGuard` | **Payments, purchases, checkouts, subscriptions & banking/wallet apps are ALWAYS hard-blocked.** Send/post/publish/delete/call buttons pause for an interruptible countdown where saying `"STOP"` or tapping **STOP** cancels first. |

## Architecture

```
Voice Command / Text
   │
   ▼
[LocalSpeechEngine] (Parakeet TDT v3 + Silero VAD v5, ~100ms)
   │
   ├── "stop" / "cancel" ─────────► Abort active step / NPU / countdown / TTS
   │
   ▼
[FastPathRouter] (Accessibility UI tree, ~10–50ms)
   │
   ├── Confident match (open/tap/scroll/nav/type) ─► [SafetyGuard] ─► Execute!
   │
   └── Visual Q&A / multi-step / unknown screen
           │
           ▼
     [SetOfMarkAnnotator] (hide overlay -> screenshot -> draw [1]..[N] badges)
           │
           ▼
     [LiteRtVisionEngine] (Gemma 4 E2B Tensor G6 NPU)
           │
           ▼
     [ActionParser] ─► [SafetyGuard] ─► Tap / Type / Scroll / Speak Answer
```

## Quick Start

### 1. Build & Deploy to Pixel 11 Pro

```powershell
.\scripts\deploy-pixel.ps1
```

This downloads `sherpa-onnx-2.0.4.aar` (gitignored), builds `app-debug.apk`, installs it via `adb`, grants `RECORD_AUDIO` and `POST_NOTIFICATIONS`, and launches Skydive Pixel.

### 2. Enable Accessibility Service on Your Pixel

Open **Settings → Accessibility → Installed apps → Skydive Pixel Voice Agent → On**.

A compact draggable floating orb appears over any app (and you can also add the **Skydive** Quick Settings tile).

### 3. Get the Local Models (two options)

- **Option A (USB push from PC — fastest):**
  ```powershell
  .\scripts\push-models.ps1
  ```
  (Pass `-UseMoonshine` for the lighter English-only STT, or `-SkipVlm` to skip the 3.29 GB Gemma 4 file.)
- **Option B (In-app):** Open the **Models** tab inside Skydive Pixel and tap **Download** on:
  - **Gemma 4 E2B IT (Tensor G6 NPU)** — 3,294 MB
  - **Parakeet TDT 0.6B v3 int8** — 466 MB
  - **Silero VAD v5** — 2 MB

All models live in `/sdcard/Android/data/com.skydive.pixel/files/models/`.

## Running Unit Tests

```powershell
.\gradlew.bat testDebugUnitTest
```

## Safety Notes

- Payment/wallet protection in [`SafetyGuard.kt`](app/src/main/java/com/skydive/pixel/core/SafetyGuard.kt) covers both English and French keywords (`pay`, `buy`, `checkout`, `place order`, `subscribe`, `payer`, `acheter`, `valider la commande`, `virement`, etc.) and common wallet/banking package prefixes (Google Wallet, PayPal, Revolut, Wise, Lydia, BoursoBank, BNP, Crédit Agricole, etc.).
- Send/post/publish/delete/call actions trigger a configurable countdown (default `2.5s`) with live `"STOP"` voice detection and a red overlay **STOP** button.
