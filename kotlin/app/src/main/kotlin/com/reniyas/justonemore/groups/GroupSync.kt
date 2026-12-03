package com.reniyas.justonemore

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicBoolean

internal enum class GroupMetric(val label: String) {
    ITEMS("Activity"),
    LIKES("Likes"),
    TIME("Time");

    companion object {
        fun fromRaw(raw: String?): GroupMetric =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ITEMS
    }
}

internal data class UserGroup(
    val id: String,
    val name: String,
    val inviteCode: String,
    val trackedApps: Set<TrackedApp> = GroupSync.DEFAULT_TRACKED_APPS,
    val defaultMetric: GroupMetric = GroupMetric.ITEMS,
    val createdAt: String = ""
)

internal data class LeaderboardEntry(
    val userId: String,
    val displayName: String,
    val role: String,
    val igReelsSeen: Long,
    val ytShortsSeen: Long,
    val fbReelsSeen: Long = 0L,
    val xScrollsSeen: Long,
    val redditScrollsSeen: Long,
    val totalVideosSeen: Long,
    val totalFeedSeen: Long,
    val groupItemsSeen: Long = 0L,
    val totalLikesSeen: Long = 0L,
    val groupLikesSeen: Long = 0L,
    val igTimeMs: Long,
    val ytTimeMs: Long,
    val fbTimeMs: Long = 0L,
    val xTimeMs: Long = 0L,
    val redditTimeMs: Long = 0L,
    val totalTimeMs: Long,
    val allAppsTimeMs: Long,
    val groupTimeMs: Long = 0L,
    val lastSyncedAt: String?,
    val missingPermissions: List<String> = emptyList()
) {
    fun itemsFor(apps: Set<TrackedApp>): Long {
        if (groupItemsSeen > 0L) return groupItemsSeen
        var sum = 0L
        if (TrackedApp.INSTAGRAM in apps) sum += igReelsSeen
        if (TrackedApp.YOUTUBE in apps) sum += ytShortsSeen
        if (TrackedApp.FACEBOOK in apps) sum += fbReelsSeen
        if (TrackedApp.X in apps) sum += xScrollsSeen
        if (TrackedApp.REDDIT in apps) sum += redditScrollsSeen
        return sum
    }

    fun likesFor(apps: Set<TrackedApp>): Long =
        if (groupLikesSeen > 0L) groupLikesSeen else totalLikesSeen

    fun timeFor(apps: Set<TrackedApp>): Long {
        if (groupTimeMs > 0L) return groupTimeMs
        var sum = 0L
        if (TrackedApp.INSTAGRAM in apps) sum += igTimeMs
        if (TrackedApp.YOUTUBE in apps) sum += ytTimeMs
        if (TrackedApp.FACEBOOK in apps) sum += fbTimeMs
        if (TrackedApp.X in apps) sum += xTimeMs
        if (TrackedApp.REDDIT in apps) sum += redditTimeMs
        if (sum == 0L && allAppsTimeMs > 0L) return allAppsTimeMs
        return sum
    }
}

internal data class MemberDailyRow(
    val day: LocalDate,
    val app: TrackedApp,
    val seen: Long,
    val likes: Long,
    val timeMs: Long,
    val updatedAt: String?
)

internal data class GroupSnapshot(
    val groups: List<UserGroup>,
    val selectedGroup: UserGroup?,
    val entries: List<LeaderboardEntry>,
    val syncedNow: Boolean,
    val syncError: String? = null
)

internal sealed class SyncOutcome<out T> {
    data class Ok<T>(val value: T) : SyncOutcome<T>()
    data class Err(val message: String) : SyncOutcome<Nothing>()
}

internal object GroupSync {
    val DEFAULT_TRACKED_APPS: Set<TrackedApp> = setOf(
        TrackedApp.INSTAGRAM,
        TrackedApp.YOUTUBE,
        TrackedApp.FACEBOOK,
        TrackedApp.X
    )

    private const val PREFS = "groups"
    private const val KEY_CUSTOM_URL = "custom_supabase_url"
    private const val KEY_CUSTOM_KEY = "custom_supabase_key"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at_ms"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_DISPLAY_NAME = "display_name"
    private const val KEY_SELECTED_GROUP = "selected_group_id"
    private const val KEY_GROUPS_CACHE = "groups_cache_json"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_GROUP_LOCAL_APPS = "group_local_apps_"
    private const val KEY_GROUP_LOCAL_METRIC = "group_local_metric_"
    private const val KEY_LB_CACHE_PREFIX = "lb_cache_"
    private const val KEY_MEMBER_CACHE_PREFIX = "member_cache_"

