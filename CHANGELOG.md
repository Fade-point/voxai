# Changelog

All notable changes to VoxAI are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Android `versionName` matches the SemVer release. Android `versionCode` is a
separate monotonic integer stored in `version.properties`.

## [Unreleased]

## [1.3.1] - 2026-12-19

Refreshed first-run setup and basic tutorial, a re-openable tutorial, a clean top app bar, Fluid STT fallback with Diagnostics self-test, and expanded-overlay auto-center. `versionCode=9`.

### Added

- First-run Setup & Tutorial is four concise pages: 100% local privacy, Microphone + Accessibility + Overlay (with the pre-Accessibility privacy notice and the Allow restricted settings hint), one-tap Sico-GUI-4B + Fluid Speech Pro, and a basic how-to for Start / Stop, the compact waveform, expand/collapse, the hamburger menu, and built-in safety.
- **View tutorial** is in the top-right hamburger menu and in Settings & Appearance, so the tutorial can be opened anytime without resetting onboarding.
- Permissions / Diagnostics has an Engine Diagnostics / Self-Test card for Mic / VAD, STT, and Vision, plus **Run self-test**.

### Fixed

- After Fluid Speech Pro files are installed, a Fluid load or capture failure no longer leaves listening silent. The exact error is shown in Diagnostics and on the expanded overlay, and VoxAI falls back to Android speech recognition.
- Fluid capture now reports AudioRecord, VAD, and sherpa-onnx failures instead of swallowing them. Model install reloads capture so a live session switches engines cleanly.
- Expanding the compact waveform, including the five-second confirmation auto-expand, centers the full overlay horizontally and restores the compact position on collapse.
- Fluid Speech Pro now loads with feature dim 128 and 4 threads, off the main thread. Capture failures always release `AudioRecord`, report `fluid.load` / `fluid.vad` / `fluid.decode`, and fall back to Android speech. Decode runs on a dedicated worker so the mic pump does not stall.
- Session start publishes **Listening** before capture starts, so a Fluid load or fallback notice is not overwritten.
- Vision GPU context or mmproj failure reloads on CPU. Diagnostics shows the granular `vox-error:load:*` code and the last native error line.
- Fluid model load, decode, probe, and release are serialized. Native sherpa handles are not freed while `ensure()` or `decode()` is running. Stop and reload no longer join those threads on the main thread, and stale Fluid callbacks after pause or fallback are dropped.

### Changed

- The top app bar shows the section title only. Cover, unfolded, book, and tabletop posture lines are no longer printed in the bar. Fold layout is unchanged.
- `versionName` 1.3.1, `versionCode` 9. The download user agent is `VoxAI/1.3.1`.

## [1.3.0] - 2026-12-19

Reliability and action-safety pass. `versionCode=8`.

### Added

- Post-action waits use an accessibility quiet detector: 250 ms with no window-state or window-content change, capped at 2.5 s.
- A window-generation and UI-tree hash is taken before vision inference and checked again before a tap or type. A mismatch aborts the stale action. A real screen touch pauses automation.
- Typing tries `ACTION_SET_TEXT`, then the API 33+ accessibility `InputConnection`, then a readback. Clipboard is not used.
- Automated taps and typing are refused on password fields, API 34+ accessibility-data-sensitive nodes, permission-controller and package-installer windows, and a locked screen. Enter-to-Send is blocked on sensitive actions.
- OTP, 2FA, CAPTCHA, and biometric challenge screens hand control back with "Verification needed — please finish on screen".
- The accessibility tree walks windows topmost-first and skips occluded, tiny, invisible, and off-screen nodes.
- On API 34+, screenshots use `takeScreenshotOfWindow` for the active app window. Full-display capture hides the pill only as a fallback.
- A listening session stops after 10 minutes.
- Onboarding and Permissions show a local-only privacy notice before Accessibility Settings.
- The overlay opens as a compact voice-reactive waveform. A tap expands the full pill; a second tap collapses it. A drag does not toggle. The compact pill is semi-transparent; the expanded pill is fully opaque.

