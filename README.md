# Just One More

See how much time you spend in X, YouTube, Instagram, Reddit, and other apps. Open any tracked app's report to see its daily usage for the last seven days. Your activity totals stay on your phone.

**[Download for Android](https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more.apk)** · [Release notes and checksum](https://github.com/Reniyas717/Just-One-More/releases/latest)

## Install on Android 10 or later

1. Open the download link on your phone and tap the downloaded `just-one-more.apk`.
2. If Android asks for permission to install from your browser or file manager, tap **Settings**, enable **Allow from this source**, and return to the installer.
3. Tap **Install**, then **Open**. You can turn **Allow from this source** off again after installation.
4. In Just One More, tap **Set up tracking**, then **Open Usage access**. Select **Just One More** in Android Settings and turn on **Permit usage access**.
5. Spend about 30 seconds in a tracked app. Return to Just One More and tap that app under **Activity** to check its time and weekly chart.

To update, use **Update now** when prompted (or **Settings** → **Updates**) to download and verify the latest signed GitHub release in-app, or download the APK from the link above and install it over your existing copy to keep your history. Network access is used only to check and download signed releases from GitHub; activity totals stay on your phone.

## Read your activity chart

The main chart gives every app its own segment and legend entry. Tap a segment to see the app and its recorded time. Open **Apps and colors** below the graph, then tap an app to choose its color. Your color choices are saved on this phone.

Open an app under **By app** for its seven-day chart and available feed counters. Snapchat, TikTok, Facebook, and Threads have their own icons and screen-time reports.

## Screen time and feed counts

The GitHub download is the **Usage** edition. It shows app time and weekly charts and runs in the background without overlays. You can choose which apps to track, pause tracking, or change the theme in **Settings**.

The **Full** edition adds optional counts for Reel and Short visits, groups of scrolls in X and Reddit, and visible Reddit posts. The Reddit report shows **Posts seen**, **Feed scrolls**, and **Upvotes added** separately. It can also count likes in X, Instagram Reels, and YouTube Shorts, plus Reddit upvotes. Counts depend on the controls exposed by each app version.

1. Build and install Full using the developer steps below.
2. Open **Settings** → **Feed activity** → **Allow in Accessibility settings**. Enable **JOM activity counts** and return to the app.
3. Turn on **Count likes and upvotes** if you want to track them. Open an app's report from **Activity** to see the total. The **Likes added** or **Upvotes added** row shows the total and prompts you to enable tracking when it is off. This starts recording new actions.

If Play Protect blocks an older or Full APK, leave Play Protect enabled and download the current Usage APK from the link above. [Google Play Protect guidance](https://developers.google.com/android/play-protect/warning-dev-guidance#app_blocked_to_protect_your_device)

## Check it on your phone

- Use a tracked app, return to **Activity**, and tap its chart segment to see its time.
- Open **Apps and colors**, choose a color, close and reopen Just One More, and check that the color stays selected.
- In Full, enable feed activity and reaction tracking. Compare the report before and after watching a few Reels or Shorts, or adding a like or Reddit upvote yourself. Counts depend on the accessibility controls exposed by the installed app version.

## Build and test

Use JDK 17, Android SDK Platform 36, and an Android 10+ emulator or USB debugging device. Run these commands from the repository root in PowerShell.

```powershell
.\scripts\verify-android.ps1
.\scripts\verify-android.ps1 -Tracking full
```

Use `-Serial <adb-serial>` if several devices are connected. Use a separate test device or emulator if the phone already has the signed release, since Android requires the same signing key for updates.

To build the unsigned release APKs, run `.\gradlew.bat :app:assembleUsageRelease :app:assembleFullRelease`.
