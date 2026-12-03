<div align="center">
  <img src=".github/logo.svg" alt="Just One More logo" width="84" height="84" />
  <h1>Just One More</h1>
  <p>Zero-dependency Android screen-time, short-form feed counter, daily cap enforcer, and private friend leaderboard.</p>
  <p>
    <a href="https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more.apk"><strong>Download Usage Edition</strong></a>
    &nbsp;&middot;&nbsp;
    <a href="https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more-full.apk"><strong>Download Full Edition</strong></a>
    &nbsp;&middot;&nbsp;
    <a href="https://github.com/Reniyas717/Just-One-More/releases/latest"><strong>Latest Release &amp; SHA-256</strong></a>
  </p>
</div>

---

Just One More helps you see how much time you spend and how many times you scroll or react inside short-form and social apps. Activity totals are stored locally in SQLite with zero third-party SDKs, analytics, or ads.

## Editions

| Capability | Usage Edition (`just-one-more.apk`) | Full Edition (`just-one-more-full.apk`) |
| :--- | :--- | :--- |
| App screen time & longest session | Included | Included |
| Interactive 7-day breakdown charts | Included | Included |
| Tracked app & chart color customization | Included | Included |
| Daily time-limit notifications | Included | Included |
| Daily activity summary at 11 PM local time | Included | Included |
| Reels, Shorts, Facebook & feed scroll counters | — | Included (Accessibility) |
| Likes & upvotes tracking | — | Included (Accessibility) |
| Live blocker overlay (Reels/Shorts-only or whole app) | — | Included (Accessibility) |
| Payment pause tile & shortcut | — | Included |
| Private **Groups** leaderboard & Realtime sync | Included | Included |
| In-app SHA-256 verified GitHub self-updater | Included | Included |

## Supported Apps

| App | Package | Usage Edition | Full Edition Counters |
| :--- | :--- | :--- | :--- |
| **Instagram** | `com.instagram.android` | Screen time | Reels viewed, 3+ sec stays, viewer time, likes |
| **YouTube** | `com.google.android.youtube` | Screen time | Shorts viewed, 3+ sec stays, viewer time, likes |
| **Facebook** | `com.facebook.katana` | Screen time | Reels & feed scrolls, reactions |
| **X / Twitter** | `com.twitter.android` | Screen time | Feed scroll bursts, likes |
| **Reddit** | `com.reddit.frontpage` | Screen time | Scroll bursts, upvotes |
| **TikTok** | `com.zhiliaoapp.musically` | Screen time | Screen time |
| **Snapchat** | `com.snapchat.android` | Screen time | Screen time |
| **Threads** | `com.instagram.barcelona` | Screen time | Screen time |

## Getting Started

1. Download **Usage** (`just-one-more.apk`) or **Full** (`just-one-more-full.apk`) on Android 10 (API 29) or later.
2. Allow installs from your browser/file manager if prompted, install the APK, and open **Just One More**.
3. Switch to the **Settings** tab in the bottom navigation bar and tap **Open Usage access** to permit screen-time tracking.
4. *(Full edition)* In **Settings → Feed activity**, enable **Just One More activity counts** in Android Accessibility settings (and toggle **Count likes and upvotes** if desired).

> [!TIP]
> Tap any day bar inside an app's **App time by day** chart to inspect that day's exact duration, viewed-video or feed-scroll count, and likes. Tap any segment in the stacked overview strip above **By app** to inspect individual app totals.

Reels and Shorts count videos viewed, including the first video when the viewer opens. Watching the first video and swiping twice records three views. X, Reddit, and Facebook feed counts measure scrolling bursts. Groups combine these counts under **Activity**.

## Key Features

### Activity & Interactive Reports
- **Event-based session reconstruction:** Queries `UsageStatsManager` events starting 24 hours before the window, reconstructs foreground intervals clipped at screen-off/lock boundaries, and filters them strictly to active tracking periods.
- **Interactive 7-day charts:** Select any day column in an app report to open an anchored popup showing that day's time, viewed videos or feed scrolls, and likes.
- **Zero-dependency persistence:** All usage and feed counts write idempotently to a compact two-table SQLite database (`StatsDatabase`).

### Daily Limits & Blocker Overlay (Full)
- Configure daily **video or feed-scroll caps** and **time caps** per app directly from its Activity detail page.
- Receives 80% heads-up alerts and 100% limit alerts with quick **Extend** (`+25` videos or scrolls / `+15m`) or midnight-resetting **Unlock for today** controls.
- For Instagram Reels and YouTube Shorts, choose **surface-only** enforcement to pause Reels/Shorts while leaving DMs and subscriptions accessible.

