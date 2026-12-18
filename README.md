# VoxAI

Local voice control for a Samsung Galaxy Z Fold. The app runs on the phone. It does not declare a network permission, and it does not upload speech, screenshots, or commands.

Package: `com.voxai.local`  
minSdk 31 · targetSdk 35 · compileSdk 35 · `arm64-v8a` only

## What works after install

Voice and typed commands use three layers:

1. **Fast path.** Common commands go straight to Android intents and accessibility global actions: open an app, back, home, recents, notifications, quick settings, scroll, next/previous, Google Maps search, Display / Connections / Settings, Clock / World Clock, volume, and brightness.
2. **Accessibility tree.** Labeled controls are matched on the live `AccessibilityNodeInfo` tree and acted on with `ACTION_CLICK`, `ACTION_SET_TEXT`, or a gesture. The vision model is not started for these.
3. **Vision.** The service can capture the screen with `AccessibilityService.takeScreenshot()`. A JNI library (`libvoxruntime.so`) checks GGUF headers, probes for Hexagon and OpenCL vendor libraries, and keeps a 2-slot prefix cache. **This build does not link llama.cpp.** `nativeStatus` returns not linked, and generation returns no text. If you import Sico-GUI weights, the app verifies them and then tells you the runtime is not linked. It will not invent a tap.

Speech uses Android `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`, plus `TextToSpeech`, as soon as the microphone permission is granted. The Fluid Speech Pro / sherpa-onnx path is selected only when the ONNX files are imported **and** a native Fluid runtime is linked. **That native runtime is not linked in this build**, so recognition stays on Android's recognizer.

Memory planning reads `ActivityManager.MemoryInfo`. At 14 GiB or more the plan is 6 threads, context 4096, and a 5120 MB cap. Below that it is 4 threads, context 3072, and a 3584 MB cap. Both plans keep 2 cache slots.

## Foldable UI

Jetpack WindowManager reports the hinge. The activity handles `screenSize|smallestScreenSize|screenLayout|orientation`, and the session lives in the application plus a foreground service, so folding does not drop the listener.

- Cover-sized windows (the 5.5" 1248×1972 target is under 600 dp wide) use one column.
- The unfolded inner screen (7.6" 2448×1848, wider than 840 dp, vertical hinge) uses two panes.
- A horizontal half-opened hinge uses a tabletop split.
- A vertical half-opened hinge uses a book layout.

The accessibility service draws a dark pill at the top center. It shows a cyan waveform while listening, the live transcript, an action line with latency (`Intent: X ms, UI: Y ms` or `Answered - X ms`), an answer card, and Stop. Drag the text area to move it. Stop flashes the screen red. A separate click-through overlay draws a blue circle with a white border when VoxAI taps, and a red circle with a yellow arrow for "where is …" without tapping.

The Quick Settings tile starts or stops listening.

## Safety

- No `INTERNET`, `ACCESS_NETWORK_STATE`, or Wi-Fi state permissions. `verifyNoForbiddenPermissions` fails the release build if the merged manifest or the app sources contain them, or if a banned HTTP client is on the classpath.
- `allowBackup=false`, `usesCleartextTraffic=false`. Cleartext is also disabled in the network security config.
- The launcher activity, accessibility service, and Quick Settings tile are exported because Android binds them. The session service and stop receiver are not exported.
- Release builds are minified with R8.
- Model files are copied with the system file picker into app-private storage. SHA-256 is stored beside each file. A mismatch on the next check deletes the file. An optional expected hash can be entered before import. GGUF files must start with a valid GGUF header.
- Banking, wallet, and payment packages are refused. Password, PIN, and OTP fields are not read or typed. Payment words (`pay`, `buy`, `purchase`, `checkout`, `transfer`, `confirm payment`, and the rest in `SafetyGuard`) block the action. "playback" is not treated as "pay".
- Send, post, delete, submit, share, and similar writes wait five seconds. The pill says `About to <action> in 5... say stop to cancel · say go to go`. The action does not run until the countdown ends or you say "go".
- Stop, cancel, the pill Stop button, the notification Stop action, or a touch on the screen aborts the in-flight task. The app ignores its own taps for a short window so they do not cancel themselves.
- Screen text is wrapped as untrusted data. Model output must be exactly one `<tool_call>{JSON}</tool_call>` with integer coordinates from 0 to 1000. A command stops after 8 steps or 3 identical actions.
- Logs are short status codes. Transcripts, prompts, screenshots, and typed text are not written to logcat. The notification does not contain the transcript.

## Build

JDK 17 bytecode, built with JDK 21. Android SDK 35, build-tools 35.0.0, NDK 27.2.12479018, CMake 3.22.1.

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=$HOME/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew test verifyNoForbiddenPermissions assembleRelease
```

The release APK is signed with `keystore/voxai-sideload.jks`.

- Alias: `voxai`
- Store password and key password: `voxai-sideload`
- Certificate: `CN=VoxAI Sideload`

This key is only for sideloading. Replace it before you share a build. `scripts/resign-apk.sh` signs an APK with your own keystore. You can also point `signingConfigs.sideload` in `app/build.gradle.kts` at your key and run `assembleRelease` again.

Verified on the release APK from this build:

- `aapt dump permissions` lists no `INTERNET` or `ACCESS_NETWORK_STATE`
- `aapt dump badging` reports `native-code: 'arm64-v8a'`
- `apksigner verify` reports a valid APK Signature Scheme v2 signature
- `lib/arm64-v8a/libvoxruntime.so` is packaged
- `allowBackup=false` and `usesCleartextTraffic=false`

Unit tests: 15 tests, 0 failures (`RouterPlannerTest`, `TreeSafetyTest`, `VisionFoldSafetyTest`).

This environment has no Android emulator, so the Compose screens, pill, and fold transitions were not exercised on a device. The posture rules are covered by unit tests against the Z Fold 8 sizes.

## Install on a Galaxy Z Fold 8

1. Copy `VoxAI.apk` to the phone and open it. Allow install from that source if Android asks.
2. Open VoxAI. The first screen is the setup guide.
3. Open App info → menu → **Allow restricted settings**. Android hides accessibility for sideloaded apps until this is on.
4. Turn on the VoxAI accessibility service.
5. Allow the microphone, notifications, and (optional) display over other apps.
6. Allow system settings only if you want voice brightness changes.
7. Tap Listen, or type a command such as `open Clock` or `scroll down` and tap Run.
8. Add the VoxAI Quick Settings tile for one-tap start and stop.
9. Say **stop**, tap Stop on the pill, or tap Stop on the notification to end the session.

Fold and unfold while a session is running. The listener is not tied to the activity.

## Import models

Use **Local models** and the system file picker. Files stay in app-private storage.

- Sico-GUI-4B weights: GGUF, Q4_K_M recommended (`sico-gui.gguf`)
- Sico-GUI mmproj: f16 GGUF (`sico-gui.mmproj`)
- Fluid Speech Pro int8 ONNX, when you have a linked build later: `encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`

Paste a SHA-256 before import if you want the copy rejected unless it matches. Import can be skipped. Voice commands and the accessibility tree work without these files.

Copy the files onto the phone yourself (USB, or a transfer you start outside this app). VoxAI will not download them.
