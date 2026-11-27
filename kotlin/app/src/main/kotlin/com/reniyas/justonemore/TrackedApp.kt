package com.reniyas.justonemore

internal enum class TrackedApp(val packageName: String, val title: String, val counter: Counter?) {
    INSTAGRAM("com.instagram.android", "Instagram", Counter.REELS),
    X("com.twitter.android", "X / Twitter", Counter.FEED),
    YOUTUBE("com.google.android.youtube", "YouTube", Counter.SHORTS),
    TIKTOK("com.zhiliaoapp.musically", "TikTok", null),
    SNAPCHAT("com.snapchat.android", "Snapchat", null),
    REDDIT("com.reddit.frontpage", "Reddit", null),
    FACEBOOK("com.facebook.katana", "Facebook", null),
    THREADS("com.instagram.barcelona", "Threads", null);

    companion object {
        fun forPackage(name: CharSequence?): TrackedApp? =
            entries.firstOrNull { name == it.packageName }
    }
}

internal enum class Counter(val itemsLabel: String, val surfaceLabel: String) {
    REELS("Reels seen", "Reels"),
    FEED("Feed scrolls", "Feed"),
    SHORTS("Shorts seen", "Shorts")
}
