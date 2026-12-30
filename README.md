# Skydive Pixel

Tap the mic once and say "Open Maps". Once Maps opens, say "Search for ramen". You can keep talking until you say "stop" or tap the stop button.

Skydive runs on the phone. It uses Android's accessibility service to read labels and tap controls. If you ask "Where's the menu?", it circles the button. If you ask "Which dish is the cheapest?", it takes a screenshot and asks Gemma. Answers appear on screen.

Inspired by Paolo Rosson's Skydive demo.

On `main`, try asking "Nearby restaurants?" in a map app. If the app exposes a search control, Skydive can look up "restaurants" and leave the results on screen. "How many minutes are left?" reads the screen instead. This is in development for 1.1.0.

## Which Pixels work?

The app targets Tensor Pixels running Android 12 or later. You can try it without downloading a vision model. Opening apps, scrolling, tapping named buttons and checking the battery all work without Gemma.

The Models tab picks a [Gemma 4 E2B build](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/tree/main) for your chip. Tensor G5 and G6 each have their own NPU build. Other chips use the portable build, which can take longer to answer. The same APK works with all three files. So far, device testing has been on Tensor G6.

## Install

1. [Download the signed APK](https://github.com/falcononrails/skydive-pixel/releases/latest/download/Skydive-Pixel.apk) on your Pixel and open it to install.
2. Open Skydive Pixel and grant microphone access. In **Settings > Accessibility**, turn on **Skydive Pixel** so it can read and tap controls. If Android blocks the switch, read [Google's guide to restricted settings](https://support.google.com/android/answer/12623953) before granting access.
3. In **Models**, download **Parakeet** (488 MB) for speech in 25 languages. **Moonshine Tiny** (108 MB) is a smaller English-only option. If you skip both, Skydive tries Android's on-device recognizer.
4. Tap the mic and say "Open Maps". To ask questions about the screen, download **Gemma 4 E2B** (2.5 to 3.5 GB) from **Models**.

The GitHub release and local debug builds use different signing keys. Switching between them requires uninstalling the old build, which removes downloaded models.

## Build from source

On Windows, install a JDK and Android SDK 36 with Platform Tools. Enable USB debugging on your Pixel, plug it in and accept the prompt. From the repo root, run

```powershell
.\scripts\deploy-pixel.ps1
```

This builds the debug APK, installs it and grants microphone access. Turn on **Skydive Pixel** in **Settings > Accessibility**.

You can also download the models on your computer and copy them over USB.

```powershell
.\scripts\push-models.ps1
```

Use `-SkipVlm` for speech only, `-UseMoonshine` for English only or `-Portable` to try the CPU/GPU build. The script and app read the same [model list](app/src/main/resources/skydive-models.json) and verify downloads before installing them.

## What stays on the phone

Skydive uses the internet to download models. It processes speech and screenshots locally and keeps recent commands in memory. Apps you control still use their own network connections. A question can start a search in the current app. Only words from your request go into that search, and the app may send them to its servers.

Skydive checks app names and button labels for payment actions. It pauses for 2.5 seconds before actions it recognizes as sending, posting, deleting or calling. Speak or tap Stop during the countdown to cancel. Labels can be missing or misleading, so stop listening before you handle anything sensitive.

## Test

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleRelease
```

To time the models on a connected phone, install the default speech and vision models first, then run

```powershell
.\scripts\benchmark-pixel.ps1
```

The benchmark uses a generated settings screen and the English and French recordings included with Parakeet. It checks whether Gemma can tell a lookup from a question about the current screen. It doesn't record the mic or tap anything. Vision timings include scaling, JPEG encoding and inference. They exclude screen capture and speech recognition.
