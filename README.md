# Cue

Ask "Where's screen timeout in Settings?" and Cue highlights the result. Say "Tap screen timeout" to open it. Speech recognition and screen reading run on your phone.

**[Download Cue.apk](https://github.com/falcononrails/cue-android/releases/latest/download/Cue.apk)** · [0.1.0](https://github.com/falcononrails/cue-android/releases/tag/v0.1.0) · Android 12+ · ARM64

## Get started

1. Install the APK, open Cue and allow microphone access.
2. Turn on **Cue** in **Settings > Accessibility** so it can read and tap controls. If Android blocks the switch, see [Google's guide to restricted settings](https://support.google.com/android/answer/12623953).
3. Tap the floating mic. Try "Find ramen on Google Maps". Say "stop" or tap **Stop** when you're done.

"Show me the menu" opens the section and looks for the first menu photo. In a full-screen photo viewer, say "next", "previous" or "scroll". For a pointer, say "Where's the menu?" or "Show me the Menu tab".

Ask "What's the weather like in Tokyo?" from a list of saved cities. Cue can scroll up to three pages to find the matching entry. Say "on this screen" to keep the page still.

Say "Play a song on YouTube Music" or name a track. "Next song", "pause" and "resume" go to the active player, even if you're in another app.

"Show my Gmail accounts" opens the account list. Say "the second one" to choose the second row below the current account. On protected screens, Cue points to the row so you can tap it yourself. If it can't verify the order, it leaves the list open.

"Book a ride on Uber" opens the destination field. Say "Take me to Gare de Lyon" or type a destination. You choose the result and confirm the ride.

Drag the pill onto the × to stop listening and hide both controls. Bring them back under **Settings > Floating pill** in Cue.

## Models

You can open apps, scroll and point to controls without Gemma. In **Models**, choose what you need.

| Task | Download |
| --- | --- |
| Voice commands | Parakeet (488 MB, 25 languages) or Moonshine Tiny (108 MB, English). You can skip this if Android offers on-device speech recognition. |
| Questions like "How many minutes are left?" | Gemma 4 E2B (2.5 to 3.5 GB). |

Tensor G5 and G6 use chip-specific NPU models. Other devices time the CPU and GPU on first load and remember which to use. We've tested on Tensor G6. [Report results from another phone](https://github.com/falcononrails/cue-android/issues/new).

## Privacy and permissions

Speech and screenshots stay on your device. Apps you control may send searches or other input to their own servers.

If you say "circle" or "underline" and Android doesn't expose the label, Cue can look for the text in the image using the bundled ML Kit model. Google collects [SDK diagnostics and usage data](https://developers.google.com/ml-kit/android-data-disclosure). The pointer for protected account lists uses the spacing between rows.

Cue blocks payment controls it recognizes and waits 2.5 seconds before actions it identifies as sending, deleting or calling. It can miss a label. Stop listening before handling sensitive information.

<details>
<summary>Build and test</summary>

Use JDK 17 and Android SDK 36. Connect a phone with USB debugging enabled.

```sh
./gradlew installDebug
./gradlew testDebugUnitTest lintRelease assembleRelease
```

On Windows, use [deploy-android.ps1](scripts/deploy-android.ps1) to build and install. You can also [copy models over USB](scripts/push-models.ps1) and [time inference on your phone](scripts/benchmark-android.ps1).

Debug builds and the GitHub APK use different signing keys. Switching between them requires uninstalling the app, which removes downloaded models.

</details>

Inspired by [Paolo Rosson's Galaxy Z Fold demo](https://x.com/redp314/status/2133232180314669119) and [OpenAI's Skydive](https://openai.com/index/meet-skydive/). Cue is an independent project.
