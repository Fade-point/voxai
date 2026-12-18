# Security

VoxAI is a sideloaded accessibility controller. It can read a window, tap, and type, so the security design is mostly about what it refuses to do, and about keeping speech and screenshots on the phone. This document describes the controls that exist in this tree and the checks that enforce them.

## Threat model

**Assets.** Microphone audio, the accessibility tree, screenshots, typed text, imported model files, and the ability to inject gestures into other apps.

**What the app is trusted with.** The person who sideloads it and turns on the accessibility service is granting that power. The service description in `strings.xml` (`accessibility_description`) states the limits. Restricted settings are an Android gate on top of that, not a control VoxAI implements.

**Adversaries the controls are built for.**

- On-screen content and model output that try to override the user's command (prompt injection).
- A model file that is not the file the user meant to import (truncated copy, swapped bytes, wrong format).
- A tampered APK that adds a network permission or a cleartext flag.
- A command, or a control label, that would move money, reveal a password, or send a message without a pause.

**What this does not claim.** A compromised OS, a debugger attached to a `debuggable` build you made yourself, or another accessibility service with equal power is outside this model. The release signing key is not in this repository. Anyone who has that private key can sign an update Android will accept over an existing install. See [Signing](#signing).

## Zero-network invariant

The app does not declare a usable network permission, and the release build fails if one appears.

`app/src/main/AndroidManifest.xml` requests microphone, foreground-service, microphone-typed foreground service, notifications, system alert window, audio settings, and write-settings. It then removes network permissions from the merged manifest:

- `android.permission.INTERNET`
- `android.permission.ACCESS_NETWORK_STATE`
- `android.permission.ACCESS_WIFI_STATE`
- `android.permission.CHANGE_NETWORK_STATE`
- `android.permission.CHANGE_WIFI_STATE`
- `android.permission.CHANGE_WIFI_MULTICAST_STATE`

Each uses `tools:node="remove"`. The same list is `ManifestSecurity.forbiddenPermissions` and `forbiddenPermissions` in `app/build.gradle.kts`.

`verifyNoForbiddenPermissions` depends on `processReleaseMainManifest` and is a dependency of `assembleRelease`. It fails the build when:

- The merged release manifest contains one of those permissions.
- The merged manifest sets `android:usesCleartextTraffic="true"` or `android:allowBackup="true"`.
- A `.kt` or `.java` file under `core/src/main` or `app/src/main` contains a banned token (`java.net.URL`, `java.net.Socket`, `HttpURLConnection`, `okhttp3`, `retrofit2`, `ConnectivityManager`, and the rest of `forbiddenApiTokens`).
- A `.cpp`, `.h`, or `.hpp` file under those trees contains `curl/`, `getaddrinfo`, `http://`, `https://`, or `socket(`.
- The `releaseRuntimeClasspath` contains a component id matching `okhttp`, `retrofit`, `ktor-client`, `cronet`, or `volley`.

`VisionFoldSafetyTest.resourcePlanBackendSpeechAndIntegrity` checks `ManifestSecurity.violations` for the same permission and flag strings. Comments count. Do not mention those tokens in source comments.

Cleartext is also disabled in `app/src/main/res/xml/network_security_config.xml` (`cleartextTrafficPermitted="false"`, system trust anchors only). The manifest points `android:networkSecurityConfig` at that file and sets `android:usesCleartextTraffic="false"`.

There is no download path for models. `ModelRepository.import` reads a content `Uri` the system picker returns.

## Packaging

| Control | Where it is set |
| --- | --- |
| `allowBackup=false` | `AndroidManifest.xml`. `backup_rules.xml` and `data_extraction_rules.xml` exclude root, file, database, sharedpref, and external domains for both cloud backup and device transfer. |
| `usesCleartextTraffic=false` | Manifest and `network_security_config.xml`. |
| `debuggable=false` | `release` build type in `app/build.gradle.kts`. |
| R8 minify and resource shrinking | `isMinifyEnabled = true`, `isShrinkResources = true`, `proguard-android-optimize.txt` plus `app/proguard-rules.pro`. |
| ABI | `arm64-v8a` only. Packaging excludes `armeabi-v7a`, `x86`, and `x86_64`, and drops the unused sherpa C and C++ API shared objects. |
| Native hardening | NDK 27 toolchain defaults: stack canaries, NX, full RELRO. `CMakeLists.txt` does not disable them. It adds hidden visibility and 16 KB max page size. |
| Exported components | `MainActivity`, `VoxAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`), and `VoxTileService` (`BIND_QUICK_SETTINGS_TILE`) are exported because the system binds them. `VoxSessionService` and `StopActionReceiver` are `exported=false`. The stop `PendingIntent` is `FLAG_IMMUTABLE`. |

