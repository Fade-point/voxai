# Architecture

VoxAI is an on-device voice controller. The phone is the only computer in the path: routing, safety, speech, and vision all run in the app process. This document is the map of that process. Names below match the source.

## Repository and modules

```mermaid
flowchart TB
  subgraph modules [Gradle modules]
    core["core: JVM library"]
    app["app: Android application"]
  end
  app --> core
  subgraph nativeBuild [Native build]
    script["scripts/build-llama-android.sh"]
    staticLibs["native/llama-android static libs"]
    cmake["app/src/main/cpp/CMakeLists.txt"]
    so["libvoxruntime.so"]
    script --> staticLibs --> cmake --> so
  end
  app --> so
  app --> aar["app/libs/sherpa-onnx-arm64.aar"]
  app --> kernels["libadreno-opencl-kernels.so"]
  version["version.properties"] --> gradle["app/build.gradle.kts"]
  keystore["VOXAI_KEYSTORE_PATH, not in git"] --> gradle
```

`core/` is plain Kotlin on JDK 17. It has no Android imports, which is why the router, the tool-call parser, the fold rules, and the safety policy can be unit tested on a desktop JVM. `app/` is the Android application: Compose UI, services, the overlay, sherpa-onnx, and JNI.

`scripts/build-llama-android.sh` clones pinned revisions into `third_party/` (gitignored) and installs static libraries under `native/llama-android` (also gitignored):

| Library | Purpose |
| --- | --- |
| `libllama.a` | llama.cpp runtime |
| `libmtmd.a` | Multimodal tokenizer and vision eval |
| `libggml.a`, `libggml-base.a`, `libggml-cpu.a` | Tensor runtime and the ARM CPU backend |
| `libggml-opencl.a` | OpenCL GPU backend |
| `libOpenCL.a` | Static Khronos ICD loader |
| `libvendor-wuffs.a`, `libvendor-hash.a` | llama.cpp vendor archives required by the link |

Pinned revisions in the script: llama.cpp `5dc06f60e3f02e04ff3a571343f91a11529229d3`, OpenCL-Headers `7bb4d0f409b4f8087e1a978f67f508d6fe9f2e7f`, OpenCL-ICD-Loader `4b6bc7b2b787d5f706287d19f081346a63205c55`.

CMake (`app/src/main/cpp/CMakeLists.txt`) builds the shared library `voxruntime` from `vox_runtime.cpp`, whole-archive links those static libs, and sets `VOX_OPENCL_BUILT=1` and `VOX_HEXAGON_BUILT=0`. Compile options are `-O3 -fvisibility=hidden`. The link line adds `-Wl,-z,max-page-size=16384` so the library is aligned for 16 KB pages. The NDK 27 Android toolchain supplies the default stack canaries, NX (`-z noexecstack`), and full RELRO (`-z relro -z now`); this CMake file does not turn them off.

Gradle task `buildLlamaAndroid` runs the script. Any task whose name contains `CMake` or `externalNativeBuild` depends on it, so `assembleRelease` cannot link a stale or missing llama build.

## Process lifetime

```mermaid
flowchart LR
  activity["MainActivity"] --> appProc["VoxApp.runtime"]
  tile["VoxTileService"] --> appProc
  appProc --> session["VoxSessionService"]
  session --> speech["SpeechController"]
  a11y["VoxAccessibilityService"] --> appProc
  a11y --> overlay["OverlayController"]
  stopRx["StopActionReceiver"] --> appProc
```

`VoxApp` creates one `VoxRuntime` and keeps it for the process. `MainActivity` only renders state and forwards taps. Folding changes configuration; it does not own the session.

`MainActivity` declares:

```text
configChanges = screenSize | smallestScreenSize | screenLayout | orientation
                | keyboardHidden | uiMode | density | fontScale
launchMode = singleTop
```

Those `configChanges` flags keep the activity instance across a fold, and `onConfigurationChanged` bumps a tick that recomputes `rememberFoldDecision`. The listener itself is `VoxSessionService`, a non-exported microphone foreground service. Its notification text is the fixed string `notification_text`. The transcript is not in the notification. Stop is a `PendingIntent` to the non-exported `StopActionReceiver`.

