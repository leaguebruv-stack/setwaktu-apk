# SetWaktu — Play Store Release Preparation (1.0.2)

## Changes in this repository

- Removed the native `ApkUpdater` plugin and its registration from `MainActivity`.
- Removed `REQUEST_INSTALL_PACKAGES` from the Android manifest.
- Removed the `FileProvider` configuration and file-path resource that were only used by APK self-installation.
- Removed the in-app APK download/install controls and remote manifest lookup. The settings screen now explains that updates are delivered through Google Play Store.
- Removed `version.json`, which pointed to `app-debug.apk`.
- Updated the GitHub Actions workflow to build a signed release APK and signed Android App Bundle (AAB), and to upload both as artifacts. It no longer builds/publishes a debug APK artifact.
- Set Android `versionCode` to 2 and `versionName` to 1.0.2 in CI. Confirm that versionCode 2 is greater than any version already uploaded to Play Console before release.

## Preserved

- Existing UI, layout, workout templates, custom presets, timer, stopwatch, history, voice guidance, device notifications, and media notification listener/control bridge.
- Package ID `id.setwaktu.app`.
- Existing release keystore is still supplied through GitHub Actions secrets; no keystore or signing key is included in this repository.

## Items intentionally not changed

- `TimerForegroundService` still declares `mediaPlayback`. Its actual behavior and Google Play foreground-service eligibility must be reviewed before production. Do not change this to another type without matching the real user-visible function and current Android/Play requirements.
- Notification Listener remains because it supports the requested media controls. It is a sensitive special access: explain its purpose clearly in-app and request the user to enable it voluntarily. Its presence alone does not prove it caused the Play Protect warning.
- No claim is made that these changes guarantee Play Protect approval. The exact detection needs a Play Protect details/report or a Google Play Console/App Defense review.

## Build requirements

GitHub Actions secrets required:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS` (expected alias: `setwaktu`)
- `ANDROID_KEY_PASSWORD`

The workflow produces `setwaktu-release-apk` and `setwaktu-release-aab`. Upload the AAB to Play Console Internal Testing first.

## Verification status

Source-level checks are performed when preparing this archive. A real Android Gradle build, physical-device regression test, Play Console review, and Play Protect re-scan must still be completed in CI/on-device.
