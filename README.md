# Just One More

Just One More is a private Android activity tracker. It records time in selected apps and can estimate Reel, Short, and feed activity. Open it to see your totals for today or the last seven days.

**[Download the Android APK](https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more.apk)**

Open the link on your Android phone while signed in to a GitHub account with access to this repository. Open the downloaded APK to install it. The [release page](https://github.com/Reniyas717/Just-One-More/releases/latest) lists its SHA-256 checksum.

## What it measures

| App | Foreground time | Optional activity estimates |
| --- | --- | --- |
| Instagram | Yes | Reels seen, stays of at least 3 seconds, and time in the Reels viewer |
| YouTube | Yes | Shorts seen, stays of at least 3 seconds, and time in the Shorts viewer |
| X / Twitter | Yes | Scroll groups in the detected Home feed |
| TikTok, Snapchat, Reddit, Facebook, Threads | Yes | — |

The video count tracks detected visits to an item. Returning to an earlier Reel can add another visit. The three-second metric measures how long the item stayed on screen. X combines closely spaced scroll events into one group. These estimates depend on the screen structure exposed by each app and can vary by version and language.

## Set up

Requires Android 10 or later.

1. Open Just One More and tap **Set up tracking**.
2. Tap **Open Usage access**. In Android Settings, choose **Just One More** and grant access. This measures foreground time for the apps you choose.
3. To count videos and scrolls, read the disclosure in Just One More, tap **Allow in Accessibility settings**, and enable **Just One More activity counts**. If Android says the setting is restricted, open Android **Settings → Apps → Just One More → ⋮ → Allow restricted settings**, then return to Accessibility. [Android restricted settings help](https://support.google.com/android/answer/12623953)
4. Use your selected apps as usual. The tracker shows its UI only when you open it. You can pause tracking or change your app selection from its settings.

Daily totals stay on the phone. The app has no account, uploads, overlays, or notifications. Optional activity counting inspects screen structure in supported feeds and discards transient labels. It stores aggregate counts and time.

## Verify on a phone

1. After granting Usage access, use one selected app for about 30 seconds, press Home, and open Just One More. **Today** should show roughly 30 seconds for that app. Time spent on Home should leave that total unchanged.
2. Enable optional counting. Open Instagram's Reels viewer, wait about 5 seconds on the first Reel, quickly pass the next, and wait 5 seconds on the third. A supported app build should add about 3 to **Reels seen** and 2 to **Stayed 3+ sec**. Let a Reel loop in place and check that the seen count stays steady.
3. Repeat with YouTube Shorts. In the X Home feed, separate your scrolls by about 1 second and check **Feed scrolls**. Each app has its own detection rules.
4. Pause **Track app activity**, use a selected app again, and reopen the tracker. Time and counts should stay fixed for the paused interval. Open **Last 7 days** to check the report includes today's totals.

## Build and verify from source

Use JDK 17 and the Android SDK with platform 36. Connect an Android 10+ device or start an emulator. From PowerShell, run:

```powershell
.\scripts\verify-android.ps1
```

The script builds and installs debug and instrumentation APKs, then checks foreground transitions, pause and selection windows, video deduplication, and saved totals. Pass `-Serial <adb-serial>` when multiple devices are connected. You can build the APK independently with `.\gradlew.bat :app:assembleDebug` or `./gradlew :app:assembleDebug`.