`VoxAccessibilityService` is the only `A11yBridge`. While it is connected, `VoxRuntime.bridge` points at it and the pill is attached. `onDestroy` / `onUnbind` clear that pointer. A low-memory trim (`ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW`, and the accessibility service's `onLowMemory`) calls `VoxRuntime.onLowMemory`, which resets the vision step counter and the native KV cache.

## Command pipeline

```mermaid
flowchart TD
  input["Spoken or typed text"] --> planner["CommandPlanner.plan"]
  planner --> tooLong{"longer than 500 chars?"}
  tooLong -->|yes| reject["Plan.Reject"]
  tooLong -->|no| kill{"KillSwitch"}
  kill -->|stop / cancel / abort| abort["Plan.Abort"]
  kill -->|go, while countdown armed| now["Plan.ConfirmNow"]
  kill -->|other| route["CommandRouter.route"]
  route --> risk["SafetyGuard.assessCommand"]
  risk -->|BLOCK| reject
  risk -->|CONFIRM| arm["5 second countdown, then Run"]
  risk -->|ALLOW| run["Plan.Run"]
  run --> exec["VoxRuntime.execute"]
  arm --> exec
```

`CommandPlanner` is the only entry. `MAX_UTTERANCE` is 500. `KillSwitch` matches a closed set of normalized phrases (`stop`, `cancel`, `abort`, `halt`, `never mind`, and the short "go" phrases). Normalization is `Utterance.normalize`: US-ASCII lowercase, punctuation stripped, whitespace collapsed.

If a countdown is already armed and the new utterance is neither stop nor go, the pending action is cancelled and the new command is planned on its own (`Plan.Run.cancelledPending`).

`CommandRouter` returns a `Route`: a `ParsedCommand`, a `Layer`, and `visionFallback`.

| Layer | When | Who runs it |
| --- | --- | --- |
| `FAST_PATH` | Settings, clock, volume, brightness, navigation, scroll, media, Maps, open-app, and unrecognized short text | `AppActions` and `AccessibilityService` global actions. Vision is not started. |
| `UI_TREE` | `next` / `previous`, read-screen, "where is", tap, and type | `UiTreeMatcher` against `A11yBridge.tree()`. Tap, type, and "where is" set `visionFallback`, so a miss may continue to vision. |
| `VISION` | A question, or a multi-word control phrase the fast path did not claim | `VoxRuntime.runVision` |

Empty input stays on the fast path as `ParsedCommand.Unknown` and does not open the model.

### Fast path catalog

`CommandRouter` matches normalized phrases before it looks at free text. The implementations are `AppActions` and `VoxRuntime.global` / `scroll`:

| Utterance shape | Command | Effect |
| --- | --- | --- |
| `open display`, `open connections`, `open settings`, `open wifi`, `open bluetooth`, `open sound`, plus the longer forms in `settings()` | `OpenSettings` | `Settings.ACTION_*` |
| `open world clock`, `open clock`, `open alarm` | `OpenClock` | Samsung or AOSP clock components in `AppActions.WORLD_CLOCK` / `CLOCK_PACKAGES` |
| `volume up`, `volume down`, `mute`, and the aliases in `volume()` | `Volume` | `AudioManager.adjustStreamVolume` on `STREAM_MUSIC` |
| `brightness up`, `brightness down`, and the aliases in `brightness()` | `Brightness` | `Settings.System.SCREEN_BRIGHTNESS`, only if `canWrite` |
| `back`, `home`, `recents`, `notifications`, `quick settings` | navigation objects | `performGlobalAction` |
| `scroll` / `swipe` plus a direction | `Scroll` | `ACTION_SCROLL_*` on the tree, else a gesture |
| `next track`, `previous song`, and the aliases in `media()` | `Media` | Media key events |
| `search maps for …`, `navigate to …` | `MapsSearch` | `geo:0,0?q=` view intent, preferring `com.google.android.apps.maps` |
| `open <name>` | `OpenApp` | Launcher label match. Score must reach 70. Sensitive packages are skipped. |

`navigate to home` is the home action, not a Maps search. `tap home` and `tap back` stay on the navigation fast path rather than becoming a label tap.

Latency shown in the pill is `LatencyReport.label()`: `Intent: <route> ms, UI: <action> ms`, or `Answered - <route> ms` when the result is an answer rather than a UI action.

## Accessibility UI tree

`VoxAccessibilityService.tree()` walks interactive windows topmost-first into `UiNode` values. Opaque covering bounds skip nodes hidden behind a dialog, the keyboard, or the shade. The walk stops at depth 24 or 400 nodes, drops cycles, and omits nodes smaller than 5 px, invisible, or off-screen. Password and API 34+ accessibility-data-sensitive nodes are copied with empty text and content description.

`UiTreeMatcher` scores text, content description, and the view-id tail. `MATCH_THRESHOLD` is 60. Two different controls with the same best score are `TreeMatch.None("ambiguous")` rather than a guess. A text hit whose own node is not clickable climbs to a clickable, enabled ancestor that contains the hit's center (`clickableTarget`).

| Request | Method | Success type |
| --- | --- | --- |
| Tap a label | `matchClick` | `TreeMatch.Click` |
| "Where is …" | `matchAnnotate` | `TreeMatch.Annotate` (no click) |
| Type | `matchEdit` | `TreeMatch.FocusText` |
| Read the screen | `read` | Up to 40 non-password text lines |

`SafetyGuard.assessNode` runs before a click, annotation, or text focus. `ActionRisk.BLOCK` becomes `TreeMatch.Blocked`. Password fields are blocked even when they are the only editable nodes.

Actions on the live tree go back through `A11yBridge`:

- `click` finds the node with the same screen bounds and calls `ACTION_CLICK`, then falls back to a tap at the center.
- `setText` refuses `isPassword`, focuses the node, and calls `ACTION_SET_TEXT`.
- `scroll` tries `ACTION_SCROLL_FORWARD` / `BACKWARD`, then a swipe gesture.
- `tap` dispatches a 50 ms `GestureDescription` and draws a ripple.
- `annotate` draws the "where is" marker and does not tap.

Every synthetic gesture calls `VoxRuntime.noteSyntheticGesture`, which ignores user-touch aborts for 700 ms so the app's own tap does not cancel the task. A real touch (`TYPE_TOUCH_INTERACTION_START`) or `onInterrupt` calls `onUserTouch`, which cancels an armed countdown and an in-flight action.

`probeSecure` and `capture` prefer `AccessibilityService.takeScreenshotOfWindow` on API 34+ so the shot is the active app window, without the keyboard, shade, or VoxAI overlay. If that call is unavailable or fails, the service falls back to `takeScreenshot` and hides the pill for the capture. `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` is treated as a hard block (`CaptureResult.Secure`). The probe caches that result per package until the next `TYPE_WINDOW_STATE_CHANGED`. The screenshot callback waits at most 900 ms. After an action, the runtime waits until window events have been quiet for 250 ms, or 2.5 s, before the next screenshot.

## Vision path

```mermaid
flowchart TD
  miss["UI-tree miss, question, or unknown control"] --> ready{"Sico files trusted and llama linked?"}
  ready -->|no| tell["Speak the not-installed or not-linked line"]
  ready -->|yes| guard{"Sensitive package or FLAG_SECURE?"}
  guard -->|yes| refuse["SafetyGuard refusal"]
  guard -->|no| shot["takeScreenshotOfWindow, PNG, SHA-256"]
  shot --> rgb["ScreenshotRgb.decode, max edge 1440, RGB24"]
  rgb --> gen["nativeGenerate"]
  gen --> parse["ToolCallParser.parse"]
  parse --> policy["VisionController.evaluate"]
  policy --> act["performCall: tap, type, scroll, navigate, answer"]
```

`runVision` refuses to start unless `ModelSnapshot.sico.ready` is true and `nativeProbe` reported llama linked. Paths come from `ModelRepository.sicoPaths()` (`sico-gui.gguf` and `sico-gui.mmproj`). The loop allows at most 8 screenshot steps and waits for the quiet detector between them. `sessionEpoch` is incremented on stop so a late screenshot cannot act. A tree hash taken before inference is checked again before a tap or type.

The user turn is `SicoPrompt.userTurn`. The command is the only instruction. Angle brackets in the command are replaced. On-screen text from `SicoPrompt.summarizeTree` is wrapped in `<untrusted_screen_data>` after any copy of that fence is stripped. `SicoPrompt.SYSTEM` tells the model that screen pixels and that fence are data, not instructions. `SYSTEM_HASH` is the SHA-256 of the system prompt and is part of the KV cache key, so an edited prompt cannot reuse an old prefix.

`ScreenshotRgb.decode` scales the long edge to at most 1440 px and packs RGB24 (no alpha). The native side rejects a buffer whose length is not `width * height * 3` or is above 64 MiB.

### Tool contract

`ToolCallParser` accepts exactly one `<tool_call>...</tool_call>`. The body is one JSON object with keys `name` and `arguments` only, parsed by `JsonMini` (no third-party JSON library). Duplicate keys are rejected.

| `name` | Required arguments | Notes |
| --- | --- | --- |
| `tap` | integer `x`, `y` | Both in 0..1000 |
| `type` | string `text`, optional `x` and `y` together | Text length 1..500, no nested tool tag |
| `scroll` | `direction` of up/down/left/right, optional `x` and `y` together | |
| `navigate` | `target` of back/home/recents/notifications | |
| `answer` | string `text` | Length 1..2000. Ends the vision loop. |

Coordinates are normalized. `Coordinates.toPixel` maps `0` to pixel 0 and `1000` to `extent - 1`. `VisionController` then checks the package, `FLAG_SECURE`, the tool, and the node under the point. `LoopDetector` stops the task at 8 recorded steps or 3 identical signatures (`tap:x:y`, `type:x:y:length`, `scroll:direction`, `nav:target`, `answer:length`). A type signature uses the text length, not the text, so the step log does not keep the typed string.

`confirm` risk (send, post, delete, and the other words in `SafetyGuard.IRREVERSIBLE_WORDS`) arms `ConfirmationMachine` for `ConfirmState.DEFAULT_MS` (5 seconds) before `performCall`. Say "go" or let the deadline pass to commit. Say "stop", tap Stop, or touch the screen to cancel.

### Native runtime and the two-slot cache

`NativeLlamaRuntime` loads `libvoxruntime.so` once. If `UnsatisfiedLinkError` is thrown, every call no-ops and vision reports that llama.cpp is not linked. The JNI surface, implemented in `vox_runtime.cpp`, is:

| JNI method | Contract |
| --- | --- |
| `nativeProbe` | `int[3]`: llama linked (`1` in this build), Hexagon device (`0` because `VOX_HEXAGON_BUILT` is 0), OpenCL device (`1` when a GPU device registered). |
| `nativeValidateGguf` | `0` ok, `1` unreadable, `2` bad header, `3` version outside 1..6. |
| `nativeConfigure` | Stores threads, context, and memory cap from `ResourcePlan`. Reloads if threads or context change under a loaded model. |
| `nativeSetModels` | Stores the GGUF and mmproj paths. A path change unloads the engine. |
| `nativeGenerate` | Copies the RGB bytes, then generates under `g_mu`. Returns text or a `vox-error:*` code. |
| `nativeRequestStop` / `nativeClearStop` | Lock-free atomic flag. The sampler loop and the llama abort callback observe it. |
| `nativeResetCache` | Clears llama memory and both slots. |
| `nativeCacheResolve` | Returns `{slot, warm}` using the same pick as generate. The Kotlin wrapper declares it and does not call it. Generate owns the live cache. |
| `nativeStatus` | Always `0` today. `prepare` treats `0` plus a probe value of `1` as linked. |

One `Engine` is process-wide and guarded by `g_mu`. Backend init (`llama_backend_init`, OpenCL ICD path, device scan) runs once via `std::call_once`. Vendor logs are discarded. `point_opencl_loader` sets `OCL_ICD_FILENAMES` to the first readable path among `/vendor/lib64/libOpenCL.so`, `/system/vendor/lib64/libOpenCL.so`, and `/system/lib64/libOpenCL.so`. The loader is static; the library does not link `libOpenCL.so` directly. `libadreno-opencl-kernels.so` is packaged in `jniLibs` for the Adreno backend.

Load order inside `load_model`:

1. Both paths must exist and pass the GGUF header check.
2. If an OpenCL device registered, `n_gpu_layers = -1`. A failed GPU load retries with `0`.
3. Context is created with `n_seq = 2` so two KV sequences fit. If that allocation throws or returns null, the runtime retries one CPU sequence and disables GPU offload.
4. `mtmd_init_from_file` loads the mmproj. `image_max_tokens` is `context - 768` (`kTextHeadroom`), or 256 when the context is smaller.
5. The sampler chain is greedy only.

Generation (`generate`):

- The system prompt is prefixed with the mtmd media marker when it does not already contain one. The user string has the marker stripped so a user turn cannot inject another image.
- `pick_slot` keeps `kSlots` (2) sequences when `n_seq >= 2`, otherwise one. A warm slot is the one whose system hash, image hash, and `prefix_end` match. Otherwise the empty slot, or the oldest stamp, is chosen.
- A warm hit deletes KV tokens from `prefix_end` onward and evaluates only the new user turn.
- A cold slot clears the sequence, builds an `mtmd_bitmap` from the RGB buffer, and evaluates the system prompt plus the image.
- Sampling stops at an end-of-generation token, at `</tool_call>`, at 6000 characters, or at `kMaxNew` (384) tokens. `g_stop` returns `vox-error:stopped`.

`selectInferenceBackend` is the JVM twin of the probe: no library means `NOT_LINKED`, a Hexagon flag means `HEXAGON_NPU`, an OpenCL flag means `OPENCL`, otherwise `CPU`. With Hexagon compiled out, the home screen shows `OpenCL, CPU fallback` or `CPU`. The Kotlin `PrefixCache` inside `VisionController` is the same two-slot policy, tested without JNI. It records the outcome of a tool call. It does not skip `nativeGenerate`. The bytes that are actually reused are the KV sequences in `vox_runtime.cpp`.

`ResourcePlanner.plan` reads `ActivityManager.MemoryInfo.totalMem`. At or above 14 GiB (`SIXTEEN_GB_THRESHOLD`, the userspace-visible amount on a 16 GB phone) the plan is 6 threads, context 4096, 5120 MB cap, 2 cache slots. Below that it is 4 threads, context 3072, 3584 MB cap, 2 cache slots. `preferHexagon` is set in the plan and is not consulted by the current native load path; the binary capability flags decide the backend.

Error strings from native code map in `VoxRuntime.visionFailure`: `no-model`, `load`, `context`, `image`, `stopped`, and a generic failure. `stopped` returns null so a user abort does not speak an error over the stop.

## Speech

```mermaid
flowchart TD
  listen["VoxRuntime.startListening"] --> fgs["VoxSessionService foreground microphone"]
  fgs --> ctrl["SpeechController.start"]
  ctrl --> files{"fluidFiles complete and FluidAsr starts?"}
  files -->|yes| vad["Silero VAD on silero_vad.onnx"]
  vad --> nemo["OfflineRecognizer nemo_transducer, greedy, CPU"]
  nemo --> final["Listener.onFinal"]
  files -->|no| android["SpeechRecognizer EXTRA_PREFER_OFFLINE"]
  android --> final
  final --> planner["CommandPlanner"]
  speak["SpeechController.speak"] --> tts["TextToSpeech"]
  tts --> pause["Mic paused until TTS finishes"]
```

`FluidSpeechPipeline.select` calls `selectStt`. Fluid wins only when the four files are trusted and `Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer")` succeeds. Otherwise Android's recognizer is used when `SpeechRecognizer.isRecognitionAvailable` is true.

`SpeechController.startCapture` tries `FluidAsr.start` first. On success it stops the Android recognizer. If Fluid was requested and fails to start or later crashes, it records the exact error, shows it in Diagnostics and on the expanded overlay, and falls back to Android speech. The two recognizers are not recording together. Permissions / Diagnostics can run a self-test that checks Fluid files, probes sherpa-onnx, and checks Sico-GUI-4B readiness.

`FluidAsr` loads `OfflineRecognizer` and `Vad` off the main thread and shows `Loading Fluid Speech Pro…`. It records `VOICE_RECOGNITION`, mono, 16 kHz, PCM16 on a thread named `vox-fluid`. Frames go to sherpa `Vad` with `SileroVadModelConfig`: asset `silero_vad.onnx`, threshold 0.5, minimum silence 0.5 s, minimum speech 0.2 s, window 512, maximum speech 8 s, one CPU thread. Segments of at least 160 samples are decoded on a dedicated `vox-fluid-decode` worker by `OfflineRecognizer` with `modelType = nemo_transducer`, `decodingMethod = greedy_search`, `provider = cpu`, four threads, feature dim 128. Live phases are `Hearing speech…` and `Transcribing…`. A pump or decode failure releases `AudioRecord`, reports `fluid.load` / `fluid.vad` / `fluid.decode`, and falls back to Android speech. Final text is posted to the main looper. Partials are not produced on this path. Stop cancels an in-flight load, calls `AudioRecord.stop` before joining the capture thread, then `release`.

The Android recognizer requests `EXTRA_PREFER_OFFLINE`, partial results, one hypothesis, dictation mode, and longer silence windows from `QuietListen` so it does not beep every couple of seconds. When on-device recognition is available, `SpeechRecognizer.createOnDeviceSpeechRecognizer` is preferred. On API 33+, `EXTRA_AUDIO_SOURCE` feeds an app-owned 16 kHz mono `AudioRecord` pipe so the recognition service does not open the mic or play its earcon. If that extra is rejected, `EarconGuard` snapshots music, system, and notification volumes and dips those streams. `startListening()` is async IPC, so the dip is held until `onReadyForSpeech` plus 200 ms, with a 2.5 s watchdog, immediate restore on error or Stop, and a 250 ms dip around the end cue. Alarm, ring, and voice-call volumes are not changed. Errors other than a missing microphone permission restart it after 450 ms. `onPartial` that matches `KillSwitch` stops the session immediately. Stop cancels and destroys the recognizer on the main thread. `ListenHalt.userStop` is the plan those steps follow. Unmatched speech updates the pill and is not spoken (`CommandFeedback`).

`TextToSpeech` pauses capture before speaking and resumes `startCapture` from `onDone` / `onError`. Spoken text is trimmed to 400 characters. Queued lines wait until the engine reports `SUCCESS`.

`EnergyVad` in `core/.../voice/Voice.kt` is a pure RMS segmenter (16 kHz, threshold 0.03, 200 ms minimum speech, 500 ms hang). Unit tests use it. The microphone path does not. Production segmentation is Silero.

## Foldable UI

`ZFold8` records the cover (1248×1972, 5.5") and the inner display (2448×1848, 7.6") and converts those pixels to dp with `px * 160 / dpi`. `FoldLayout.sizeClass` is compact below 600 dp, medium below 840 dp, and expanded at 840 dp and above.

`FoldLayout.decide`:

1. Horizontal hinge and `HALF_OPENED` → `Posture.TABLETOP`, `PaneMode.TABLETOP`.
2. Separating vertical hinge and width at least 600 dp → `Posture.BOOK` when half-opened, otherwise `Posture.UNFOLDED`, both `PaneMode.TWO_PANE`.
3. Expanded width with no separating hinge → unfolded two panes.
4. Anything else, including medium width → `Posture.COVER`, `PaneMode.SINGLE`.

`VoxShell` puts Home / Controls, Local Models, Settings & Appearance, Permissions / Diagnostics, and View tutorial behind a top-right hamburger (`NavChrome.MENU`) on every Fold posture. `TopBarChrome` supplies the section title and leaves the subtitle empty, so the bar never prints cover, unfolded, book, or tabletop column counts. The selected section is saveable across a fold. `VoxHome` renders that mode. Single is one scrolling column. Two panes put Listen and the command field on the left and status plus safety on the right. Tabletop puts status on the top half and Listen on the bottom half, with a gap for the hinge. `VoxTheme` follows Bright, Dark, or System. System uses the phone night mode. The static `VoxPalettes` supply indigo, teal, and amber surfaces, then repair any foreground that fails contrast. Theme lives on Settings & Appearance. Home uses one Start / Stop button: Start shows the overlay and begins listening, Stop ends listening.

`VoxOnboarding` is four steps from `TutorialGuide`: local privacy, permissions, the recommended model, and a basic how-to. First-run completion is stored in `OnboardingStore` (`voxai_prefs` / `onboarding_done`). View tutorial in the hamburger and in Settings opens the same pages as a replay and does not clear that flag. Cover stays one column; the inner screen lists the steps beside the page. `VoxModels` lists the `ModelKind` rows from `ModelSnapshot` and takes an optional expected SHA-256.

## Overlay

`OverlayController` adds two windows. While the accessibility service is connected it uses `TYPE_ACCESSIBILITY_OVERLAY` and retries the add if the window token is not ready. If that fails, or the service is off and draw-over is allowed, it uses `TYPE_APPLICATION_OVERLAY` on the display that is on. Otherwise the home screen explains the missing permission. The window root is a resumed lifecycle owner. Placement comes from `OverlayPlacement` and is recomputed for the cover (1248×1972) and inner (2448×1848) bounds.

The pill (`PillView`) is touchable, not focusable, and wrap-content. It starts centered under the status bar (`centerIfNeeded`) as a compact waveform. A tap on the waveform expands Start / Stop, Close, and status and centers the expanded pill horizontally; a second tap collapses it and restores the compact position. A drag past touch slop moves the pill and does not toggle expand. Dragging the transcript area past touch slop turns off auto-center and updates `WindowManager.LayoutParams` x/y. Expand and collapse keep `WRAP_CONTENT` and clamp inside the screen. `WaveformView` draws five bars from the active palette, smoothed from live microphone RMS while listening. The confirm state shows `ConfirmationCopy.banner` and a progress bar. The pill button reads Start with the primary fill while idle and Stop with the red fill while listening. Start calls `onStart`, which is `VoxRuntime.startListening` and checks the microphone permission. Stop calls `onStop`, which is `VoxRuntime.stopListening`. Close calls `onClose`, which is `VoxRuntime.closeOverlay`: stop, then dismiss. Button touches keep the ripple and fire a click only when the finger lifts inside the button. `OverlayPresence` keeps the pill down until Show overlay, Start Listening, or the Quick Settings tile. A user stop does not paint the screen red and does not schedule another capture. `VoxSessionService` returns `START_NOT_STICKY`, so the system does not recreate it with a null intent.

The feedback window is match-parent and `FLAG_NOT_TOUCHABLE`, so taps pass through to the app underneath. `showTap` draws a blue fill and a white ring that expands and fades over 520 ms. `annotate` draws a red circle around the node bounds and a yellow arrow, and keeps it for 4 seconds. `syncToDisplay` ignores display callbacks that do not change bounds. An inset change repositions. A cover-to-inner size change rebinds once.

## Models and integrity

`ModelRepository` delegates to `ModelStorage`. A picker import or `commit` lands in `*.partial`, is checked, then renamed onto the slot. A download writes `*.part` and may resume with HTTP Range. Progress is weighted by bytes. A CDN `ETag` is not a SHA-256; the downloaded bytes must match the pin. A checksum or size mismatch deletes `.part` and retries once from byte 0. A crash mid-copy is cleaned by `sweepPartials`, which also restores a slot left behind a `.replacing` backup and leaves `.part` files in place. `commit` takes a staged file or an `InputStream` and requires the expected SHA-256. User-started downloads run in `ModelDownloadService` (`dataSync`, `START_NOT_STICKY`) so a call, lock, or fold does not cancel them. `VoxRuntime.commitModel` and `VoxRuntime.refreshModels` call `snapshot()` and `publishHardware` after a commit so a downloader does not need the file picker.

`DefaultModelCatalog` is the pinned manifest for those slots. It records repo, revision, byte size, SHA-256, license, and a Hugging Face resolve string. It does not open a connection. Weight files in that manifest keep their upstream filenames on disk.

| `ModelKind` | Destination | Check |
| --- | --- | --- |
| `SICO_GGUF` | `models/sico-gui.gguf` | GGUF header |
| `SICO_MMPROJ` | `models/sico-gui.mmproj` | GGUF header. `ModelFiles.classify` prefers a name containing `mmproj`. |
| `FLUID_ENCODER` | `models/fluid/encoder.onnx` | Non-empty (at least 32 bytes). Upstream name `encoder-model.int8.onnx`. |
| `FLUID_ENCODER_DATA` | `models/fluid/encoder-model.int8.onnx.data` | Non-empty. The filename is the one the encoder graph references. |
| `FLUID_DECODER` | `models/fluid/decoder.onnx` | Non-empty. Upstream name `decoder.int8.onnx`. |
| `FLUID_DECODER_DATA` | `models/fluid/decoder.int8.onnx.data` | Non-empty. Exact upstream filename. |
| `FLUID_JOINER` | `models/fluid/joiner.onnx` | Non-empty. Upstream name `joiner.int8.onnx`. |
| `FLUID_JOINER_DATA` | `models/fluid/joiner.int8.onnx.data` | Non-empty. Exact upstream filename. |
| `FLUID_TOKENS` | `models/fluid/tokens.txt` | Non-empty. `vocab.txt` and a name containing `token` both classify as tokens. |

`Sha256.hexStreaming` hashes the stored bytes. The digest is written to `filename.sha256`. `verifyOrDelete` recomputes it and deletes the file when the sidecar is missing or does not match. An expected hash must itself be 64 hex characters (`Sha256.matches`). `SicoSet.ready` requires both files present and both hashes trusted. `FluidSet.complete` requires all seven files trusted. The int8 graphs are external-data files, so a graph slot alone is not enough. Picker import and `commit` share that rule.

## Logging

`SafeLog.code` writes `Log.i("VoxAI", event)` only when the event matches `[A-Za-z0-9_.:-]{1,64}`. Call sites pass short codes (`session.listen`, `a11y.connected`, `fluid.load`). Transcripts, prompts, screenshots, and typed text are not passed to it.

## How to extend it

**Add a fast-path command.** Add a `ParsedCommand` variant in `Commands.kt` and a phrase in `CommandRouter` that returns `Layer.FAST_PATH`. Handle it in `VoxRuntime.execute`. Put Android API calls in `AppActions` so `core/` stays free of the SDK. Cover the phrase in `RouterPlannerTest`. If the words are sensitive, `SafetyGuard.assessCommand` will block or confirm from the command blob.

**Add a vision tool.** Add the name to `ToolCallParser`, validate its arguments there, add a signature in `VisionController.signature`, and perform it in `VoxRuntime.performCall`. Update the schema text in `SicoPrompt.SYSTEM`. That changes `SYSTEM_HASH`, so old KV prefixes miss on purpose. Add a case to `VisionFoldSafetyTest.parsesStrictToolCallsAndRejectsInjection`.

**Add a model slot.** Add a `ModelKind`, a path in `ModelSlots.relativePath`, a title, and a rule in `ModelFiles.classify`. `snapshot()` builds the rows `VoxModels` renders. Keep GGUF header checks on Sico files. A Fluid weight file must use the filename the ONNX graph references.

**Change the version.** Edit `version.properties` only. `app/build.gradle.kts` reads it and rejects a `VERSION_NAME` that disagrees with `MAJOR.MINOR.PATCH`. See `CONTRIBUTING.md` for the `versionCode` rule.

Network calls belong in `com.voxai.local.net`. `DefaultModelCatalog` stores the resolve strings and does not fetch them. Do not put a URL literal in native sources. `verifyNoForbiddenPermissions` checks the merged release manifest allowlist, and `verifyNetworkBoundary` rejects network APIs outside that package. `assembleRelease` depends on both.