    private val bgSyncPool = Executors.newSingleThreadExecutor()
    private val widgetSyncQueued = AtomicBoolean(false)
    private val widgetBoardSync = mutableMapOf<Pair<String, Boolean>, Long>()
    private val fastPool = Executors.newFixedThreadPool(3)
    private val bgSyncRunning = AtomicBoolean(false)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun supabaseUrl(context: Context): String =
        BuildConfig.SUPABASE_URL.trim().trimEnd('/').ifBlank {
            prefs(context).getString(KEY_CUSTOM_URL, "").orEmpty().trim().trimEnd('/')
        }

    fun supabaseAnonKey(context: Context): String =
        BuildConfig.SUPABASE_ANON_KEY.trim().ifBlank {
            prefs(context).getString(KEY_CUSTOM_KEY, "").orEmpty().trim()
        }

    fun isBuiltInConfig(): Boolean =
        isSafeSupabaseUrl(BuildConfig.SUPABASE_URL.trim()) && BuildConfig.SUPABASE_ANON_KEY.trim().isNotBlank()

    fun isConfigured(context: Context): Boolean =
        isSafeSupabaseUrl(supabaseUrl(context)) && supabaseAnonKey(context).isNotBlank()

    fun setCustomConfig(context: Context, url: String, anonKey: String) {
        prefs(context).edit()
            .putString(KEY_CUSTOM_URL, url.trim().trimEnd('/'))
            .putString(KEY_CUSTOM_KEY, anonKey.trim())
            .apply()
    }

    fun hasSession(context: Context): Boolean =
        !prefs(context).getString(KEY_ACCESS_TOKEN, null).isNullOrBlank() &&
            !prefs(context).getString(KEY_USER_ID, null).isNullOrBlank()

    fun userId(context: Context): String? =
        prefs(context).getString(KEY_USER_ID, null)?.takeIf(String::isNotBlank)

    fun validAccessToken(context: Context): String? {
        val outcome = ensureSignedIn(context)
        return (outcome as? SyncOutcome.Ok)?.value
    }

    fun displayName(context: Context): String =
        prefs(context).getString(KEY_DISPLAY_NAME, null)?.takeIf(String::isNotBlank) ?: "Player"

    fun setLocalDisplayName(context: Context, name: String) {
        val clean = normalizeDisplayName(name) ?: return
        prefs(context).edit().putString(KEY_DISPLAY_NAME, clean).apply()
    }

    fun selectedGroupId(context: Context): String? =
        prefs(context).getString(KEY_SELECTED_GROUP, null)?.takeIf(String::isNotBlank)

    fun setSelectedGroupId(context: Context, groupId: String?) {
        val editor = prefs(context).edit()
        if (groupId.isNullOrBlank()) editor.remove(KEY_SELECTED_GROUP)
        else editor.putString(KEY_SELECTED_GROUP, groupId)
        editor.apply()
    }

    fun lastSyncMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    fun cachedGroups(context: Context): List<UserGroup> =
        enrichWithLocalPreferences(context, parseGroupsJson(prefs(context).getString(KEY_GROUPS_CACHE, "[]").orEmpty()))

    fun cachedLeaderboard(context: Context, groupId: String, week: Boolean, requireCurrent: Boolean = false): List<LeaderboardEntry> {
        val key = "$KEY_LB_CACHE_PREFIX${groupId}_${if (week) "7d" else "1d"}"
        val state = prefs(context)
        if (requireCurrent && state.getString("$key.until", null) != LocalDate.now().toString()) return emptyList()
        val raw = state.getString(key, null) ?: return emptyList()
        return parseLeaderboardJson(raw)
    }

    fun cachedMemberDetails(context: Context, groupId: String, memberUserId: String, week: Boolean): List<MemberDailyRow> {
        val key = "$KEY_MEMBER_CACHE_PREFIX${groupId}_${memberUserId}_${if (week) "7d" else "1d"}"
        val raw = prefs(context).getString(key, null) ?: return emptyList()
        return parseMemberDailyJson(raw)
    }

    fun hasJoinedGroups(context: Context): Boolean =
        hasSession(context) && cachedGroups(context).isNotEmpty()

    fun isSafeSupabaseUrl(url: String): Boolean =
        url.startsWith("https://") && url.length > 12

    fun normalizeInviteCode(raw: String): String =
        raw.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(6)

    fun normalizeDisplayName(raw: String): String? =
        raw.trim().replace(Regex("\\s+"), " ").take(24).takeIf { it.isNotEmpty() }