> [!NOTE]
> Some payment and banking apps block checkout while an Accessibility service is active. Use the **Pause for pay** Quick Settings tile, launcher shortcut, or button in **Settings** to pause feed counting in one tap without removing other settings. If Google Play Protect warns on a sideloaded Full APK, use the Usage APK or review [Play Protect developer guidance](https://developers.google.com/android/play-protect/warning-dev-guidance#app_blocked_to_protect_your_device).

### Daily summary

In **Settings → Limits & alerts**, allow notifications and leave **Daily summary at 11 PM** on. The notification shows your top three recorded apps, with available views, feed scrolls, likes/upvotes and app time. It reads your local activity database and does not need a network connection.

Delivery follows your phone's local time and adjusts after a time-zone change or restart. Android battery saving can delay it past 11 PM. If that happens after midnight, the notification names the day it summarizes. Switch it off in Settings to stop future summaries.

### If activity is missing or looks too high

1. Open **Settings** and check **Track app activity** and your selected apps. Allow **Usage access** for app time.
2. For views, scrolls and reactions, install the **Full Edition**, enable **Just One More** in Android Accessibility, and turn on **Count feed activity**. Turn on **Count likes and upvotes** separately if wanted.
3. If you used **Pause for payment**, turn Accessibility back on. Some phones also require allowing background activity in their battery settings.
4. Return to Activity and tap **Refresh**, then open the app's report. Activity starts when tracking is enabled; the app cannot reconstruct past views or reactions.

For a quick Reels/Shorts check, note the current count, watch the first video, swipe exactly twice, then return and refresh. Three viewed videos should add **3**, including the first video. Open a shared Instagram Reel into its playback viewer to count it; a thumbnail sitting in a DM does not count. Instagram versions must expose compatible Accessibility controls, so unsupported layouts can still miss views.

X, Reddit and Facebook feed counts measure **scroll bursts**, not the exact number of distinct posts or tweets on screen. A fling's repeated frames count together. Likes/upvotes count new observed reactions while tracking is enabled, rather than importing existing likes.

Recent counter fixes prevent overlapping tracking windows from doubling elapsed time, preserve video identity through temporary control loss, and accept supported page/list-position signals when pixel deltas are absent. Existing historical overcounts are preserved rather than guessed away. If a controlled check still fails, include the phone model, Android/app versions, edition, permission state, and before/after counts in an issue; do not include private messages or screenshots of personal feeds.

### Private Groups & Live Leaderboards
- Switch to the **Groups** tab in the bottom navigation bar to create a private group or join with a 6-character invite code.
- **Leave or delete:** In a group, open **Manage group** and choose **Leave group**. If a host leaves, the longest-standing member becomes host. Hosts can use **Delete group** to remove the group and its leaderboard for everyone while preserving personal activity history.
- **Custom Supabase projects:** Apply the [group removal migration](supabase/migrations/202612020001_group_removal.sql) to enable these actions on an existing Groups database.
- **Host app selection:** Hosts pick which tracked apps count and set the default leaderboard metric (**Activity**, **Likes**, or **Time**) during creation or anytime via **Edit apps**.
- **Member reports:** Tap a name in the leaderboard to inspect their 7-day bar chart, daily average/peak, and per-app totals.
- **Automatic Sync & Realtime:** Cache-first rendering opens instantly, stats sync automatically when you open the app, leave a tracked app, or hit the 15-minute `JobScheduler` refresh, and live WebSocket updates reflect new joins and rank changes automatically. Solo users remain completely offline.

- **Tracking permissions:** Enable **Share missing tracking permissions** in Settings to share missing Usage or Accessibility access with your groups. Tap a member with a down arrow to see the permissions they shared. Apply the [tracking permissions migration](supabase/migrations/202612030001_group_tracking_permissions.sql) to enable this on an existing Groups database.

### Home-screen widgets

Add **Personal activity** or **Group leaderboard** from your launcher. The gear changes the app or group, metric, date range, and widget theme (**App theme**, **Light**, or **Dark**). Resize the widget vertically to see more information. Both widgets show the latest totals available to the app.

### Self-Updates & Navigation
- **Bottom navigation:** Instant switching across **Activity**, **Groups**, and **Settings** tabs with Inter and a dark slate theme by default. Light and system themes are available in Settings.
- Tap the refresh icon on Activity, app reports, Groups, member reports, or Settings.
- **Verified updates:** Checks GitHub Releases via ETag-cached metadata, picks the matching edition APK, verifies HTTPS origin + SHA-256 digest before prompting `PackageInstaller`.

## Project Architecture

```text
Just-One-More/
├── kotlin/app/src/
│   ├── main/kotlin/com/reniyas/justonemore/
│   │   ├── MainActivity.kt               # Single-activity shell, bottom nav, settings & app navigation
│   │   ├── ui/                           # ScreenStyle theme, BottomNav, Dashboard, WeekChart, TallyIntro
│   │   ├── tracking/                     # TrackedApp, UsageTimeline, AppUsage, StatsDatabase, Counters
│   │   ├── caps/                         # CapPolicy evaluation, notifications, quick action receiver
│   │   ├── groups/                       # GroupsViewController, GroupSheets, GroupSync, Realtime WebSocket
│   │   └── updates/                      # ETag + SHA-256 verified GitHub Release installer
│   ├── full/kotlin/com/reniyas/justonemore/
│   │   ├── ContentTrackingService.kt     # Accessibility service for Reels, Shorts, FB, X, Reddit & likes
│   │   ├── ContentSignals.kt             # App-specific viewport/node tree heuristics
│   │   ├── CapOverlay.kt                 # Surface-aware blocker overlay
│   │   └── PaymentPauseTileService.kt    # Quick Settings pause/resume tile
│   ├── usage/                            # No-op accessibility stubs for Usage edition
│   └── androidTest/                      # On-device VerificationRunner suite
└── scripts/
    └── verify-android.ps1                # Build, install, and instrument verification helper
```

## Build & Verify Locally

Requires **JDK 17+**, **Android SDK Platform 36** (`minSdk 29`), and an Android 10+ device or emulator with USB debugging enabled.

```powershell
# Build both product flavors
.\gradlew.bat :app:assembleUsageDebug :app:assembleFullDebug

# Run on-device instrumentation suite (Usage or Full)
.\scripts\verify-android.ps1
.\scripts\verify-android.ps1 -Tracking full

# Build release APKs
.\gradlew.bat :app:assembleUsageRelease :app:assembleFullRelease
```

> [!IMPORTANT]
> If your device already runs a release-signed APK, uninstall it or use a separate device/emulator before running debug instrumentation tests (`verify-android.ps1`), as Android requires matching signatures for in-place updates.
