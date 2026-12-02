package com.reniyas.justonemore

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

internal data class UserGroup(
    val id: String,
    val name: String,
    val inviteCode: String,
    val createdAt: String = ""
)

internal data class LeaderboardEntry(
    val userId: String,
    val displayName: String,
    val role: String,
    val igReelsSeen: Long,
    val ytShortsSeen: Long,
    val xScrollsSeen: Long,
    val redditScrollsSeen: Long,
    val totalVideosSeen: Long,
    val totalFeedSeen: Long,
    val igTimeMs: Long,
    val ytTimeMs: Long,
    val totalTimeMs: Long,
    val allAppsTimeMs: Long,
    val lastSyncedAt: String?
)

internal sealed class SyncOutcome<out T> {
    data class Ok<T>(val value: T) : SyncOutcome<T>()
    data class Err(val message: String) : SyncOutcome<Nothing>()
}

internal object GroupSync {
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
        parseGroupsJson(prefs(context).getString(KEY_GROUPS_CACHE, "[]").orEmpty())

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

    fun createGroup(context: Context, groupName: String, memberName: String): SyncOutcome<UserGroup> {
        val cleanGroup = groupName.trim().replace(Regex("\\s+"), " ").take(32)
        if (cleanGroup.isEmpty()) return SyncOutcome.Err("Enter a group name.")
        val auth = ensureSignedIn(context, memberName)
        if (auth is SyncOutcome.Err) return auth
        val body = JSONObject().put("p_name", cleanGroup).toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/create_group", body)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val created = parseGroupsJson(resp.value).firstOrNull()
                    ?: return SyncOutcome.Err("Could not parse created group.")
                setSelectedGroupId(context, created.id)
                listGroups(context)
                syncRecentStats(context)
                SyncOutcome.Ok(created)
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
                setSelectedGroupId(context, joined.id)
                listGroups(context)
                syncRecentStats(context)
                SyncOutcome.Ok(joined)
            }
        }
    }

    fun leaveGroup(context: Context, groupId: String): SyncOutcome<Unit> {
        val body = JSONObject().put("p_group_id", groupId).toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/leave_group", body)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                if (selectedGroupId(context) == groupId) setSelectedGroupId(context, null)
                listGroups(context)
                SyncOutcome.Ok(Unit)
            }
        }
    }

    fun listGroups(context: Context): SyncOutcome<List<UserGroup>> {
        val resp = authenticatedRequest(
            context,
            "GET",
            "/rest/v1/groups?select=id,name,invite_code,created_at&order=created_at.asc",
            null
        )
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> {
                val groups = parseGroupsJson(resp.value)
                prefs(context).edit().putString(KEY_GROUPS_CACHE, resp.value).apply()
                val current = selectedGroupId(context)
                if (current == null || groups.none { it.id == current }) {
                    setSelectedGroupId(context, groups.firstOrNull()?.id)
                }
                SyncOutcome.Ok(groups)
            }
        }
    }

    fun syncRecentStats(context: Context, today: LocalDate = LocalDate.now()): SyncOutcome<Int> {
        if (!isConfigured(context)) return SyncOutcome.Err("Supabase URL and key are not configured yet.")
        val auth = ensureSignedIn(context)
        if (auth is SyncOutcome.Err) return auth
        val uid = userId(context) ?: return SyncOutcome.Err("Missing user session.")
        val stats = StatsDatabase.get(context).dailyAppStats(today.minusDays(6), today)
        if (stats.isEmpty()) {
            prefs(context).edit().putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis()).apply()
            return SyncOutcome.Ok(0)
        }
        val payload = JSONArray()
        for (row in stats) {
            payload.put(
                JSONObject()
                    .put("user_id", uid)
                    .put("day", row.day.toString())
                    .put("app", row.app.name)
                    .put("reels_seen", row.seen.coerceIn(0L, 20_000L))
                    .put("time_ms", row.milliseconds.coerceIn(0L, 86_400_000L))
            )
        }
        val resp = authenticatedRequest(
            context,
            "POST",
            "/rest/v1/daily_stats?on_conflict=user_id,day,app",
            payload.toString(),
            extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")
        )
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

    fun fetchLeaderboard(
        context: Context,
        groupId: String,
        from: LocalDate,
        until: LocalDate
    ): SyncOutcome<List<LeaderboardEntry>> {
        val body = JSONObject()
            .put("p_group_id", groupId)
            .put("p_from", from.toString())
            .put("p_until", until.toString())
            .toString()
        val resp = authenticatedRequest(context, "POST", "/rest/v1/rpc/get_group_leaderboard", body)
        return when (resp) {
            is SyncOutcome.Err -> resp
            is SyncOutcome.Ok -> SyncOutcome.Ok(parseLeaderboardJson(resp.value))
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
                    add(UserGroup(id, name, code, obj.optString("created_at")))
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
                val x = obj.optLong("x_scrolls_seen", 0L)
                val reddit = obj.optLong("reddit_scrolls_seen", 0L)
                val videos = obj.optLong("total_videos_seen", ig + yt)
                val feed = obj.optLong("total_feed_seen", videos + x + reddit)
                val igMs = obj.optLong("ig_time_ms", 0L)
                val ytMs = obj.optLong("yt_time_ms", 0L)
                val videoMs = obj.optLong("total_time_ms", igMs + ytMs)
                val allMs = obj.optLong("all_apps_time_ms", videoMs)
                add(
                    LeaderboardEntry(
                        userId = userId,
                        displayName = obj.optString("display_name", "Member"),
                        role = obj.optString("role", "member"),
                        igReelsSeen = ig,
                        ytShortsSeen = yt,
                        xScrollsSeen = x,
                        redditScrollsSeen = reddit,
                        totalVideosSeen = videos,
                        totalFeedSeen = feed,
                        igTimeMs = igMs,
                        ytTimeMs = ytMs,
                        totalTimeMs = videoMs,
                        allAppsTimeMs = allMs,
                        lastSyncedAt = obj.optString("last_synced_at").takeIf(String::isNotBlank)
                    )
                )
            }
        }
    } catch (_: JSONException) {
        emptyList()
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
