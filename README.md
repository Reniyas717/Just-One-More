# Just One More

See how much time you spend in X, YouTube, Instagram, Reddit, and other apps. Open any tracked app's report to see its daily usage for the last seven days. Your activity totals stay on your phone.

**[Download Usage Edition](https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more.apk)** · **[Download Full Edition](https://github.com/Reniyas717/Just-One-More/releases/latest/download/just-one-more-full.apk)** · [Release notes and checksums](https://github.com/Reniyas717/Just-One-More/releases/latest)

## Install on Android 10 or later

1. Download either `just-one-more.apk` (**Usage** edition) or `just-one-more-full.apk` (**Full** edition) on your phone and tap the file.
2. If Android asks for permission to install from your browser or file manager, tap **Settings**, enable **Allow from this source**, and return to the installer.
3. Tap **Install**, then **Open**. You can turn **Allow from this source** off again after installation.
4. In Just One More, tap **Set up tracking**, then **Open Usage access**. Select **Just One More** in Android Settings and turn on **Permit usage access**.
5. Spend about 30 seconds in a tracked app. Return to Just One More and tap that app under **Activity** to check its time and weekly chart.

To update, use **Update now** when prompted (or **Settings** → **Updates**) to download and verify the latest signed GitHub release for your installed edition in-app, or download the matching APK from the links above and install it over your existing copy to keep your history. Network access is used only to check and download signed releases from GitHub; activity totals stay on your phone.

## Read your activity chart

The main chart shows apps sorted in decreasing order of usage, giving every active app its own segment and legend entry. Tap a segment to see the app and its recorded time. Open **Apps and colors** below the graph, then tap an app to choose its color. Your color and theme choices (`System`, `Light`, `Dark`) are saved on this phone.

Open an app under **By app** for its seven-day chart, daily limit controls, and available feed counters. Snapchat, TikTok, Facebook, and Threads have their own icons and screen-time reports.

## Screen time, feed counts, and daily limits

The **Usage** edition tracks app time and weekly charts without Accessibility access, and can send time-limit notifications on refresh. You can choose which apps to track, pause tracking, or change the theme in **Settings**.

The **Full** edition adds optional real-time counts for Instagram Reels, YouTube Shorts, Facebook Reels & posts, X and Reddit scrolls, visible Reddit posts, optional likes/upvotes/reactions, and real-time enforcement of daily limits:

1. Install `just-one-more-full.apk` (or build Full using the developer steps below).
2. Open **Settings** → **Feed activity** → **Allow in Accessibility settings**. Enable **Just One More activity counts** and return to the app.
3. Turn on **Count likes and upvotes** if you want to record reactions (`Likes added` / `Upvotes added`). Counts depend on the accessibility controls exposed by each app version.
4. Open any app from **Activity** and tap **Set daily limits** to configure a daily **item limit** (`Reels`, `Shorts`, `Posts`, or `Feed scrolls` in Full) and/or a daily **time limit** (all 8 apps).
   - **Notifications**: Grant notification access when prompted (or in **Settings** → **Limits & alerts**) for 80% heads-up alerts and 100% limit-reached alerts with a quick **Extend** action.
   - **Blocker overlay (Full)**: When a limit is reached, Just One More overlays a pause prompt with **Exit \<App\>** (returns to home), **Extend** (`+25` items or `+15m` for today), and confirmed **Unlock for today** (automatically resets at midnight).
   - **Reels / Shorts only**: For Instagram and YouTube item limits, you can choose **Block Reels only (keep DMs & other tabs)** or **Block Shorts only (keep regular videos & subscriptions)**—with a **Leave Reels / Leave Shorts** action—or switch to **Block whole Instagram / YouTube**.

If Play Protect warns on a sideloaded Full APK, use the Usage APK from the link above or review [Google Play Protect guidance](https://developers.google.com/android/play-protect/warning-dev-guidance#app_blocked_to_protect_your_device).

## Check it on your phone

- Use a tracked app, return to **Activity**, and tap its chart segment to see its time.
- Open **Apps and colors**, choose a color, close and reopen Just One More, and check that the color stays selected.
- In Full, enable feed activity and reaction tracking, then compare the report before and after watching a few Reels or Shorts, or adding a like or Reddit upvote yourself.
- Set a small Reels, Shorts, or time limit on an app report and confirm the 80%/100% notification and blocker overlay (**Leave Reels / Leave Shorts**, **Exit**, **Extend**, and **Unlock for today**) behave as configured.

## Build and test

Use JDK 17, Android SDK Platform 36, and an Android 10+ emulator or USB debugging device. Run these commands from the repository root in PowerShell.

```powershell
.\scripts\verify-android.ps1
.\scripts\verify-android.ps1 -Tracking full
```

Use `-Serial <adb-serial>` if several devices are connected. Use a separate test device or emulator if the phone already has the signed release, since Android requires the same signing key for updates.

## Private Groups & Live Leaderboards

Switch to the **Groups** tab in the bottom navigation bar to create or join a private 6-character group:

- Hosts pick which apps count when creating a group (and can update them later with **Edit apps**).
- Leaderboards load immediately from local cache, auto-sync when leaving tracked apps or opening the app, and update live over Supabase Realtime.
- Tap any player row or podium card to view their 7-day trend chart and per-app breakdown.
- Configure your Supabase URL/key in `local.properties` (kept local/gitignored) and run `supabase/schema.sql` in your Supabase SQL Editor with strict RLS enabled.

To build the unsigned release APKs, run `.\gradlew.bat :app:assembleUsageRelease :app:assembleFullRelease`.
