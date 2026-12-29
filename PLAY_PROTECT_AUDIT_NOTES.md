# SetWaktu v1.0.3 — Play Protect investigation build

## Changes
- Temporarily removed the Android NotificationListenerService declaration and implementation.
- Removed the JavaScript bridge methods that checked/requested notification access and controlled other apps’ media sessions.
- Kept the existing media-control UI entry points, but they now show a temporary-disabled message.
- The APK auto-installer was already absent in the supplied v1.0.2 repository; no installer permission is added.
- Timer, stopwatch, presets, voice guidance, and existing UI assets are otherwise retained.

## Important
This source change does NOT guarantee that Google Play Protect will stop blocking the app. The screenshot wording alone does not identify the exact detection. Build and test a fresh signed release, inspect its merged manifest and Play Protect verdict, and use Google Play Console / Play Protect appeal channels if the warning persists.

## Versioning
The existing workflow version values were not changed automatically because the correct next versionCode depends on the highest version already uploaded to Play Console. Increase versionCode before publishing if needed.
