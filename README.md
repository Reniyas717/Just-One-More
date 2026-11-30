# Just One More

Just One More shows foreground app time, a weekly chart for each app, and separate reports for X, YouTube Shorts, and Instagram Reels. Activity totals stay on your phone.

**[Download the Android APK](https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more.apk)**

Use the GitHub APK on Android 10 or later. The repository is private, so sign in with an account that has access. The [release page](https://github.com/Reniyas717/Just-One-More/releases/latest) publishes the APK's SHA-256 checksum.

## Use the tracker

1. Open Just One More and tap **Set up tracking → Open Usage access**.
2. Choose **Just One More** in Android Settings and grant Usage access. Return to the tracker.
3. Open an app for about 30 seconds. Return to **Activity** and tap that app's row to see its time and weekly chart. **Today** and **Last 7 days** control the report totals. The daily chart always covers the last seven calendar days.
4. Use **Settings** to choose tracked apps, pause tracking, or choose System, Light, or Dark.

The chime plays as the opening logo moves into Activity. It follows media volume, silent mode, Do Not Disturb, and Android's animation setting. Tracking runs without overlays or notifications.

## Build editions

| Edition | Foreground time and weekly charts | Feed counts |
| --- | --- | --- |
| Usage, the GitHub download | Included | Unavailable |
| Full, built from source | Included | Optional Accessibility access |

The Usage edition omits the Accessibility service that triggered the Play Protect sideload warning. The full edition measures Reel and Short visits, stays of at least three seconds, viewer time, and groups of feed scrolls in X. Those estimates depend on the app version, language, and UI signals. Distribution of the full edition through Play requires review of its Accessibility declaration and disclosure. [Play Protect guidance](https://developers.google.com/android/play-protect/warning-dev-guidance#app_blocked_to_protect_your_device) · [Accessibility policy](https://support.google.com/googleplay/android-developer/answer/10964491)

## Build and verify from source

Use JDK 17 and the Android SDK with platform 36. Connect an Android 10+ device or an emulator.

```powershell
.\scripts\verify-android.ps1
.\scripts\verify-android.ps1 -Tracking full
```

Pass `-Serial <adb-serial>` when multiple devices are connected. The script verifies dashboard launch, foreground transitions, pause and selection windows, video deduplication, and stored daily totals. Run `.\gradlew.bat :app:assembleUsageRelease :app:assembleFullRelease` to build both unsigned release APKs.
