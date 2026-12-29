# SetWaktu — Repository Audit (Play Store preparation)

This repository is prepared for a Google Play distribution workflow. The app's existing interface and workout features are retained.

## Changes in this revision

1. Removed the native APK self-updater plugin and its registration.
2. Removed `REQUEST_INSTALL_PACKAGES`, the APK installer `FileProvider`, and its file-path resource.
3. Removed the in-app APK download/install UI and remote `version.json` lookup. Updates are intended to be delivered by Google Play.
4. Removed the stale version manifest that referenced `app-debug.apk`.
5. Updated GitHub Actions to build and upload a signed Release APK for device testing and a signed Release AAB for Play Console Internal Testing.
6. CI sets Android `versionCode` to 2 and `versionName` to `1.0.2`.

## Features retained

- Interval workout timer and workout templates
- Custom presets and workout history
- Stopwatch and standard timer
- Voice guidance and device notifications
- Notification Listener-based media controls
- Existing app package ID: `id.setwaktu.app`

## Items requiring review before production

- `TimerForegroundService` is currently declared with `foregroundServiceType="mediaPlayback"`. Its actual purpose is a workout timer, so the service type and current Google Play foreground-service requirements need a deliberate review. This was not changed in this patch to avoid introducing an untested Android service behavior change.
- Notification Listener is a sensitive special access. Keep it only because media controls are an intended feature; clearly explain its purpose to users and let users enable it voluntarily. Its presence does not establish the cause of the Play Protect warning.
- These source changes do not guarantee Play Protect approval. The exact detection reason is not shown in the supplied screenshot. Review the detailed Play Protect report or submit the app for Google's review if the warning persists.

## GitHub Actions secrets

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS` (expected: `setwaktu`)
- `ANDROID_KEY_PASSWORD`

The keystore itself is not included in this ZIP. Keep the original JKS backed up securely.

## Release sequence

1. Confirm `versionCode 2` is greater than the highest version code already uploaded to Play Console. If not, increase it before building.
2. Run the GitHub Actions workflow.
3. Review the `setwaktu-release-aab` artifact and upload it to Internal Testing.
4. Test installation, updates, timer behavior, media controls, notifications, and background behavior on physical devices.
5. Resolve any Play Console policy or Play Protect warning before production rollout.

## Verification limits

Source-level XML, JSON, and JavaScript syntax checks were performed while preparing this archive. A Gradle build, physical-device test, Play Console review, and Play Protect re-scan have not been performed here.
