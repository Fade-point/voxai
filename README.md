# VoxAI

Local voice control for a Samsung Galaxy Z Fold. The app runs on the phone. It does not declare a network permission, and it does not upload speech, screenshots, or commands.

Package: `com.voxai.local`  
minSdk 31 · targetSdk 35 · compileSdk 35 · `arm64-v8a` only

## What works after install

Voice and typed commands use three layers:

1. **Fast path.** Common commands go straight to Android intents and accessibility global actions: open an app, back, home, recents, notifications, quick settings, scroll, next/previous, Google Maps search, Display / Connections / Settings, Clock / World Clock, volume, and brightness.
2. **Accessibility tree.** Labeled controls are matched on the live `AccessibilityNodeInfo` tree and acted on with `ACTION_CLICK`, `ACTION_SET_TEXT`, or a gesture. The vision model is not started for these.
3. **Vision.** The service captures the screen with `AccessibilityService.takeScreenshot()` and passes the pixels to llama.cpp's multimodal `mtmd` library inside `libvoxruntime.so`. Imported Sico-GUI-4B GGUF weights and an f16 mmproj are loaded on device. The runtime keeps two KV sequences: the system prompt and the screenshot stay cached, and the next command for the same screen only re-evaluates the new user turn. Generation is greedy and stops at `</tool_call>` or an end-of-generation token. A reply that is not one valid tool call is rejected.

Speech uses Android `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`, plus `TextToSpeech`, until Fluid Speech Pro is imported. After `encoder.onnx`, `decoder.onnx`, `joiner.onnx`, and `tokens.txt` are stored, sherpa-onnx 2.0.4 runs the NeMo Parakeet TDT transducer offline. A bundled Silero VAD segments the microphone. If those ONNX files are missing, or the recognizer fails to start, Android's offline recognizer is used instead. The two recognizers are not opened at the same time.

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

JDK 17 bytecode, built with JDK 21. Android SDK 35, build-tools 35.0.0, NDK 27.2.12479018. `scripts/build-llama-android.sh` cross-compiles llama.cpp `5dc06f60` (including `mtmd`) with system CMake and Ninja. Gradle runs that script before the native build.

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=$HOME/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew test verifyNoForbiddenPermissions assembleRelease
```

Native flags for this phone: `arm64-v8a`, `armv9.2-a+dotprod+i8mm`, `GGML_OPENCL=ON` with Adreno kernels, `GGML_HEXAGON=OFF`. The Hexagon SDK is not in this build environment, and the stub Hexagon backend is not used. OpenCL is linked statically through the Khronos ICD loader and pointed at `/vendor/lib64/libOpenCL.so` when that file is on the phone. `libadreno-opencl-kernels.so` is packaged beside it. If OpenCL does not come up, generation stays on the CPU. The home screen reports the backend the phone actually registered: `OpenCL, CPU fallback`, `CPU`, or `Hexagon NPU` only if a Hexagon backend was compiled and a device registered.

The release APK is signed with `keystore/voxai-sideload.jks`.

- Alias: `voxai`
- Store password and key password: `voxai-sideload`
- Certificate: `CN=VoxAI Sideload`

This key is only for sideloading. Replace it before you share a build. `scripts/resign-apk.sh` signs an APK with your own keystore. You can also point `signingConfigs.sideload` in `app/build.gradle.kts` at your key and run `assembleRelease` again.

Verified on the release APK from this build (`versionName` 1.1.0, 47,720,691 bytes, SHA-256 `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79`):

- `aapt dump permissions` lists no `INTERNET` or `ACCESS_NETWORK_STATE`
- `aapt dump badging` reports `native-code: 'arm64-v8a'`
- `apksigner verify` reports a valid APK Signature Scheme v2 signature
- `allowBackup=false` and `usesCleartextTraffic=false`
- `lib/arm64-v8a` contains only:
  - `libvoxruntime.so` (14,550,744 bytes) — llama.cpp, mtmd, OpenCL, CPU
  - `libadreno-opencl-kernels.so` (1,188,448 bytes)
  - `libonnxruntime.so` (22,249,552 bytes)
  - `libsherpa-onnx-jni.so` (6,957,408 bytes)
  - `libandroidx.graphics.path.so` (10,096 bytes)
- `libvoxruntime.so` defines `llama_model_load_from_file`, `mtmd_init_from_file`, `mtmd_tokenize`, `mtmd_helper_eval_chunks`, `ggml_backend_opencl_reg`, and `ggml_backend_cpu_reg`. It does not define `ggml_backend_hexagon_reg`. It does not depend on `libOpenCL.so`, `libssl`, or `libcurl`.

Active acceleration in this APK: **OpenCL and CPU**. Hexagon is not active. CPU code is built for `armv9.2-a+dotprod+i8mm` (NEON, dot product, and i8mm).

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

- Sico-GUI-4B weights: GGUF, Q4_K_M (`sico-gui.gguf`)
- Sico-GUI mmproj: f16 GGUF for the Qwen3.5 vision projector (`sico-gui.mmproj`)
- Fluid Speech Pro int8 ONNX, NeMo Parakeet TDT transducer: `encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`

Silero VAD is already in the app. You do not import it. Both Sico files are required before a screenshot is sent to the model. All four Fluid files are required before sherpa-onnx takes the microphone.

Paste a SHA-256 before import if you want the copy rejected unless it matches. Import can be skipped. Voice commands and the accessibility tree work without these files.

Copy the files onto the phone yourself (USB, or a transfer you start outside this app). VoxAI will not download them.
