# SetWaktu – Incremental Improvements

This update keeps the existing UI and workout flow and focuses on the four requested issues.

## 1. Spoken phase announcements on Android
- Added an Android `TextToSpeech` bridge in `MainActivity`.
- The web app now prefers native Android TTS in the APK and keeps Web Speech for desktop browsers.
- Added pending-speech handling so the first phase announcement is not lost while the TTS engine initializes.
- Disabling voice guidance stops native and browser speech.

Note: Spoken language availability depends on the TTS engine and installed voice data on the Android device. If Indonesian voice data is missing, Android may use the device default voice.

## 2. Save Custom Preset
- Replaced the Interval screen's `Save to History` action with `Save Custom Preset`.
- Saves the currently selected/edited workout parameters to local storage.
- Re-saving a preset with the same name updates it instead of creating duplicates.
- Added a Saved Presets list with Load and Delete actions.
- Presets remain searchable from the existing template search.
- Workout completion history remains available in the separate History area; the main action no longer logs a session prematurely.

## 3. Android music controls
- Replaced the previous UI-only media button behavior with real Android active media-session controls.
- Added a `NotificationListenerService` declaration and bridge for Previous, Play/Pause, and Next.
- The user must enable **SetWaktu Media Controls** in Android's Notification Access settings when first using the controls. This is required by Android to access other apps' media sessions.
- If permission is not enabled, tapping a media control opens the relevant Android settings screen.

## 4. Notification timer state synchronization
- Native timer state is persisted in `SharedPreferences` (phase, queue index, remaining seconds, and running/paused state).
- The app restores the native state when it returns to the foreground, including when notification controls were used while the app was backgrounded.
- The JavaScript timer is synchronized from the native state so a notification Pause is reflected on the main timer screen.
- Language switching no longer rebuilds and resets the active interval queue.

## Validation performed
- JavaScript syntax check (`node --check`): passed.
- Android XML parsing: passed.
- ZIP integrity: to be checked after packaging.

## Device testing still required
- Build with GitHub Actions / Android Gradle.
- Test Indonesian TTS on the target Android device and verify TTS voice data is installed.
- Grant Notification Access and test Previous / Play-Pause / Next with a music app.
- Start an interval, background SetWaktu, pause/resume from the notification, return to the app, and confirm the timer state matches.

No physical-device test or successful Gradle build is claimed in this source update.
