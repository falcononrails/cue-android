# Skydive for Android

Tap the mic and say "Open Maps", then "Search for ramen". Skydive keeps listening until you say "stop" or tap Stop. Speech recognition and screen reading run on your phone.

Inspired by [Paolo Rosson's demo on a Galaxy Z Fold](https://x.com/redp314/status/2133232180314669119) and [OpenAI's Skydive](https://openai.com/index/meet-skydive/). This is an independent Android project.

## What's on main

These changes are in development for 1.1.0. The signed 1.0.0 download still uses the name Skydive Pixel.

- Ask "Where's the Send button?" or "Show me the Reviews tab" to highlight a control without using it. Skydive circles icons and underlines wide labels. Use "open" or "tap" to act.
- Try "Where is NFC?" in Settings or "Where's screen timeout in Settings?" from another app. If the setting is offscreen, Skydive can search Android Settings and mark the matching result. It leaves the setting unchanged.
- In other apps, Skydive can look up to three pages down a scrollable list. Say "on this screen" to keep the page still.
- "Scroll and show me more" advances a row of cards or a list when the app exposes one to Android. You can also say "scroll down" or "swipe left".
- "Nearby restaurants?" can search the current app. "How many minutes are left?" reads the screen. Both use Gemma.
- Drag the floating pill onto the × to stop listening and hide both the pill and the side mic. Turn **Settings > Floating pill** back on in Skydive to bring them back.

## Which phones work?

Skydive targets 64-bit ARM phones and tablets running Android 12 or later. Opening apps, scrolling and pointing to named controls work without a vision model.

The Models tab picks a [Gemma 4 E2B file](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/tree/main) for your chip. Tensor G5 and G6 each have a dedicated NPU build. Other devices, including Snapdragon phones, use the portable file. On first load, the development build times the CPU and GPU on generated images and remembers the choice. This can take a while. It favors the CPU if the GPU fails or the timings are close.

Device testing so far has been on Tensor G6. If you try another phone, [report how it went](https://github.com/falcononrails/skydive-pixel/issues/new) with your phone model, Android version and the backend shown in Activity.

## Install

1. [Download the signed APK](https://github.com/falcononrails/skydive-pixel/releases/latest/download/Skydive-Pixel.apk) on your device and open it to install.
2. Grant microphone access. In Android's **Settings > Accessibility**, turn on **Skydive Pixel** so it can read and tap controls. If Android blocks the switch, read [Google's guide to restricted settings](https://support.google.com/android/answer/12623953) before granting access.
3. In **Models**, download **Parakeet** (488 MB) for speech in 25 languages. **Moonshine Tiny** (108 MB) is a smaller English-only option. If you skip both, Skydive tries Android's on-device recognizer.
4. Tap the mic and say "Open Maps". To ask questions about the screen, download **Gemma 4 E2B** (2.5 to 3.5 GB) from **Models**.

The GitHub release and local debug builds use different signing keys. Switching between them requires uninstalling the old build, which removes downloaded models.

## Build from source

Install a JDK and Android SDK 36 with Platform Tools. Enable USB debugging on the device, plug it in and accept the prompt. On Windows, run

```powershell
.\scripts\deploy-android.ps1
```

This builds the debug APK, installs it and grants microphone access. On Linux or macOS, use `./gradlew installDebug` and grant microphone access in the app. Turn on **Skydive** in **Settings > Accessibility**.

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
.\scripts\benchmark-android.ps1
```

The benchmark uses a generated settings screen and the English and French recordings included with Parakeet. It checks whether Gemma can tell a lookup from a question about the current screen. It doesn't record the mic or tap anything. Vision timings include scaling, JPEG encoding and inference. They exclude screen capture and speech recognition.