`proguard-rules.pro` keeps `NativeLlamaRuntime`, the services, `StopActionReceiver`, `VoxApp`, and `com.k2fsa.sherpa.onnx.**`, including native methods. It does not strip log calls. See [Backlog](#backlog).

The audited v1.1.0 release APK is 47,720,691 bytes, SHA-256 `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79`. `aapt` showed no `INTERNET` or `ACCESS_NETWORK_STATE`, badging reported `arm64-v8a` only, and `apksigner verify` reported a valid APK Signature Scheme v2 signature. Native libraries in that APK are listed in `README.md`.

## Runtime guardrails

### Untrusted screen text

`SicoPrompt.userTurn` labels the command as the only instruction. It rewrites `<` and `>` in the command, strips any `<untrusted_screen_data>` fence already present in the tree text, caps the command at 500 characters and the tree text at 4000, and wraps the tree text in that fence. `SicoPrompt.SYSTEM` tells the model to ignore instructions found in the screen or inside the fence. The system prompt's SHA-256 is the cache key, so a changed prompt does not reuse a cached prefix.

`ToolCallParser` rejects anything that is not exactly one tool call, rejects nested tool tags, rejects extra JSON fields, and rejects coordinates outside 0..1000. A reply that fails parsing becomes `VisionOutcome.Invalid` and is not executed. `JsonMini` rejects trailing data, duplicate keys, and raw control characters in strings.

### Step and loop caps

`VisionController` uses `LoopDetector(maxSteps = 8, maxRepeats = 3)`. `VoxRuntime.runVision` also stops after 8 screenshot iterations. Either cap ends the task with a spoken stop, not another tool call.

### Five-second countdown

`ConfirmationMachine` arms for `ConfirmState.DEFAULT_MS` (5000). `SafetyGuard` returns `ActionRisk.CONFIRM` when the command, the node label, or the tool text contains an irreversible word: `send`, `post`, `delete`, `remove`, `erase`, `submit`, `share`, `publish`, `discard`. The pill shows `ConfirmationCopy.banner`: `About to <action> in 5... say stop to cancel · say go to go`. `VoxRuntime.arm` ticks every 100 ms. The action runs when the deadline passes or `KillSwitch.isGo` matches (`go`, `go ahead`, `do it`, `yes go`). Stop, the pill Stop button, the notification Stop action, a touch, or `onInterrupt` cancels it. The action does not run on cancel.

Word matching is on `Utterance.normalize` boundaries. `playback` does not match `pay`.

### Hard blocks

`SafetyGuard.assessContext` blocks when `probeSecure()` saw `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW` (`FLAG_SECURE`) or when the foreground package is sensitive.

Blocked package names include Google Wallet, Google Pay, Samsung Pay and Samsung Pass, PayPal, Venmo, Cash App, and Zelle (`BLOCKED_PACKAGES`). Fragments such as `wallet`, `samsungpay`, `paypal`, `venmo`, `cashapp`, `.bank`, and `banking` match as well. Spoken app names in `BLOCKED_APP_NAMES`, plus a whole-word `bank`, are refused by `isBlockedAppName` before a launcher query. `AppActions.openApp` also skips any resolved package that `isSensitivePackage` flags.

`assessCommand`, `assessNode`, and `assessTool` block payment phrases (`confirm payment`, `card number`, `one time password`, `add to cart`, `place order`) and payment or secret words (`pay`, `payment`, `buy`, `purchase`, `checkout`, `transfer`, `cvv`, `paypal`, `password`, `passcode`, `otp`, `pin`). Password nodes are blocked even with empty text. The accessibility snapshot does not copy password text into `UiNode`. `setText` and `click` check `AccessibilityNodeInfo.isPassword` again on the live node.

`SafetyGuard.allowsEscape` marks back, home, recents, and notifications as ways to leave a screen. The runtime does not consult that method. Those four fast-path commands call `performGlobalAction` directly and do not run `guardScreen`. Scroll, tap, type, "where is", read-screen, and vision do call `guardScreen` first, and a sensitive or `FLAG_SECURE` window refuses them.

The refusal line is `SafetyGuard.REFUSAL`: "I won't do that. Payments, passwords, and transfers stay manual."

### Logs and notifications

`SafeLog` drops any event that is not a short status code. Do not log transcripts, prompts, screenshots, or typed text. The foreground notification uses `R.string.notification_text` and does not include the transcript.

### Gesture self-cancel

`noteSyntheticGesture` sets a 700 ms window. Touches in that window do not abort the task, so the ripple tap is not treated as the user hitting Stop.

## Model files

Imports land in `context.filesDir/models/`, which is app-private. The copy uses a `.partial` file and is deleted if the GGUF header is invalid, the file is tiny, the optional expected SHA-256 does not match, or an exception is thrown. `ModelRepository.commit` installs a staged file or stream the caller already has. It requires a SHA-256, then renames the partial onto the slot. It does not open a connection. Fluid Speech Pro weight files are stored under the exact `.onnx.data` names the graphs reference, each with a `.sha256` sidecar. `verifyOrDelete` drops a file whose sidecar is missing or does not match a fresh SHA-256. `GgufHeader` accepts magic `GGUF` and versions 1 through 6 only. The native loader repeats that header check before `llama_model_load_from_file`.

## Signing

The release keystore stays outside git. `app/build.gradle.kts` signs a release only when all of these are set:

- `VOXAI_KEYSTORE_PATH`
- `VOXAI_KEYSTORE_PASSWORD`
- `VOXAI_KEY_ALIAS`
- `VOXAI_KEY_PASSWORD`

If none are set, the release APK is unsigned and the debug build type keeps the Android debug key. If some are set and others are empty, configuration fails and names the missing variables. `scripts/resign-apk.sh` uses the same variables. Passwords are given to `apksigner` as `env:` references.

Obtainium upgrades in place only when every GitHub Release APK uses this same certificate and a higher `versionCode`:

| Field | Value |
| --- | --- |
| Certificate subject | `CN=VoxAI Sideload` |
| Certificate SHA-256 | `77:CE:E5:62:2E:DF:A5:7E:9D:88:1B:2C:05:81:FF:F2:AD:56:66:32:3C:2C:B1:A1:FC:7B:54:F0:7C:EA:72:46` |
| Release tag | `vMAJOR.MINOR.PATCH`, published as a non-draft, non-prerelease GitHub Release |
| APK asset | `VoxAI-v<MAJOR>.<MINOR>.<PATCH>-arm64-v8a.apk` |
| Checksum asset | `SHA256SUMS.txt` |

The repository is public, so Obtainium does not need a GitHub token. The APK filter is `VoxAI-v.*-arm64-v8a\.apk`.

Verify an APK you did not just build:

```sh
sha256sum VoxAI-v1.1.0-arm64-v8a.apk
stat -c '%s' VoxAI-v1.1.0-arm64-v8a.apk
apksigner verify --verbose --print-certs VoxAI-v1.1.0-arm64-v8a.apk
sha256sum --strict -c SHA256SUMS.txt
```

The audited v1.1.0 bytes are 47,720,691 bytes with SHA-256 `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79`, and that APK verified as APK Signature Scheme v2. `scripts/release-checksums.sh generate` writes `output/SHA256SUMS.txt` next to the renamed APK, and `verify` checks it.

## Backlog

These are not done. They are the next hardening steps, recorded so a later change does not pretend they already shipped.

**Dependency metadata.** `app/build.gradle.kts` does not set `dependenciesInfo`. AGP's default includes dependency metadata in the APK and the bundle. A later change can set `includeInApk` and `includeInBundle` to false so the shipped APK does not list resolved coordinates.

**R8 log stripping.** `proguard-rules.pro` does not assume `android.util.Log` calls have no side effects. `SafeLog.code` uses `Log.i`. A blanket `-assumenosideeffects` rule on `Log.d`, `Log.v`, and `Log.i` would also remove those status codes unless `SafeLog` is kept or the rule is limited to `d` and `v`. Until that rule exists, release builds still emit the short `VoxAI` info codes.

**Signing key custody.** The private key lives outside the repository. Keep the `VOXAI_KEYSTORE_*` values out of CI logs, and do not reuse `versionCode` 2 for a later APK.
