# HabitTracker

[Русская версия](README.md) · [Download APK](https://github.com/zehtar/HabitTracker/releases/latest) · [Future work](FUTURE_WORK.en.md)

HabitTracker is a personal habit tracker for Android 9 and later. Plan your week by category, log results, and compare your actual workload with your goals. The app works offline without an account or server.

**Installation.** Download the APK from the release page and open it on your phone. This guide describes the `master` branch. The published APK may not include every change yet.

## Optional PC sync

[Server source](https://github.com/zehtar/TailapOS.Server) · [Protocol](https://github.com/zehtar/TailapOS.Server/blob/main/docs/contract-v1/Android.md) · [Test build](app/src/syncTest/README.md)

The diary stays in Room on Android. PC sync requires access to the separate server repository and a configured home server. Export a backup first. Open the [local dashboard](http://127.0.0.1:5187/) on the PC, sign in with the console code and generate a sync QR. Scan it under Settings → PC sync. Checking connectivity does not import history.

Review and confirm the initial transfer on the phone only for an empty server profile. For subsequent sessions, sync changes manually. Offline edits stay queued. Retries reuse operation IDs. A version conflict may pause the exchange. Keep both copies until the conflict is resolved. Server analytics reflect the latest successful exchange. Approved weekly reports retain their original results.

## Daily tracking

Choose a tracking type when creating a habit. For example, check off a daily walk, log minutes of music practice, or count pages read. The type stays fixed so editing a habit preserves the meaning of past entries.

- Set an icon, color, category, priority, personal guideline, and reminders.
- Use the home screen filters and Android widget. Open the **⋮** menu to edit, pause, archive, or reset a streak.
- Review past results in the calendar. Statistics include time spent, activity by category, current and best streaks, and monthly comparisons.

### Pausing and archiving

| Action | Effect on streaks |
| --- | --- |
| Pause until a date or indefinitely | Paused days are skipped. The streak continues when you resume. |
| Archive | History and the best streak are preserved. Returning starts a new streak. |
| Reset streak | Resets the current streak while preserving history and the best streak. |

To bring back a habit, select today, choose **Status → Archive**, and select **Restore from archive**. Archived habits are hidden from the default list and widget, and their reminders stop. Permanent deletion requires confirmation and removes the habit's daily history.

Daily progress counts only habits active on the selected date. Adding a habit leaves earlier percentages unchanged. An unfinished day keeps yesterday's streak until the day ends.

## Weekly planning

Set category goals for Monday through Sunday. The report compares each target with the actual result.

- **Progress** averages completion percentages with each goal capped at 100%.
- **Workload** includes results above 100%. For example, two goals at 200% and 50% give 75% progress and 125% workload. Each goal has equal weight.

You can adjust progress thresholds separately. At the end of the week, rate the result from 1 to 5 and optionally add a note. Revisit deferred reports in the unfinished weeks list. Approved reports preserve their results even when daily entries change later.

## Backups

Export data from Settings to a `.habit` file. The file contains personal data in unencrypted JSON. Store it privately.

**Import replaces all local data.** Export your current data first. Before asking for confirmation, the app checks the file and shows the number of habits, entries, and weekly plans. Importing a backup without weekly plans removes existing plans.

The current backup format is version 6. Imports support versions 2–6. For older data without creation dates, the app uses the earliest entry or pause, falling back to the migration or import date.

## Build and test

The app uses Kotlin, Jetpack Compose, Material 3, ViewModel, Coroutines, Flow, Room, and SQLite. Glance powers the widget and WorkManager handles background updates. The repository includes [Room schemas](app/schemas) starting with version 11. The current database version is 12.

Open the project in Android Studio with Android SDK 37. Run the following in PowerShell from the project root to build the debug APK and run unit tests.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. For [Android tests](app/src/androidTest), connect a test device or start an emulator and run `.\gradlew.bat :app:connectedDebugAndroidTest`. On Linux and macOS, use `./gradlew` in place of `.\gradlew.bat`.
