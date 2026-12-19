# VoxAI

VoxAI is a local voice controller for the Samsung Galaxy Z Fold 8. Speech, screenshots, and commands stay on the phone. Model files download only when you tap install, and only from Hugging Face.

Package `com.voxai.local` · minSdk 31 · targetSdk 35 · compileSdk 35 · `arm64-v8a` only · `versionName` 1.3.1 · `versionCode` 9

The tagged release is [`v1.1.0`](https://github.com/Fade-point/voxai/releases/tag/v1.1.0). This tree is `1.3.1` (`versionCode` 9). Version numbers live in [`version.properties`](version.properties). Behavior and safety rules are specified in [`ARCHITECTURE.md`](ARCHITECTURE.md) and [`SECURITY.md`](SECURITY.md). Contributor workflow is in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## What it does

A spoken or typed command is handled by the first layer that can finish it:

1. **Fast path.** Common commands become Android intents or accessibility global actions: open an app, back, home, recents, notifications, quick settings, scroll, next and previous, Google Maps search, Display / Connections / Settings, Clock / World Clock, volume, and brightness.
2. **Accessibility tree.** Labeled controls are matched on the live `AccessibilityNodeInfo` tree and acted on with `ACTION_CLICK`, `ACTION_SET_TEXT`, or a gesture. The vision model is not started when this match succeeds.
3. **Vision.** If the tree cannot carry out the command, `VoxAccessibilityService` captures the screen and `libvoxruntime.so` runs llama.cpp `mtmd` on an imported Sico-GUI-4B GGUF plus an f16 mmproj. The model must answer with exactly one tool call.

Speech uses Fluid Speech Pro through sherpa-onnx 2.0.4 when the four ONNX/token files are imported. Otherwise it uses Android `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`, plus `TextToSpeech`. The two recognizers are not open at the same time.

## Galaxy Z Fold 8

Jetpack WindowManager reports the hinge. `MainActivity` lists `screenSize|smallestScreenSize|screenLayout|orientation|uiMode` in `configChanges`, and the listening session lives in `VoxApp` plus `VoxSessionService`, so folding or a theme change does not drop the listener.

| Posture | Hardware target | Layout |
| --- | --- | --- |
| Cover | 5.5" cover, 1248×1972, under 600 dp wide | `PaneMode.SINGLE`, one column |
| Unfolded | 7.6" inner, 2448×1848, wider than 840 dp, vertical hinge | `PaneMode.TWO_PANE` |
| Book | Vertical hinge, half-opened, at least 600 dp wide | `PaneMode.TWO_PANE` |
| Tabletop | Horizontal hinge, half-opened | `PaneMode.TABLETOP`, split above and below the hinge |

`FoldLayout` in `core/` is the pure decision. `rememberFoldDecision` in `VoxScreens.kt` feeds it the live `WindowInfoTracker` hinge and the current width and height in dp.

The main surface uses a top app bar with a hamburger in the top-right corner. The bar shows the section title only. The menu opens Home / Controls, Local Models, Settings & Appearance, Permissions / Diagnostics, and View tutorial. The same menu is used on the 5.5" cover and the 7.6" inner screen, and the selected section survives a fold. Settings holds the Bright / Dark / System control and a View tutorial button. System follows the phone. The choice is stored in `voxai_prefs` on the device. Listening stays quiet: no start or stop chime, and unmatched speech is not spoken back.

The accessibility service draws a pill at the top center. Bright and Dark each have their own surface and text colors. It shows a waveform while listening, the live transcript, a latency line (`Intent: X ms, UI: Y ms` or `Answered - X ms`), an answer card, Start or Stop, and Close. The pill button reads Start while idle and Stop while listening. Drag the text area to move the pill. Stop, a spoken "stop", the notification action, the Quick Settings tile, and the in-app Stop button all end the session, release the microphone, and leave the pill idle with Start. Close does the same and removes the pill until Show overlay, Start Listening, or the Quick Settings tile brings it back. They do not flash the screen red and they do not start listening again. A separate click-through overlay draws a blue circle with a white border and a dark halo when VoxAI taps, and a red circle with a yellow arrow for "where is …" without tapping.

## Module map

| Path | Role |
| --- | --- |
| `core/` | JVM library. Router, planner, safety, UI-tree matching, tool-call parser, fold layout, model hashing. No Android SDK. This is what `./gradlew test` runs. |
| `app/` | Android application. Compose UI, accessibility service, overlay, session, speech, and the JNI vision runtime. |
| `app/src/main/cpp/vox_runtime.cpp` | JNI implementation of `NativeLlamaRuntime`. Links llama.cpp, `mtmd`, and OpenCL into `libvoxruntime.so`. |
| `app/src/main/cpp/CMakeLists.txt` | Packages that shared library. Expects static libs from `scripts/build-llama-android.sh`. |
| `app/libs/sherpa-onnx-arm64.aar` | sherpa-onnx 2.0.4 arm64 runtime (`libonnxruntime.so`, `libsherpa-onnx-jni.so`). |
| `app/src/main/assets/silero_vad.onnx` | Bundled Silero VAD. Not an imported model. |
| `app/src/main/jniLibs/arm64-v8a/libadreno-opencl-kernels.so` | Adreno OpenCL kernels loaded beside `libvoxruntime.so`. |
| `scripts/build-llama-android.sh` | Cross-compiles llama.cpp `5dc06f60` (with `mtmd`) and a static OpenCL ICD loader. |
| `scripts/resign-apk.sh` | Re-signs an APK with `VOXAI_KEYSTORE_*` environment variables. |
| `scripts/release-checksums.sh` | Writes `output/VoxAI-v<version>-arm64-v8a.apk` and `output/SHA256SUMS.txt`. |
| Release keystore | Not in git. `VOXAI_KEYSTORE_PATH` points at it when you sign a release. |
| `version.properties` | `VERSION_MAJOR`, `VERSION_MINOR`, `VERSION_PATCH`, `VERSION_CODE`, `VERSION_NAME`. |

`settings.gradle.kts` includes `:core` and `:app`. `app` depends on `core`.

## Prerequisites

- JDK 21 to run Gradle. Application bytecode is Java 17 (`jvmTarget` 17).
- Android SDK 35, build-tools 35.0.0, and NDK `27.2.12479018`.
- System CMake and Ninja, used by `scripts/build-llama-android.sh` before the native build.
- A Galaxy Z Fold 8, or another arm64 device on API 31+, to install the APK. This repository's unit tests do not need a device. There is no emulator run in CI here.

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=$HOME/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
```

`local.properties` is gitignored.

## Build and test

```sh
./gradlew test verifyNoForbiddenPermissions verifyNetworkBoundary assembleRelease
```

- `test` runs the JVM tests in `core/src/test` (`RouterPlannerTest`, `TreeSafetyTest`, `VisionFoldSafetyTest`, `ThemeContrastTest`, `ListenSessionTest`).
- `verifyNoForbiddenPermissions` fails the build if the merged release manifest leaves the permission allowlist, turns on cleartext or backup, or if a network API appears outside `com.voxai.local.net`. `assembleRelease` depends on it.
- `assembleRelease` also runs `buildLlamaAndroid` (`scripts/build-llama-android.sh`) before CMake links `libvoxruntime.so`.

Native flags for this phone: `arm64-v8a`, `armv9.2-a+dotprod+i8mm`, `GGML_OPENCL=ON` with Adreno kernels, `GGML_HEXAGON=OFF`. OpenCL is linked statically through the Khronos ICD loader and pointed at `/vendor/lib64/libOpenCL.so` when that file is on the phone. If OpenCL does not come up, generation stays on the CPU. The home screen reports the backend the phone actually registered: `OpenCL, CPU fallback`, `CPU`, or `Hexagon NPU` only if a Hexagon backend was compiled and a device registered. This release compiles Hexagon out.

Release signing reads four environment variables. When any of them is unset, the release APK is unsigned and the debug build uses the Android debug key, so CI can run without a secret:

- `VOXAI_KEYSTORE_PATH`
- `VOXAI_KEYSTORE_PASSWORD`
- `VOXAI_KEY_ALIAS`
- `VOXAI_KEY_PASSWORD`

`scripts/resign-apk.sh` uses the same variables. Obtainium can upgrade in place only when every published APK is signed with the same certificate. The release certificate SHA-256 is `77:CE:E5:62:2E:DF:A5:7E:9D:88:1B:2C:05:81:FF:F2:AD:56:66:32:3C:2C:B1:A1:FC:7B:54:F0:7C:EA:72:46`.

## Sideload and restricted settings

1. Copy the release APK to the phone and open it. Allow install from that source if Android asks.
2. Open VoxAI. The first screen is the four-step setup and tutorial (`VoxOnboarding`). After setup, open **View tutorial** from the hamburger menu or Settings & Appearance.
3. Open App info, open the menu, and turn on **Allow restricted settings**. Android hides accessibility for sideloaded apps until this is on. The guide's "Open app info" button sends `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`.
4. Turn on the VoxAI accessibility service.
5. Allow the microphone, notifications, and (optional) display over other apps.
6. Allow system settings only if you want voice brightness changes (`WRITE_SETTINGS`).
7. Tap Listen, or type a command such as `open Clock` or `scroll down` and tap Run.
8. Add the VoxAI Quick Settings tile for one-tap start and stop.
9. Say **stop**, tap Stop on the pill, or tap Stop on the notification to end the session.

Fold and unfold while a session is running. The listener is the foreground microphone service, not the activity.

## Auto-Updates via Obtainium

`https://github.com/Fade-point/voxai` is a public repository. Obtainium can check GitHub Releases and download the APK with no GitHub personal access token.

On a Galaxy Z Fold 8:

1. Install Obtainium from its official source.
2. Add an app. Set the app source URL to `https://github.com/Fade-point/voxai`.
3. Choose GitHub Releases as the release source. Track stable releases only. Obtainium should follow non-prerelease tags of the form `vMAJOR.MINOR.PATCH` (`v1.1.0`, not a draft and not a prerelease).
4. Set the APK filter regex to `VoxAI-v.*-arm64-v8a\.apk`.

Each stable release attaches two assets:

- `VoxAI-v<MAJOR>.<MINOR>.<PATCH>-arm64-v8a.apk` (for 1.1.0 that name is `VoxAI-v1.1.0-arm64-v8a.apk`)
- `SHA256SUMS.txt`, the `sha256sum` listing for that APK

After Obtainium installs the first signed build, later releases upgrade in place. That requires a strictly increasing `versionCode` and the same signing certificate on every APK. The first install still needs the sideload steps above, including **Allow restricted settings**, because VoxAI is not from the Play Store.

## Import local models

Use **Local models** (`VoxModels`) and the system file picker (`ACTION_OPEN_DOCUMENT`). Files are copied into app-private storage under `filesDir/models/`. VoxAI will not download them. Copy them onto the phone yourself.

| Slot | File you pick | Stored as |
| --- | --- | --- |
| Sico-GUI weights | GGUF, Q4_K_M | `models/sico-gui.gguf` |
| Sico-GUI mmproj | f16 GGUF for the Qwen3.5 vision projector | `models/sico-gui.mmproj` |
| Fluid encoder | `encoder-model.int8.onnx` | `models/fluid/encoder.onnx` |
| Fluid encoder weights | `encoder-model.int8.onnx.data` | `models/fluid/encoder-model.int8.onnx.data` |
| Fluid decoder | `decoder.int8.onnx` | `models/fluid/decoder.onnx` |
| Fluid decoder weights | `decoder.int8.onnx.data` | `models/fluid/decoder.int8.onnx.data` |
| Fluid joiner | `joiner.int8.onnx` | `models/fluid/joiner.onnx` |
| Fluid joiner weights | `joiner.int8.onnx.data` | `models/fluid/joiner.int8.onnx.data` |
| Fluid tokens | `vocab.txt` or `tokens.txt` | `models/fluid/tokens.txt` |

Silero VAD is already in `app/src/main/assets/silero_vad.onnx`. You do not import it.

Both Sico files are required before a screenshot is sent to the model. All seven Fluid files are required before sherpa-onnx takes the microphone. The three `.onnx.data` files must keep those names. The graphs look for them in the same folder. Import can be skipped. Fast-path commands, the accessibility tree, and Android speech work without these files.

Paste a SHA-256 in the optional field before import if you want the copy rejected unless it matches. After a successful copy, the hash is stored in a sibling `*.sha256` file. On the next check, a mismatch deletes the model. GGUF files must start with a valid GGUF header (magic `GGUF`, version 1 through 6).

## Verify the release APK

The v1.1.0 release APK that was audited with this tree:

| Field | Value |
| --- | --- |
| `versionName` | 1.1.0 |
| `versionCode` | 2 |
| Size | 47,720,691 bytes |
| SHA-256 | `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79` |

Check a file you received:

```sh
sha256sum VoxAI-v1.1.0-arm64-v8a.apk
stat -c '%s' VoxAI-v1.1.0-arm64-v8a.apk
```

Both the digest and the size must match. `SHA256SUMS.txt` from the same release checks the basename:

```sh
sha256sum --strict -c SHA256SUMS.txt
```

After you build your own release, name the Obtainium assets and verify them:

```sh
scripts/release-checksums.sh generate
scripts/release-checksums.sh verify
```

`generate` copies the APK to `output/VoxAI-v<version>-arm64-v8a.apk` and writes `output/SHA256SUMS.txt`. `verify` runs `sha256sum --strict -c` in the directory that holds the checksum file. `output/` and `*.apk` are gitignored. Attach those two files to the GitHub Release. Do not commit them.

Checks that were recorded on the audited v1.1.0 APK:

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

Active acceleration in that APK: **OpenCL and CPU**. Hexagon is not active. CPU code is built for `armv9.2-a+dotprod+i8mm` (NEON, dot product, and i8mm).

Unit tests on this tree: 15 tests, 0 failures. This environment has no Android emulator, so the Compose screens, pill, and fold transitions were not exercised on a device. The posture rules are covered by `VisionFoldSafetyTest.foldPostureMatchesZFold8Screens`.
