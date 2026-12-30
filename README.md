# Skydive Pixel

Tap the mic once and say "Open Maps". Once Maps opens, say "Search for ramen". You can keep talking until you say "stop" or tap the stop button.

Skydive runs on the phone. It uses Android's accessibility service to read labels and tap controls. If you ask "Where's the menu?", it circles the button. If you ask "Which dish is the cheapest?", it takes a screenshot and asks Gemma. Answers appear on screen.

Inspired by Paolo Rosson's Skydive demo.

## Which Pixels work?

The app targets Tensor Pixels running Android 12 or later. You can try it without downloading a vision model. Opening apps, scrolling, tapping named buttons and checking the battery all work without Gemma.

The Models tab picks a [Gemma 4 E2B build](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/tree/main) for your chip. Tensor G5 and G6 each have their own NPU build. Other chips use the portable build, which can take longer to answer. The same APK works with all three files. So far, device testing has been on Tensor G6.

## Install

On Windows, install a JDK and Android SDK 36 with Platform Tools. Enable USB debugging on your Pixel, plug it in and accept the prompt. From the repo root, run

```powershell
.\scripts\deploy-pixel.ps1
```

This builds the debug APK, installs it and grants microphone access. In **Settings > Accessibility > Installed apps**, turn on **Skydive Pixel**.

Open **Models** and download **Parakeet** for speech. It understands English, French and 23 other languages. **Moonshine Tiny** is a smaller English-only option. If neither is installed, Skydive tries Android's on-device recognizer. Download **Gemma 4 E2B** if you want to ask questions about the screen.

You can also download the models on your computer and copy them over USB.

```powershell
.\scripts\push-models.ps1
```

Use `-SkipVlm` for speech only, `-UseMoonshine` for English only or `-Portable` to try the CPU/GPU build. The script and app read the same [model list](app/src/main/resources/skydive-models.json) and verify downloads before installing them.

## What stays on the phone

Skydive uses the internet to download models. It processes speech and screenshots locally and keeps recent commands in memory. Apps you control still use their own network connections. Searching in Maps sends the search to Maps.

Skydive checks app names and button labels for payment actions. It pauses for 2.5 seconds before actions it recognizes as sending, posting, deleting or calling. Speak or tap Stop during the countdown to cancel. Labels can be missing or misleading, so stop listening before you handle anything sensitive.

## Test

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleRelease
```

To time the models on a connected phone, install the default speech and vision models first, then run

```powershell
.\scripts\benchmark-pixel.ps1
```

The benchmark uses a generated settings screen and the English and French recordings included with Parakeet. It doesn't record the mic or tap anything. Vision timings include scaling, JPEG encoding and inference. They exclude screen capture and speech recognition.
