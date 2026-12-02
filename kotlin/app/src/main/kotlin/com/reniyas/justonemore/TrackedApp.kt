package com.reniyas.justonemore

internal enum class TrackedApp(val packageName: String, val title: String, val counter: Counter?) {
    INSTAGRAM("com.instagram.android", "Instagram", Counter.REELS),
    X("com.twitter.android", "X / Twitter", Counter.FEED),
    YOUTUBE("com.google.android.youtube", "YouTube", Counter.SHORTS),
    TIKTOK("com.zhiliaoapp.musically", "TikTok", null),
    SNAPCHAT("com.snapchat.android", "Snapchat", null),
    REDDIT("com.reddit.frontpage", "Reddit", Counter.REDDIT_FEED),
    FACEBOOK("com.facebook.katana", "Facebook", Counter.FACEBOOK_FEED),
    THREADS("com.instagram.barcelona", "Threads", null);

    companion object {
        fun forPackage(name: CharSequence?): TrackedApp? =
            entries.firstOrNull { name == it.packageName }
    }
}

internal enum class Counter(val itemsLabel: String, val surfaceLabel: String, val isVideo: Boolean = true) {
    REELS("Reels seen", "Reels"),
    FEED("Feed scrolls", "Feed", isVideo = false),
    REDDIT_FEED("Feed scrolls", "Feed", isVideo = false),
    FACEBOOK_FEED("Reels & posts", "Facebook", isVideo = false),
    SHORTS("Shorts seen", "Shorts")
}