### Changed

- `versionName` 1.3.0, `versionCode` 8. The download user agent is `VoxAI/1.3.0`.

### Security

- Password, sensitive, installer, keyguard, and verification screens stay manual. Screen content and audio stay on the phone.

## [1.2.3] - 2026-12-19

Recommended-model checksum fix, byte-weighted download progress, a single Home Start / Stop control, and a warmer Material 3 palette. `versionCode=7`.

### Fixed

- Recommended and searched Hugging Face downloads no longer fail with "The download checksum did not match." after the CDN hop. The eight LFS files redirect to `us.aws.cdn.hf.co`, whose `ETag` is a 64-hex Xet object hash, not the file SHA-256. Integrity now uses the downloaded bytes against the pinned SHA-256. Catalog pins are unchanged.
- A `200` reply after `Range` was sent truncates the `.part` file and writes from byte 0. A checksum or size mismatch deletes `.part` and retries that file once from byte 0. A second failure names the file.
- Bundle progress is weighted by bytes, so the 2.74 GB Sico GGUF is about 65% of the 4.21 GB install instead of one of nine equal steps.

### Changed

- Home uses one Start / Stop button. Start shows the overlay and begins listening. Stop ends listening. The overlay Close button still stops listening and dismisses the pill.
- Local models no longer repeats the Theme picker. Theme stays on Settings & Appearance.
- Bright, Dark, and System use a static indigo, teal, and amber palette with tinted surfaces. Overlay waveform colors follow that palette and keep elevation off.

### Security

- Blob GETs send `Accept-Encoding: identity`. `X-Linked-Etag` is kept across redirects. A CDN `ETag` is never treated as SHA-256. The user agent is `VoxAI/1.2.3`.

## [1.2.2] - 2026-12-19

Overlay Start/Stop, quieter Android speech, and resumable background model downloads. `versionCode=6`.

### Fixed

- The overlay pill shows **Start** while idle and **Stop** while listening. Start uses the same microphone check as the home button and the Quick Settings tile. Stop still releases `AudioRecord`, `SpeechRecognizer`, and the microphone foreground service, then redraws the pill as idle.
- Pill Start/Stop and Close keep a Material ripple, stay tappable, and do not fire a click when the finger lifts outside the button.
- Android `SpeechRecognizer` no longer restores earcon volumes as soon as `startListening()` returns. The dip stays until `onReadyForSpeech` plus 200 ms, with a watchdog, immediate restore on error or Stop, and a short dip around the end cue. On API 33+ the fallback path first feeds an app-owned `AudioRecord` pipe through `EXTRA_AUDIO_SOURCE`, and prefers the on-device recognizer when it is available.
- Model downloads run in a `dataSync` foreground service, so a phone call, app switch, screen lock, or fold does not cancel the transfer. A `.part` file resumes with HTTP `Range`. Transient failures keep the partial file. Cancel and a SHA-256 mismatch delete it.
- Rejecting `EXTRA_AUDIO_SOURCE` before ready now falls back to the `EarconGuard` path. A dataSync foreground timeout pauses the download and keeps `.part` files. Stopping the recognizer mic closes the pipe before joining the pump thread.

### Added

- Home card, when Fluid Speech Pro is not installed: "Install Fluid Speech Pro for 100% local, zero-beep voice recognition", which opens Local Models and starts the one-tap install.
- Download notification with file progress, megabytes, and Cancel.

### Security

- `FOREGROUND_SERVICE_DATA_SYNC` is on the permission allowlist. Range requests stay inside `com.voxai.local.net` and still re-validate every redirect.

## [1.2.1] - 2026-12-19

Overlay stability, a reliable Stop, a Close button, quiet listening, and a top-corner hamburger menu. `versionCode=5`.

### Fixed

