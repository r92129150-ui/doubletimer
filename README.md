# Double Timer — Android APK Project

This package turns **Double Timer** into a standalone Android APK with:
- Exact background countdown using Android `TimerForegroundService` & `AlarmManager`
- 15-second confirmation push notification with **YES — Continue** and **Pause** action buttons
- Offline self-contained web bundle inside `www/`

## Option 1: Build APK in the Cloud (No Android Studio needed)
1. Create a new repository on GitHub and upload all files from this ZIP.
2. Open the **Actions** tab in your GitHub repository.
3. Run **Build Double Timer APK** — in ~2 minutes download **DoubleTimer-debug-apk** (`app-debug.apk`) and install it on your Android phone.

## Option 2: Build Locally with Android Studio
```bash
npm install
npx cap add android
cp native-android/AndroidManifest.xml android/app/src/main/AndroidManifest.xml
mkdir -p android/app/src/main/java/com/doubletimer/app
cp native-android/*.kt android/app/src/main/java/com/doubletimer/app/
npx cap sync android
cd android && ./gradlew assembleDebug
```
Your compiled APK will be at:
`android/app/build/outputs/apk/debug/app-debug.apk`

## Instant Alternative (WebAPK — No Build Step)
You can also open the live Double Timer web app in **Chrome on Android**, tap **Install App** (or Chrome menu → **Add to Home screen / Install app**). Android installs it as a standalone **WebAPK** with offline caching and real background Web Push notifications.

## Permissions Included
- `POST_NOTIFICATIONS` (Android 13+ notification alerts)
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE` (keeps countdown alive in background)
- `SCHEDULE_EXACT_ALARM` & `USE_EXACT_ALARM` (precise level completion trigger)
- `WAKE_LOCK` & `VIBRATE` (reliable wakeup + haptic pulse)