    fun ensureSignedIn(context: Context, name: String = displayName(context)): SyncOutcome<String> {
        if (!isConfigured(context)) return SyncOutcome.Err("Supabase URL and key are not configured yet.")
        val cleanName = normalizeDisplayName(name) ?: "Player"
        setLocalDisplayName(context, cleanName)
        val p = prefs(context)
        val token = p.getString(KEY_ACCESS_TOKEN, null)
        val uid = p.getString(KEY_USER_ID, null)
        val expiresAt = p.getLong(KEY_EXPIRES_AT, 0L)
        if (!token.isNullOrBlank() && !uid.isNullOrBlank()) {
            if (System.currentTimeMillis() + 60_000L < expiresAt) {
                return SyncOutcome.Ok(token)
            }
            val refreshed = refreshSession(context)
            if (refreshed is SyncOutcome.Ok) return refreshed
        }
        val body = JSONObject().put("data", JSONObject().put("display_name", cleanName)).toString()
        val resp = request(context, "POST", "/auth/v1/signup", body, bearer = null)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val parsed = saveAuthResponse(context, resp.value, cleanName)
                    ?: return SyncOutcome.Err("Could not read Supabase auth response.")
                upsertProfile(context, parsed.first, parsed.second, cleanName)
                SyncOutcome.Ok(parsed.first)
            }
        }
    }

    fun updateProfileName(context: Context, name: String): SyncOutcome<String> {
        val clean = normalizeDisplayName(name) ?: return SyncOutcome.Err("Enter a valid name.")
        return when (val auth = ensureSignedIn(context, clean)) {
            is SyncOutcome.Err -> auth
            is SyncOutcome.Ok -> {
                val uid = userId(context) ?: return SyncOutcome.Err("Missing user session.")
                setLocalDisplayName(context, clean)
                when (val res = upsertProfile(context, auth.value, uid, clean)) {
                    is SyncOutcome.Err -> res
                    is SyncOutcome.Ok -> SyncOutcome.Ok(clean)
                }
            }
        }
    }

    fun createGroup(
        context: Context,
        groupName: String,
        memberName: String,
        trackedApps: Set<TrackedApp> = DEFAULT_TRACKED_APPS,
        defaultMetric: GroupMetric = GroupMetric.ITEMS
    ): SyncOutcome<UserGroup> {
        val cleanGroup = groupName.trim().replace(Regex("\\s+"), " ").take(32)
        if (cleanGroup.isEmpty()) return SyncOutcome.Err("Enter a group name.")
        val apps = trackedApps.ifEmpty { DEFAULT_TRACKED_APPS }
        val auth = ensureSignedIn(context, memberName)
        if (auth is SyncOutcome.Err) return auth

        val appsArray = JSONArray().apply { apps.forEach { put(it.name) } }
        val fullBody = JSONObject()
            .put("p_name", cleanGroup)
            .put("p_tracked_apps", appsArray)
            .put("p_default_metric", defaultMetric.name)
            .toString()

        var resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/create_group", fullBody)
        if (resp is SyncOutcome.Err && isMissingSchemaItem(resp.message)) {
            val legacyBody = JSONObject().put("p_name", cleanGroup).toString()
            resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/create_group", legacyBody)
        }

        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val parsed = parseGroupsJson(resp.value).firstOrNull()
                    ?: return SyncOutcome.Err("Could not parse created group.")
                val resolved = parsed.copy(trackedApps = apps, defaultMetric = defaultMetric)
                saveLocalGroupPreferences(context, resolved.id, apps, defaultMetric)
                upsertCachedGroup(context, resolved)
                setSelectedGroupId(context, resolved.id)
                scheduleBackgroundSync(context, force = true)
                SyncOutcome.Ok(resolved)
            }
        }
    }

    fun joinGroup(context: Context, inviteCode: String, memberName: String): SyncOutcome<UserGroup> {
        val code = normalizeInviteCode(inviteCode)
        if (code.length != 6) return SyncOutcome.Err("Invite code must be 6 letters or digits.")
        val auth = ensureSignedIn(context, memberName)
        if (auth is SyncOutcome.Err) return auth
        val body = JSONObject().put("p_invite_code", code).toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/join_group", body)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val joined = parseGroupsJson(resp.value).firstOrNull()
                    ?: return SyncOutcome.Err("Could not parse group response.")
                val enriched = enrichWithLocalPreferences(context, listOf(joined)).first()
                upsertCachedGroup(context, enriched)
                setSelectedGroupId(context, enriched.id)
                scheduleBackgroundSync(context, force = true)
                SyncOutcome.Ok(enriched)
            }
        }
    }

    fun updateGroupSettings(
        context: Context,
        groupId: String,
        trackedApps: Set<TrackedApp>,
        defaultMetric: GroupMetric
    ): SyncOutcome<UserGroup> {
        val apps = trackedApps.ifEmpty { DEFAULT_TRACKED_APPS }
        val appsArray = JSONArray().apply { apps.forEach { put(it.name) } }
        val body = JSONObject()
            .put("p_group_id", groupId)
            .put("p_tracked_apps", appsArray)
            .put("p_default_metric", defaultMetric.name)
            .toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/update_group_settings", body)
        return when {
            resp is SyncOutcome.Err && isMissingSchemaItem(resp.message) -> {
                saveLocalGroupPreferences(context, groupId, apps, defaultMetric)
                val updated = cachedGroups(context).firstOrNull { it.id == groupId }
                    ?.copy(trackedApps = apps, defaultMetric = defaultMetric)
                    ?: UserGroup(groupId, "Group", "000000", apps, defaultMetric)
                upsertCachedGroup(context, updated)
                SyncOutcome.Ok(updated)
            }
            resp is SyncOutcome.Err -> resp
            resp is SyncOutcome.Ok -> {
                val updated = parseGroupsJson(resp.value).firstOrNull()
                    ?.copy(trackedApps = apps, defaultMetric = defaultMetric)
                    ?: return SyncOutcome.Err("Could not parse updated group.")
                saveLocalGroupPreferences(context, updated.id, apps, defaultMetric)
                upsertCachedGroup(context, updated)
                SyncOutcome.Ok(updated)
            }
            else -> SyncOutcome.Err("Unexpected error.")
        }
    }

    fun leaveGroup(context: Context, groupId: String): SyncOutcome<Unit> =
        removeGroup(context, groupId, "leave_group")

    fun deleteGroup(context: Context, groupId: String): SyncOutcome<Unit> =
        removeGroup(context, groupId, "delete_group")

    private fun removeGroup(context: Context, groupId: String, endpoint: String): SyncOutcome<Unit> {
        val body = JSONObject().put("p_group_id", groupId).toString()
        return when (val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/$endpoint", body)) {
            is SyncOutcome.Err -> if (endpoint == "delete_group" && isMissingSchemaItem(resp.message)) {
                SyncOutcome.Err("Group deletion requires the Groups database update.")
            } else resp
            is SyncOutcome.Ok -> {
                val remaining = cachedGroups(context).filterNot { it.id == groupId }
                saveGroupsCache(context, remaining)
                if (selectedGroupId(context) == groupId) {
                    setSelectedGroupId(context, remaining.firstOrNull()?.id)
                }
                val preferences = prefs(context)
                val editor = preferences.edit()
                    .remove("$KEY_GROUP_LOCAL_APPS$groupId")
                    .remove("$KEY_GROUP_LOCAL_METRIC$groupId")
                preferences.all.keys.filter { key ->
                    key.startsWith("$KEY_LB_CACHE_PREFIX${groupId}_") ||
                        key.startsWith("$KEY_MEMBER_CACHE_PREFIX${groupId}_")
                }.forEach { editor.remove(it) }
                editor.apply()
                SyncOutcome.Ok(Unit)
            }
        }
    }

    fun listGroups(context: Context): SyncOutcome<List<UserGroup>> {
        var usedLegacy = false
        var resp = authenticatedRequest(
            context,
            "GET",
            "/rest/v1/groups?select=id,name,invite_code,tracked_apps,default_metric,created_at&order=created_at.asc",
            null
        )
        if (resp is SyncOutcome.Err && isMissingSchemaItem(resp.message)) {
            usedLegacy = true
            resp = authenticatedRequest(
                context,
                "GET",
                "/rest/v1/groups?select=id,name,invite_code,created_at&order=created_at.asc",
                null
            )
        }
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val parsed = parseGroupsJson(resp.value)
                val groups = if (usedLegacy) enrichWithLocalPreferences(context, parsed) else parsed
                saveGroupsCache(context, groups)
                val current = selectedGroupId(context)
                if (current == null || groups.none { it.id == current }) {
                    setSelectedGroupId(context, groups.firstOrNull()?.id)
                }
                SyncOutcome.Ok(groups)
            }
        }
    }

    fun updatePermissionSharing(context: Context) {
        val appContext = context.applicationContext
        bgSyncPool.execute { syncTrackingPermissions(appContext) }
    }

    @Synchronized
    private fun syncTrackingPermissions(context: Context) {
        if (!isConfigured(context) || !hasSession(context)) return
        val settings = TrackingSettings(context)
        val state = prefs(context)
        val sharedBefore = state.getBoolean("permission_status_may_be_shared", false)
        val share = settings.shareTrackingPermissions && hasJoinedGroups(context)
        if (!share && !sharedBefore) return
        val missing = if (share) JSONArray().apply {
            if (!AppUsage(context).permitted()) put("usage_access")
            if (BuildConfig.FEED_TRACKING && !FeedServiceControl.isEnabled(context)) put("accessibility")
        } else JSONObject.NULL
        if (share) state.edit().putBoolean("permission_status_may_be_shared", true).apply()
        val result = authenticatedRequest(context, "POST", "/rest/v1/rpc/set_group_tracking_permissions",
            JSONObject().put("p_missing", missing).toString())
        if (result is SyncOutcome.Ok && !share) {
            state.edit().remove("permission_status_may_be_shared").apply()
        }
    }

    private fun groupMissingPermissions(context: Context, groupId: String): Map<String, List<String>> {
        val response = authenticatedRequest(context, "POST", "/rest/v1/rpc/get_group_tracking_permissions",
            JSONObject().put("p_group_id", groupId).toString())
        return if (response is SyncOutcome.Ok) parseMissingPermissions(response.value) else emptyMap()
    }

    fun parseMissingPermissions(raw: String): Map<String, List<String>> = try {
        val rows = JSONArray(raw)
        buildMap {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val user = row.optString("user_id").takeIf(String::isNotBlank) ?: continue
                val missing = row.optJSONArray("missing") ?: continue
                val permissions = (0 until missing.length()).mapNotNull { flag ->
                    when (missing.optString(flag)) {
                        "usage_access" -> "Usage access"
                        "accessibility" -> "Accessibility access"
                        else -> null
                    }
                }.distinct()
                if (permissions.isNotEmpty()) put(user, permissions)
            }
        }
    } catch (_: JSONException) {
        emptyMap()
    }

    fun syncRecentStats(context: Context, today: LocalDate = LocalDate.now()): SyncOutcome<Int> {
        if (!isConfigured(context)) return SyncOutcome.Err("Supabase URL and key are not configured yet.")
        val auth = ensureSignedIn(context)
        if (auth is SyncOutcome.Err) return auth
        val uid = userId(context) ?: return SyncOutcome.Err("Missing user session.")
        syncTrackingPermissions(context)
        val stats = StatsDatabase.get(context).dailyAppStats(today.minusDays(6), today)
        if (stats.isEmpty()) {
            prefs(context).edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis()).apply()
            return SyncOutcome.Ok(0)
        }
        fun buildPayload(includeLikes: Boolean): String {
            val payload = JSONArray()
            for (row in stats) {
                val obj = JSONObject()
                    .put("user_id", uid)
                    .put("day", row.day.toString())
                    .put("app", row.app.name)
                    .put("reels_seen", row.seen.coerceIn(0L, 20_000L))
                    .put("time_ms", row.milliseconds.coerceIn(0L, 86_400_000L))
                if (includeLikes) {
                    obj.put("likes_seen", row.likes.coerceIn(0L, 20_000L))
                }
                payload.put(obj)
            }
            return payload.toString()
        }

        var resp = authenticatedRequest(
            context,
            "POST",
            "/rest/v1/daily_stats?on_conflict=user_id,day,app",
            buildPayload(includeLikes = true),
            extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")
        )
        if (resp is SyncOutcome.Err && isMissingSchemaItem(resp.message)) {
            resp = authenticatedRequest(
                context,
                "POST",
                "/rest/v1/daily_stats?on_conflict=user_id,day,app",
                buildPayload(includeLikes = false),
                extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")
            )
        }
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                prefs(context).edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis()).apply()
                SyncOutcome.Ok(stats.size)
            }
        }
    }

    fun syncRecentStatsBestEffort(context: Context) {
        if (!isConfigured(context) || !hasJoinedGroups(context)) return
        syncRecentStats(context)
    }

    /** Schedules a throttled background sync when leaving a tracked app or resuming Groups. */
    fun scheduleBackgroundSync(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        if (!isConfigured(appContext) || !hasJoinedGroups(appContext)) return
        val age = System.currentTimeMillis() - lastSyncMs(appContext)
        val cooldown = if (force) 2_500L else 15_000L
        if (age in 0 until cooldown) return
        if (!bgSyncRunning.compareAndSet(false, true)) return
        bgSyncPool.execute {
            try {
                syncRecentStats(appContext)
            } catch (_: RuntimeException) {
            } finally {
                bgSyncRunning.set(false)
            }
        }
    }

    fun scheduleWidgetRefresh(context: Context) {
        val app = context.applicationContext
        if (!isConfigured(app) || !hasSession(app) || !widgetSyncQueued.compareAndSet(false, true)) return
        bgSyncPool.execute {
            widgetSyncQueued.set(false)
            val boards = TrackingWidgets.groupBoards(app)
            widgetBoardSync.keys.retainAll(boards)
            val now = android.os.SystemClock.elapsedRealtime()
            val today = LocalDate.now()
            boards.forEach { (group, week) ->
                val last = widgetBoardSync[group to week]
                if (last == null || now - last >= 60_000L) {
                    widgetBoardSync[group to week] = now
                    fetchLeaderboard(app, group, if (week) today.minusDays(6) else today,
                        today, week, includePermissions = false)
                }
            }
        }
    }

    /** Fast parallel load: overlaps stats upload/group list, then loads leaderboard & caches results. */
    fun refreshSnapshotFast(
        context: Context,
        preferredGroupId: String?,
        week: Boolean,
        syncStats: Boolean
    ): SyncOutcome<GroupSnapshot> {
        val appContext = context.applicationContext
        val auth = ensureSignedIn(appContext)
        if (auth is SyncOutcome.Err) return auth

        val shouldSync = syncStats && (System.currentTimeMillis() - lastSyncMs(appContext) > 4_000L || !hasJoinedGroups(appContext))
        val syncFuture = if (shouldSync) fastPool.submit<SyncOutcome<Int>> { syncRecentStats(appContext) } else null
        val groupsFuture = fastPool.submit<SyncOutcome<List<UserGroup>>> { listGroups(appContext) }

        val syncResult: SyncOutcome<Int>?
        val listed: SyncOutcome<List<UserGroup>>
        try {
            syncResult = syncFuture?.get()
            listed = groupsFuture.get()
        } catch (_: InterruptedException) {
            // Closing the activity interrupts its refresh worker.
            syncFuture?.cancel(true)
            groupsFuture.cancel(true)
            Thread.currentThread().interrupt()
            return SyncOutcome.Err("Group refresh was cancelled.")
        } catch (_: ExecutionException) {
            syncFuture?.cancel(true)
            groupsFuture.cancel(true)
            return SyncOutcome.Err("Could not load group data.")
        }
        if (listed is SyncOutcome.Err) return listed

        val fetchedGroups = (listed as SyncOutcome.Ok).value
        val selected = fetchedGroups.firstOrNull { it.id == preferredGroupId }
            ?: fetchedGroups.firstOrNull { it.id == selectedGroupId(appContext) }
            ?: fetchedGroups.firstOrNull()
        val today = LocalDate.now()
        val from = if (week) today.minusDays(6) else today
        val board = if (selected != null) {
            fetchLeaderboard(appContext, selected.id, from, today, week)
        } else {
            SyncOutcome.Ok(emptyList())
        }
        return when (board) {
            is SyncOutcome.Err -> board
            is SyncOutcome.Ok -> SyncOutcome.Ok(
                GroupSnapshot(
                    groups = fetchedGroups,
                    selectedGroup = selected,
                    entries = board.value,
                    syncedNow = syncResult is SyncOutcome.Ok,
                    syncError = (syncResult as? SyncOutcome.Err)?.message
                )
            )
        }
    }

    fun fetchLeaderboard(
        context: Context,
        groupId: String,
        from: LocalDate,
        until: LocalDate,
        week: Boolean = from != until,
        includePermissions: Boolean = true
    ): SyncOutcome<List<LeaderboardEntry>> {
        val body = JSONObject()
            .put("p_group_id", groupId)
            .put("p_from", from.toString())
            .put("p_until", until.toString())
            .toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/get_group_leaderboard", body)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val cacheKey = "${KEY_LB_CACHE_PREFIX}${groupId}_${if (week) "7d" else "1d"}"
                prefs(context).edit().putString(cacheKey, resp.value).putString("$cacheKey.until", until.toString()).apply()
                TrackingWidgets.refresh(context)
                val board = parseLeaderboardJson(resp.value)
                val permissions = if (includePermissions && board.isNotEmpty()) groupMissingPermissions(context, groupId) else emptyMap()
                SyncOutcome.Ok(board.map { entry ->
                    entry.copy(missingPermissions = permissions[entry.userId].orEmpty())
                })
            }
        }
    }

    fun fetchMemberDetails(
        context: Context,
        groupId: String,
        memberUserId: String,
        from: LocalDate,
        until: LocalDate,
        week: Boolean = true
    ): SyncOutcome<List<MemberDailyRow>> {
        val body = JSONObject()
            .put("p_group_id", groupId)
            .put("p_user_id", memberUserId)
            .put("p_from", from.toString())
            .put("p_until", until.toString())
            .toString()
        var resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/get_group_member_details", body)
        if (resp is SyncOutcome.Err && isMissingSchemaItem(resp.message)) {
            resp = authenticatedRequest(
                context,
                "GET",
                "/rest/v1/daily_stats?user_id=eq.$memberUserId&day=gte.$from&day=lte.$until&select=day,app,reels_seen,time_ms,updated_at&order=day.asc",
                null
            )
        }
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                prefs(context).edit()
                    .putString("$KEY_MEMBER_CACHE_PREFIX${groupId}_${memberUserId}_${if (week) "7d" else "1d"}", resp.value)
                    .apply()
                SyncOutcome.Ok(parseMemberDailyJson(resp.value))
            }
        }
    }

    fun parseGroupsJson(raw: String): List<UserGroup> = try {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name")
                val code = obj.optString("invite_code")
                if (id.isNotBlank() && name.isNotBlank() && code.isNotBlank()) {
                    val apps = parseTrackedApps(obj.optJSONArray("tracked_apps"))
                    val metric = GroupMetric.fromRaw(obj.optString("default_metric"))
                    add(UserGroup(id, name, code, apps, metric, obj.optString("created_at")))
                }
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun parseLeaderboardJson(raw: String): List<LeaderboardEntry> = try {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val userId = obj.optString("user_id")
                if (userId.isBlank()) continue
                val ig = obj.optLong("ig_reels_seen", 0L)
                val yt = obj.optLong("yt_shorts_seen", 0L)
                val fb = obj.optLong("fb_reels_seen", 0L)
                val x = obj.optLong("x_scrolls_seen", 0L)
                val reddit = obj.optLong("reddit_scrolls_seen", 0L)
                val videos = obj.optLong("total_videos_seen", ig + yt)
                val feed = obj.optLong("total_feed_seen", videos + fb + x + reddit)
                val groupItems = obj.optLong("group_items_seen", feed)
                val totalLikes = obj.optLong("total_likes_seen", 0L)
                val groupLikes = obj.optLong("group_likes_seen", totalLikes)
                val igMs = obj.optLong("ig_time_ms", 0L)
                val ytMs = obj.optLong("yt_time_ms", 0L)
                val fbMs = obj.optLong("fb_time_ms", 0L)
                val xMs = obj.optLong("x_time_ms", 0L)
                val redditMs = obj.optLong("reddit_time_ms", 0L)
                val videoMs = obj.optLong("total_time_ms", igMs + ytMs)
                val allMs = obj.optLong("all_apps_time_ms", videoMs + fbMs + xMs + redditMs)
                val groupMs = obj.optLong("group_time_ms", allMs)
                add(
                    LeaderboardEntry(
                        userId = userId,
                        displayName = obj.optString("display_name", "Member"),
                        role = obj.optString("role", "member"),
                        igReelsSeen = ig,
                        ytShortsSeen = yt,
                        fbReelsSeen = fb,
                        xScrollsSeen = x,
                        redditScrollsSeen = reddit,
                        totalVideosSeen = videos,
                        totalFeedSeen = feed,
                        groupItemsSeen = groupItems,
                        totalLikesSeen = totalLikes,
                        groupLikesSeen = groupLikes,
                        igTimeMs = igMs,
                        ytTimeMs = ytMs,
                        fbTimeMs = fbMs,
                        xTimeMs = xMs,
                        redditTimeMs = redditMs,
                        totalTimeMs = videoMs,
                        allAppsTimeMs = allMs,
                        groupTimeMs = groupMs,
                        lastSyncedAt = obj.optString("last_synced_at").takeIf(String::isNotBlank)
                    )
                )
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    fun parseMemberDailyJson(raw: String): List<MemberDailyRow> = try {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val dayText = obj.optString("day")
                val appText = obj.optString("app")
                val day = try {
                    LocalDate.parse(dayText)
                } catch (_: RuntimeException) {
                    continue
                }
                val app = TrackedApp.entries.firstOrNull { it.name == appText } ?: continue
                add(
                    MemberDailyRow(
                        day = day,
                        app = app,
                        seen = obj.optLong("reels_seen", 0L),
                        likes = obj.optLong("likes_seen", 0L),
                        timeMs = obj.optLong("time_ms", 0L),
                        updatedAt = obj.optString("updated_at").takeIf(String::isNotBlank)
                    )
                )
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    private fun parseTrackedApps(array: JSONArray?): Set<TrackedApp> {
        if (array == null || array.length() == 0) return DEFAULT_TRACKED_APPS
        val parsed = linkedSetOf<TrackedApp>()
        for (i in 0 until array.length()) {
            val raw = array.optString(i)
            TrackedApp.entries.firstOrNull { it.name == raw }?.let(parsed::add)
        }
        return parsed.ifEmpty { DEFAULT_TRACKED_APPS }
    }

    private fun saveLocalGroupPreferences(
        context: Context,
        groupId: String,
        apps: Set<TrackedApp>,
        metric: GroupMetric
    ) {
        val rawApps = apps.joinToString(",") { it.name }
        prefs(context).edit()
            .putString("$KEY_GROUP_LOCAL_APPS$groupId", rawApps)
            .putString("$KEY_GROUP_LOCAL_METRIC$groupId", metric.name)
            .apply()
    }

    private fun enrichWithLocalPreferences(context: Context, list: List<UserGroup>): List<UserGroup> {
        val p = prefs(context)
        return list.map { group ->
            val rawApps = p.getString("$KEY_GROUP_LOCAL_APPS${group.id}", null)
            val rawMetric = p.getString("$KEY_GROUP_LOCAL_METRIC${group.id}", null)
            if (rawApps.isNullOrBlank() && rawMetric.isNullOrBlank()) {
                group
            } else {
                val apps = rawApps?.split(',')
                    ?.mapNotNull { token -> TrackedApp.entries.firstOrNull { it.name == token } }
                    ?.toSet()
                    ?.takeIf { it.isNotEmpty() }
                    ?: group.trackedApps
                val metric = rawMetric?.let(GroupMetric::fromRaw) ?: group.defaultMetric
                group.copy(trackedApps = apps, defaultMetric = metric)
            }
        }
    }

    private fun saveGroupsCache(context: Context, groups: List<UserGroup>) {
        val arr = JSONArray()
        groups.forEach { g ->
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("name", g.name)
                    .put("invite_code", g.inviteCode)
                    .put("tracked_apps", JSONArray().apply { g.trackedApps.forEach { put(it.name) } })
                    .put("default_metric", g.defaultMetric.name)
                    .put("created_at", g.createdAt)
            )
        }
        prefs(context).edit().putString(KEY_GROUPS_CACHE, arr.toString()).apply()
    }

    private fun upsertCachedGroup(context: Context, group: UserGroup) {
        val existing = cachedGroups(context).filterNot { it.id == group.id }
        saveGroupsCache(context, existing + group)
    }

    private fun isMissingSchemaItem(message: String): Boolean {
        val m = message.lowercase()
        return "does not exist" in m || "could not find" in m || "schema cache" in m || "404" in m || "function public." in m
    }

    private fun upsertProfile(context: Context, token: String, uid: String, name: String): SyncOutcome<String> {
        val body = JSONObject().put("id", uid).put("display_name", name).toString()
        return request(
            context,
            "POST",
            "/rest/v1/profiles?on_conflict=id",
            body,
            bearer = token,
            extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")
        )
    }

    private fun refreshSession(context: Context): SyncOutcome<String> {
        val refresh = prefs(context).getString(KEY_REFRESH_TOKEN, null)
            ?: return SyncOutcome.Err("Session expired.")
        val body = JSONObject().put("refresh_token", refresh).toString()
        val resp = request(context, "POST", "/auth/v1/token?grant_type=refresh_token", body, bearer = null)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val parsed = saveAuthResponse(context, resp.value, displayName(context))
                    ?: return SyncOutcome.Err("Could not refresh session.")
                SyncOutcome.Ok(parsed.first)
            }
        }
    }

    private fun saveAuthResponse(context: Context, raw: String, fallbackName: String): Pair<String, String>? {
        val obj = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return null
        }
        val token = obj.optString("access_token").takeIf(String::isNotBlank) ?: return null
        val refresh = obj.optString("refresh_token").takeIf(String::isNotBlank)
        val expiresIn = obj.optLong("expires_in", 3600L)
        val uid = obj.optJSONObject("user")?.optString("id")?.takeIf(String::isNotBlank) ?: return null
        prefs(context).edit().apply {
            putString(KEY_ACCESS_TOKEN, token)
            if (refresh != null) putString(KEY_REFRESH_TOKEN, refresh)
            putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + expiresIn * 1000L)
            putString(KEY_USER_ID, uid)
            putString(KEY_DISPLAY_NAME, fallbackName)
        }.apply()
        return token to uid
    }

    private fun authenticatedRequest(
        context: Context,
        method: String,
        path: String,
        body: String?,
        extraHeaders: Map<String, String> = emptyMap()
    ): SyncOutcome<String> {
        val auth = ensureSignedIn(context)
        if (auth is SyncOutcome.Err) return auth
        val first = request(context, method, path, body, bearer = (auth as SyncOutcome.Ok).value, extraHeaders = extraHeaders)
        if (first is SyncOutcome.Err && first.message == "UNAUTHORIZED") {
            val refreshed = refreshSession(context)
            if (refreshed is SyncOutcome.Ok) {
                return request(context, method, path, body, bearer = refreshed.value, extraHeaders = extraHeaders)
            }
        }
        return first
    }

    private fun request(
        context: Context,
        method: String,
        path: String,
        body: String?,
        bearer: String?,
        extraHeaders: Map<String, String> = emptyMap()
    ): SyncOutcome<String> {
        val baseUrl = supabaseUrl(context)
        val apiKey = supabaseAnonKey(context)
        if (!isSafeSupabaseUrl(baseUrl) || apiKey.isBlank()) {
            return SyncOutcome.Err("Supabase URL and key are not configured yet.")
        }
        val conn = (URL("$baseUrl$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("apikey", apiKey)
            setRequestProperty("Accept", "application/json")
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
            for ((k, v) in extraHeaders) setRequestProperty(k, v)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            when {
                code in 200..299 -> SyncOutcome.Ok(text)
                code == 401 -> SyncOutcome.Err("UNAUTHORIZED")
                else -> SyncOutcome.Err(extractError(text, code))
            }
        } catch (io: IOException) {
            SyncOutcome.Err(io.message ?: "Network error while contacting Supabase.")
        } finally {
            conn.disconnect()
        }
    }

    private fun extractError(raw: String, code: Int): String {
        val parsed = try {
            val obj = JSONObject(raw)
            obj.optString("message").takeIf(String::isNotBlank)
                ?: obj.optString("error_description").takeIf(String::isNotBlank)
                ?: obj.optString("msg").takeIf(String::isNotBlank)
                ?: obj.optString("hint").takeIf(String::isNotBlank)
        } catch (_: JSONException) {
            null
        }
        return parsed ?: "Request failed ($code)."
    }
}