- The listening pill no longer flickers or strobes a white outer glow. Display callbacks that only report brightness or refresh rate leave the windows in place. The pill rebinds only when the cover (1248×1972) and inner (2448×1848) sizes actually change. Elevation shadow is off. Layout updates run only when the window position or size changed.
- Stop and Close on the pill receive taps, with press feedback. The pill window stays touchable; the feedback window stays click-through.
- Stop, Close, the notification action, the Quick Settings tile, the in-app button, and a spoken "stop" or "cancel" release `AudioRecord` and destroy `SpeechRecognizer`, end the microphone foreground service, update the pill out of Listening, and do not start capture again.
- Unmatched speech no longer speaks "I didn't catch a command." The pill shows a short status line instead.
- Android speech fallback no longer plays a start/stop beep on every cycle. Earcon streams are restored immediately after the beep window. Alarm, ring, and call volumes are not changed.

### Added

- Close (X) on the pill stops listening and removes the overlay until the user shows it again from Home, Start Listening, or the Quick Settings tile.
- Top-right hamburger menu with Home / Controls, Local Models, Settings & Appearance, and Permissions / Diagnostics. The same menu is used on the cover and the inner screen.

### Security

- Hugging Face text responses are read through a bounded character loop. Zip import counts decompressed bytes while copying and rejects an archive that exceeds the cap.

## [1.2.0] - 2026-12-18

Overlay visibility and a guided on-device model setup. `versionCode=4`.

### Fixed

- The listening pill is attached when Start Listening is tapped, not only inside `onServiceConnected`. A failed accessibility-window add is retried, then falls back to a draw-over window when that permission is granted. The home screen names the failure and links to the overlay or accessibility setting instead of staying silent.
- The pill is placed from the current window bounds and cutout insets, and it is added again when the cover screen (1248×1972) or the inner screen (2448×1848) becomes the active display. A measured size of 0 is replaced with a minimum pill so the window cannot stay 0×0.
- The overlay window root is a resumed lifecycle owner (lifecycle, view-model store, and saved state) so Compose content in that window can draw.

### Added

- First-run step and a three-path Local models screen: the pinned Galaxy Z Fold 8 bundle (Sico-GUI-4B Q4_K_M, mmproj f16, Fluid Speech Pro, about 4.21 GB), Hugging Face GGUF search, and a guided file import.
- Downloads run only after a tap, only to huggingface.co and hf.co hosts, with manual redirect checks, SHA-256 verification, and Fluid `.onnx.data` slots beside the ONNX graphs.

### Security

- The release manifest allowlist adds `INTERNET` and `ACCESS_NETWORK_STATE` and still rejects every other permission. Cleartext, backup, user CAs, and debuggable release builds stay off. Network APIs are confined to `com.voxai.local.net`.
- Obtainium still requires the `CN=VoxAI Sideload` certificate `77:CE:E5:62:2E:DF:A5:7E:9D:88:1B:2C:05:81:FF:F2:AD:56:66:32:3C:2C:B1:A1:FC:7B:54:F0:7C:EA:72:46`.

## [1.1.1] - 2026-12-18

Dark-mode contrast and an on-device theme switch. `versionCode=3`.

### Added

- Bright, Dark, and System theme control on the cover screen, the unfolded inner screen, setup, and local models. The choice is stored in `voxai_prefs` and follows the phone when set to System.
- `version.properties` is the single source of truth for `versionName` and `versionCode`.
- `scripts/release-checksums.sh` generates and verifies `SHA256SUMS.txt` for `VoxAI-v<version>-arm64-v8a.apk`.
- Developer documentation: `ARCHITECTURE.md`, `SECURITY.md`, and `CONTRIBUTING.md`.
- KDoc on the public Kotlin API and Doxygen-style comments on `app/src/main/cpp/vox_runtime.cpp`.
- Obtainium setup for the public GitHub repository. Stable releases publish `VoxAI-v<version>-arm64-v8a.apk` and `SHA256SUMS.txt`. No personal access token is required.

