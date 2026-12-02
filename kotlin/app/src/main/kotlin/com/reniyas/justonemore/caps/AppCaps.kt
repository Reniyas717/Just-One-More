package com.reniyas.justonemore

import java.time.LocalDate

internal enum class CapKind {
    ITEMS,
    TIME
}

internal enum class CapBlockScope {
    SURFACE_ONLY,
    WHOLE_APP
}

internal data class CapPolicy(
    val itemLimit: Long = 0L,
    val timeLimitMinutes: Long = 0L,
    val scope: CapBlockScope = CapBlockScope.SURFACE_ONLY,
    val itemBonusToday: Long = 0L,
    val timeBonusMinutesToday: Long = 0L,
    val unlockedToday: Boolean = false
) {
    fun effectiveItemLimit(app: TrackedApp): Long? {
        if (itemLimit <= 0L || unlockedToday || app.capItemUnit() == null) return null
        return itemLimit + itemBonusToday.coerceAtLeast(0L)
    }

    fun effectiveTimeLimitMillis(): Long? {
        if (timeLimitMinutes <= 0L || unlockedToday) return null
        return (timeLimitMinutes + timeBonusMinutesToday.coerceAtLeast(0L)) * 60_000L
    }

    val hasAnyLimit: Boolean
        get() = itemLimit > 0L || timeLimitMinutes > 0L
}

internal data class CapProgress(
    val kind: CapKind,
    val used: Long,
    val limit: Long,
    val reached: Boolean,
    val nearLimit: Boolean
)

internal data class CapEvaluation(
    val itemProgress: CapProgress? = null,
    val timeProgress: CapProgress? = null,
    val triggeredKind: CapKind? = null,
    val blockAppNow: Boolean = false
)

internal object AppCaps {
    const val ITEM_EXTENSION_STEP = 25L
    const val TIME_EXTENSION_MINUTES = 15L

    fun evaluate(
        app: TrackedApp,
        policy: CapPolicy,
        usedItems: Long,
        usedMillis: Long,
        onSurface: Boolean
    ): CapEvaluation {
        val itemLimit = policy.effectiveItemLimit(app)
        val itemProgress = itemLimit?.let { limit ->
            val reached = usedItems >= limit
            val nearLimit = !reached && isNearLimit(usedItems, limit)
            CapProgress(CapKind.ITEMS, usedItems, limit, reached, nearLimit)
        }
        val timeLimit = policy.effectiveTimeLimitMillis()
        val timeProgress = timeLimit?.let { limit ->
            val reached = usedMillis >= limit
            val nearLimit = !reached && isNearLimit(usedMillis, limit)
            CapProgress(CapKind.TIME, usedMillis, limit, reached, nearLimit)
        }
        val timeReached = timeProgress?.reached == true
        val itemReached = itemProgress?.reached == true
        val itemBlocksNow = itemReached &&
            (!app.hasSurfaceOnlyOption() || policy.scope == CapBlockScope.WHOLE_APP || onSurface)
        val triggeredKind = when {
            timeReached -> CapKind.TIME
            itemBlocksNow || itemReached -> CapKind.ITEMS
            else -> null
        }
        val blockNow = timeReached || itemBlocksNow
        return CapEvaluation(
            itemProgress = itemProgress,
            timeProgress = timeProgress,
            triggeredKind = triggeredKind,
            blockAppNow = blockNow
        )
    }

    fun isNearLimit(used: Long, limit: Long): Boolean {
        if (limit <= 0L || used <= 0L || used >= limit) return false
        return used.toDouble() / limit.toDouble() >= 0.8
    }

    fun formatMinutes(minutes: Long): String {
        val hours = minutes / 60L
        val remainder = minutes % 60L
        return when {
            hours > 0L && remainder > 0L -> "${hours}h ${remainder}m"
            hours > 0L -> "${hours}h"
            else -> "${remainder}m"
        }
    }
}

internal fun TrackedApp.capItemUnit(): String? = when (this) {
    TrackedApp.INSTAGRAM -> "Reels"
    TrackedApp.YOUTUBE -> "Shorts"
    TrackedApp.FACEBOOK -> "Reels & posts"
    TrackedApp.REDDIT -> "Posts"
    TrackedApp.X -> "Feed scrolls"
    else -> null
}

internal fun TrackedApp.capItemCount(content: ContentTotal): Long = when (this) {
    TrackedApp.REDDIT -> content.posts
    TrackedApp.INSTAGRAM, TrackedApp.YOUTUBE, TrackedApp.X, TrackedApp.FACEBOOK -> content.seen
    else -> 0L
}

internal fun TrackedApp.hasSurfaceOnlyOption(): Boolean =
    this == TrackedApp.INSTAGRAM || this == TrackedApp.YOUTUBE

internal fun TrackedApp.defaultCapScope(): CapBlockScope =
    if (hasSurfaceOnlyOption()) CapBlockScope.SURFACE_ONLY else CapBlockScope.WHOLE_APP

internal fun TrackedApp.surfaceOnlyOptionLabel(): String = when (this) {
    TrackedApp.INSTAGRAM -> "Block Reels only (keep DMs & other tabs)"
    TrackedApp.YOUTUBE -> "Block Shorts only (keep regular videos & subscriptions)"
    else -> "Block feed only"
}

internal fun TrackedApp.surfaceOnlySummary(): String = when (this) {
    TrackedApp.INSTAGRAM -> "Block Reels only (DMs stay open)"
    TrackedApp.YOUTUBE -> "Block Shorts only (regular videos stay open)"
    else -> "Block feed only"
}

internal fun TrackedApp.surfaceOnlyOverlayNote(): String = when (this) {
    TrackedApp.INSTAGRAM -> "Instagram Reels is paused for today. DMs and regular tabs stay open."
    TrackedApp.YOUTUBE -> "YouTube Shorts is paused for today. Regular videos and subscriptions stay open."
    else -> "$reportTitle is paused for today."
}

internal fun TrackingSettings.capPolicy(app: TrackedApp, today: LocalDate = LocalDate.now()): CapPolicy =
    CapPolicy(
        itemLimit = itemCap(app),
        timeLimitMinutes = timeCapMinutes(app),
        scope = capBlockScope(app),
        itemBonusToday = itemBonus(app, today),
        timeBonusMinutesToday = timeBonusMinutes(app, today),
        unlockedToday = isUnlockedToday(app, today)
    )
