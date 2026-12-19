# Double Timer — Android APK Project (v1.1)

This package builds **Double Timer** into a standalone Android APK with:
- Exact background countdown via native Java `TimerForegroundService` & `AlarmManager` (compiles directly with Capacitor 6 — no Kotlin Gradle plugin needed)
- **Native Capacitor bridge** (`DoubleTimerNativePlugin.java`) connecting the web UI to Android foreground notifications, vibration channels, and notification action buttons
- **4 end-of-level options**: `YES — Continue to next level`, `5m Break`, `10m Break`, and `15m Break`
- **Vibration pulse** toggle backed by separate Android notification channels (vibrating vs. silent) + `Vibrator` API
- **History & Statistics** tracking both focus levels and break counts with CSV export
- Offline self-contained web bundle inside `www/`
- Check `build-info.json` inside this ZIP to confirm the exact build timestamp

## Updating an existing GitHub repository
GitHub does **not** auto-sync from the web app. To get the latest APK:
1. Unzip this file and **replace all files** in your GitHub repo (especially `www/`, `native-android/`, `package.json`, and `.github/workflows/build-apk.yml`).
2. Commit and push to `main` (or `master`).
3. Open the **Actions** tab → run **Build Double Timer APK** → download the new **DoubleTimer-debug-apk** artifact (`app-debug.apk`).

## Build Locally with Android Studio
```bash
npm install
npx cap add android
npx cap sync android
cp native-android/AndroidManifest.xml android/app/src/main/AndroidManifest.xml
mkdir -p android/app/src/main/java/com/doubletimer/app
cp native-android/*.java android/app/src/main/java/com/doubletimer/app/
cd android && ./gradlew assembleDebug
```
Output APK: `android/app/build/outputs/apk/debug/app-debug.apk`

## Permissions Included
- `POST_NOTIFICATIONS` (Android 13+ alerts)
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE` (keeps countdown alive in background)
- `SCHEDULE_EXACT_ALARM` & `USE_EXACT_ALARM` (precise level/break completion triggers)
- `WAKE_LOCK` & `VIBRATE` (reliable wakeup + haptic pulse)