### Fixed

- Dark surfaces no longer draw black text. Cards, fields, buttons, the pill, and the answer card use Material 3 foreground roles. Dynamic color is repaired when a pairing is below 4.5:1 for text or 3:1 for controls, and the static light and dark palettes are the fallback.
- The tap ring and the locate arrow keep a dark halo so they stay visible on light screens.
- Stop from the pill, a spoken "stop" or "cancel", the notification action, the Quick Settings tile, or the in-app button ends the session and stays idle. Cancelling the recognizer no longer counts as an error that flashes red and starts listening again. The microphone service is not sticky.

### Security

- The release keystore is not stored in git. `app/build.gradle.kts` and `scripts/resign-apk.sh` read `VOXAI_KEYSTORE_PATH`, `VOXAI_KEYSTORE_PASSWORD`, `VOXAI_KEY_ALIAS`, and `VOXAI_KEY_PASSWORD`. Unset variables leave the release unsigned.

## [1.1.0] - 2026-12-18

Security-audited on-device inference release. `versionCode=2`.

### Added

- Real `llama.cpp` (`5dc06f60`, including `mtmd`) linked into `libvoxruntime.so`, with Adreno OpenCL GPU execution and an `armv9.2-a+dotprod+i8mm` CPU fallback.
- `sherpa-onnx` 2.0.4 offline speech via the Fluid Speech Pro int8 NeMo Parakeet TDT transducer (`encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`).
- Bundled Silero VAD (`app/src/main/assets/silero_vad.onnx`) segments the microphone before Fluid transcription.
- `scripts/build-llama-android.sh` cross-compiles llama.cpp, the static OpenCL ICD loader, and Adreno kernels.
- Two-slot KV prefix cache so a repeated screenshot re-evaluates only the new user turn.

### Security

- Security audit pass. The release APK still has no network permission, `allowBackup=false`, `usesCleartextTraffic=false`, and `debuggable=false`.
- `verifyNoForbiddenPermissions` remains a release build gate.
- Release APK size: `47,720,691` bytes.
- Release APK SHA-256: `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79`.

## [1.0.0] - 2026-12-18

Initial Galaxy Z Fold 8 local voice-control preview. `versionCode=1`.

### Added

- On-device command router: intent and global-action fast path, accessibility UI-tree actions, and a vision fallback that did not yet link llama.cpp.
- Adaptive Material 3 UI for the 5.5" cover, the 7.6" unfolded inner display, and tabletop and book postures.
- Accessibility overlay pill, tap ripples, "where is" annotations, and a Quick Settings tile.
- Safety guardrails for payment, wallet, banking, password, PIN, and OTP surfaces, plus a five-second countdown before send, post, and delete.
- Arm64 sideload signing and the `verifyNoForbiddenPermissions` network-permission gate.
- Android `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE`) and `TextToSpeech`.

[Unreleased]: https://github.com/Fade-point/voxai/compare/v1.3.1...HEAD
[1.3.1]: https://github.com/Fade-point/voxai/compare/v1.3.0...v1.3.1
[1.3.0]: https://github.com/Fade-point/voxai/compare/v1.2.3...v1.3.0
[1.2.3]: https://github.com/Fade-point/voxai/compare/v1.2.2...v1.2.3
[1.2.2]: https://github.com/Fade-point/voxai/compare/v1.2.1...v1.2.2
[1.2.1]: https://github.com/Fade-point/voxai/compare/v1.2.0...v1.2.1
[1.2.0]: https://github.com/Fade-point/voxai/compare/v1.1.1...v1.2.0
[1.1.1]: https://github.com/Fade-point/voxai/compare/v1.1.0...v1.1.1
[1.1.0]: https://github.com/Fade-point/voxai/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/Fade-point/voxai/releases/tag/v1.0.0
