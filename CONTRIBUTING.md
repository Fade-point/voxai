# Contributing

VoxAI is an on-device Android app. Changes should stay understandable to an Android engineer and to an ML engineer who has not seen the tree before. Read `ARCHITECTURE.md` before adding a command, a tool, or a native call. Read `SECURITY.md` before touching the manifest, Gradle, or the prompt.

`main` is the release line. Tags `v1.0.0` and `v1.1.0` point at the commits that produced those version codes. Do not rebase or rewrite a commit that already has a tag.

## Workflow

1. Branch from `main`. Use a short, lowercase name that says what the branch changes.
2. Keep `core/` free of Android imports. UI, services, and JNI stay in `app/`.
3. Add or update a unit test in `core/src/test` when you change routing, safety, fold layout, tool parsing, or the version-independent policy types.
4. Run the checks below. Do not commit `local.properties`, `third_party/`, `native/`, or an APK. Those paths are gitignored. Do not commit the source bundle.
5. Open a pull request into `main`. Describe the user-visible change and which layer it touches (fast path, UI tree, vision, speech, packaging).
6. Squash only your own untagged commits. A tagged commit stays where it is.

The repository was imported from `cursor/voxai-android-ca10` without rewriting those commits:

| Commit | Tag | Meaning |
| --- | --- | --- |
| `21907c5e404c20ea697ce2f3bab3170fba5df2af` | | Initialize project |
| `cd9552a0e60e842dd29eb69d2cbf53801b75d06e` | `v1.0.0` | First Z Fold 8 preview, `versionCode` 1 |
| `d220194284b129cc2524f91ea67f1108596cf9b3` | `v1.1.0` | llama.cpp and sherpa-onnx, `versionCode` 2 |

## SemVer and versionCode

Semantic Versioning 2.0.0 applies to `versionName`. Android `versionCode` is a separate integer that must increase for every APK you install over a previous one.

`version.properties` is the only file that sets the numbers. `app/build.gradle.kts` reads it at configuration time and fails if `VERSION_NAME` is not `VERSION_MAJOR.VERSION_MINOR.VERSION_PATCH`.

| Change | Version | versionCode |
| --- | --- | --- |
| Docs, comments, tests only | Leave the current version. Put the note under `[Unreleased]` in `CHANGELOG.md`. | Do not bump. |
| Backward-compatible behavior | Increment `VERSION_MINOR`, set `VERSION_PATCH` to 0. | Increment `VERSION_CODE` by at least 1. |
| Bug fix only | Increment `VERSION_PATCH`. | Increment `VERSION_CODE` by at least 1. |
| Breaking command, tool, or model-file contract | Increment `VERSION_MAJOR`, set minor and patch to 0. | Increment `VERSION_CODE` by at least 1. |

Checklist for a release bump:

1. Edit `version.properties`. Set `VERSION_NAME` to the same `MAJOR.MINOR.PATCH` triple. Increase `VERSION_CODE` by at least 1. Never reuse or decrease a `versionCode`. Obtainium and Android both refuse a downgrade.
2. Move `[Unreleased]` notes into a new `## [X.Y.Z] - YYYY-MM-DD` section in `CHANGELOG.md`. Follow Keep a Changelog 1.1.0 categories (`Added`, `Changed`, `Fixed`, `Security`, and the others when they apply). Leave a fresh empty `[Unreleased]` section.
3. Export the same release keystore on every build. The file stays outside git. `VOXAI_KEYSTORE_PATH`, `VOXAI_KEYSTORE_PASSWORD`, `VOXAI_KEY_ALIAS`, and `VOXAI_KEY_PASSWORD` must all be set. The certificate SHA-256 must stay `77:CE:E5:62:2E:DF:A5:7E:9D:88:1B:2C:05:81:FF:F2:AD:56:66:32:3C:2C:B1:A1:FC:7B:54:F0:7C:EA:72:46`. A different key forces users to uninstall before Obtainium can install the next APK.
4. Run `./gradlew test verifyNoForbiddenPermissions assembleRelease`.
5. Run `scripts/release-checksums.sh generate` and `scripts/release-checksums.sh verify`. That writes `output/VoxAI-vX.Y.Z-arm64-v8a.apk` and `output/SHA256SUMS.txt`. Record the byte size and SHA-256 in the changelog.
6. Commit the version and changelog. Tag the release commit, annotated, as `vX.Y.Z` (the SemVer tag, not a prerelease suffix). Push the tag.

