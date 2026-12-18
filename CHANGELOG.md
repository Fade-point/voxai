# Changelog

All notable changes to VoxAI are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Android `versionName` matches the SemVer release. Android `versionCode` is a
separate monotonic integer stored in `version.properties`.

## [Unreleased]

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

[Unreleased]: https://github.com/Fade-point/voxai/compare/v1.1.1...HEAD
[1.1.1]: https://github.com/Fade-point/voxai/compare/v1.1.0...v1.1.1
[1.1.0]: https://github.com/Fade-point/voxai/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/Fade-point/voxai/releases/tag/v1.0.0