```sh
git tag -a vX.Y.Z <release-commit> -m "vX.Y.Z — short summary"
git push origin vX.Y.Z
```

7. Publish a GitHub Release for that tag. It must be a stable release: not a draft, and not marked prerelease. Attach two assets directly:
   - `VoxAI-v<MAJOR>.<MINOR>.<PATCH>-arm64-v8a.apk`
   - `SHA256SUMS.txt`

Obtainium on the public repo `https://github.com/Fade-point/voxai` selects assets with `VoxAI-v.*-arm64-v8a\.apk`. No GitHub token is required. Do not move an existing tag. Ship a new patch version instead.

The v1.1.0 APK that matches tag `v1.1.0` is 47,720,691 bytes, SHA-256 `ea75b58a01a30528147a59749a2bf6781082b40405ffc05c1f9b54173c88ac79`.

## Tests and the manifest gate

```sh
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=$HOME/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew test verifyNoForbiddenPermissions
```

`test` is the `:core` JUnit task (`core/build.gradle.kts`, `useJUnit()`). The 15 tests are:

| Class | What it locks |
| --- | --- |
| `RouterPlannerTest` | Fast-path phrases, tree and vision routes, payment block, countdown, kill switch |
| `TreeSafetyTest` | Click matching, password and payment nodes, hit testing, package block list |
| `VisionFoldSafetyTest` | Tool-call parser, vision loop caps, untrusted screen fence, prefix cache, five-second confirm, Z Fold 8 postures, resource plan, speech backend selection, GGUF and manifest checks |

`verifyNoForbiddenPermissions` is defined in `app/build.gradle.kts`. It needs SDK 35 because it reads the merged release manifest. It does not need the NDK and it does not compile llama.cpp. `assembleRelease` does both, and it depends on this task.

A full release build also needs NDK `27.2.12479018`, CMake, and Ninja:

```sh
./gradlew assembleRelease
```

That runs `buildLlamaAndroid` before the external native build. The script is cached: if `native/llama-android/BUILD_INFO` matches the llama commit, the ARM arch, and the Hexagon flag, it exits without rebuilding.

## Documentation

User-facing setup stays in `README.md`. Design stays in `ARCHITECTURE.md`. Threats and controls stay in `SECURITY.md`. Release notes stay in `CHANGELOG.md`. When you add a public type or a JNI entry point, update the architecture page in the same change so the names do not drift.

### Kotlin

Public classes, interfaces, objects, and functions in `core/src/main` and `app/src/main/java` use KDoc. Say what the type is for, and the invariant the caller must not break. Skip a comment that only repeats the identifier.

`core/` must not import Android. `verifyNoForbiddenPermissions` scans `core/src/main` and `app/src/main` as text, including comments. Do not put banned network tokens or URL schemes in those files. Name the policy in words ("no network permission") instead of pasting an API type the scanner rejects.

### C++

`app/src/main/cpp/vox_runtime.cpp` uses Doxygen-style `/** ... */` comments on the file, the engine, and each JNI entry. Document the lock (`g_mu`), the lock-free stop flag, who frees a pointer, and the `vox-error:*` strings. The same scanner rejects `http://`, `https://`, `socket(`, `getaddrinfo`, and `curl/` in `.cpp` comments. The NDK toolchain file is the place those flags already live. Do not restate them as URL examples.

Do not change control flow in a comment-only change. If a comment and the code disagree, fix the comment or change the code in a separate, tested commit.

## Signing notes

The release keystore is not in git. `*.jks`, `*.keystore`, `*.p12`, and `keystore/` are ignored. Sign with `VOXAI_KEYSTORE_PATH`, `VOXAI_KEYSTORE_PASSWORD`, `VOXAI_KEY_ALIAS`, and `VOXAI_KEY_PASSWORD`. When those variables are unset, `assembleRelease` produces an unsigned APK and debug builds use the Android debug key, so `./gradlew test verifyNoForbiddenPermissions` does not need a secret.

`scripts/resign-apk.sh` reads the same variables and passes them to `apksigner` through `env:` so the values are not command arguments. Every Obtainium release must use the certificate SHA-256 `77:CE:E5:62:2E:DF:A5:7E:9D:88:1B:2C:05:81:FF:F2:AD:56:66:32:3C:2C:B1:A1:FC:7B:54:F0:7C:EA:72:46`. Do not commit a keystore or a signing password.
