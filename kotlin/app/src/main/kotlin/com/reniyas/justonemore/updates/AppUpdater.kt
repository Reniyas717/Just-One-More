package com.reniyas.justonemore

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

internal data class ReleaseInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long
)

internal sealed class UpdateCheckResult {
    data class Available(val release: ReleaseInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

internal object AppUpdater {
    private const val RELEASES_API = "https://api.github.com/repos/Reniyas717/Just-One-More/releases/latest"
    private const val PREFS = "updates"
    private const val KEY_ETAG = "etag"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_TAG = "latest_tag"
    private const val KEY_NOTES = "latest_notes"
    private const val KEY_URL = "latest_url"
    private const val KEY_SHA = "latest_sha256"
    private const val KEY_SIZE = "latest_size"
    private const val KEY_DISMISSED_TAG = "dismissed_tag"
    private const val CHECK_COOLDOWN_MS = 5 * 60_000L
    private const val ACTION_INSTALL_STATUS = "com.reniyas.justonemore.ACTION_INSTALL_STATUS"

    @Volatile
    private var confirmListener: ((Intent) -> Unit)? = null
    @Volatile
    private var errorListener: ((String) -> Unit)? = null
    @Volatile
    private var pendingConfirmIntent: Intent? = null

    fun registerInstallListeners(onConfirm: (Intent) -> Unit, onError: (String) -> Unit) {
        confirmListener = onConfirm
        errorListener = onError
    }

    fun unregisterInstallListeners() {
        confirmListener = null
        errorListener = null
    }

    fun consumePendingConfirmIntent(): Intent? {
        val pending = pendingConfirmIntent
        pendingConfirmIntent = null
        return pending
    }

    internal fun onConfirmNeeded(intent: Intent) {
        val listener = confirmListener
        if (listener != null) listener(intent)
        else pendingConfirmIntent = intent
    }

    internal fun onInstallError(message: String) {
        errorListener?.invoke(message)
    }

    fun shouldAutoCheck(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val last = prefs(context).getLong(KEY_LAST_CHECK, 0L)
        return last == 0L || now - last >= CHECK_COOLDOWN_MS
    }

    fun cachedAvailable(context: Context, currentVersion: String = BuildConfig.VERSION_NAME): ReleaseInfo? {
        val p = prefs(context)
        val tag = p.getString(KEY_TAG, null)?.takeIf(String::isNotBlank) ?: return null
        val url = p.getString(KEY_URL, null)?.takeIf(::isSafeDownloadUrl) ?: return null
        val sha = p.getString(KEY_SHA, null)?.takeIf { SHA256_REGEX.matches(it) } ?: return null
        val version = normalizeVersion(tag)
        if (!isNewerVersion(version, currentVersion)) return null
        return ReleaseInfo(
            version = version,
            tag = tag,
            notes = p.getString(KEY_NOTES, "").orEmpty(),
            downloadUrl = url,
            sha256 = sha,
            sizeBytes = p.getLong(KEY_SIZE, -1L)
        )
    }

    fun isDismissed(context: Context, tag: String): Boolean =
        prefs(context).getString(KEY_DISMISSED_TAG, null) == tag

    fun dismiss(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_DISMISSED_TAG, tag).apply()
    }

    fun lastCheckedMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECK, 0L)

    fun checkLatest(
        context: Context,
        currentVersion: String = BuildConfig.VERSION_NAME,
        feedTracking: Boolean = BuildConfig.FEED_TRACKING
    ): UpdateCheckResult {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val etag = p.getString(KEY_ETAG, null)
        return try {
            val connection = openGet(RELEASES_API, etag)
            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_NOT_MODIFIED -> {
                        p.edit().putLong(KEY_LAST_CHECK, now).apply()
                        val cached = cachedAvailable(context, currentVersion)
                        if (cached != null) UpdateCheckResult.Available(cached) else UpdateCheckResult.UpToDate
                    }
                    HttpURLConnection.HTTP_OK -> {
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        val release = parseRelease(body, feedTracking)
                        val newEtag = connection.getHeaderField("ETag")
                        val editor = p.edit().putLong(KEY_LAST_CHECK, now)
                        if (!newEtag.isNullOrBlank()) editor.putString(KEY_ETAG, newEtag)
                        if (release == null) {
                            clearCachedRelease(editor).apply()
                            UpdateCheckResult.UpToDate
                        } else {
                            cacheRelease(editor, release).apply()
                            if (isNewerVersion(release.version, currentVersion)) {
                                UpdateCheckResult.Available(release)
                            } else {
                                UpdateCheckResult.UpToDate
                            }
                        }
                    }
                    HttpURLConnection.HTTP_NOT_FOUND ->
                        UpdateCheckResult.Error("No public releases available yet.")
                    HttpURLConnection.HTTP_FORBIDDEN ->
                        UpdateCheckResult.Error("GitHub rate limit reached. Try again later.")
                    else ->
                        UpdateCheckResult.Error("Update check failed (HTTP $code).")
                }
            } finally {
                connection.disconnect()
            }
        } catch (failure: IOException) {
            UpdateCheckResult.Error("Could not reach GitHub releases.")
        } catch (failure: JSONException) {
            UpdateCheckResult.Error("Invalid release metadata.")
        }
    }

    fun downloadAndInstall(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): String? {
        if (!isSafeDownloadUrl(release.downloadUrl) || !SHA256_REGEX.matches(release.sha256)) {
            return "Release metadata failed security verification."
        }
        val appContext = context.applicationContext
        val installer = appContext.packageManager.packageInstaller
        var session: PackageInstaller.Session? = null
        try {
            val connection = openFollowRedirects(release.downloadUrl)
            try {
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    return "Download failed (HTTP ${connection.responseCode})."
                }
                val contentLength = connection.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(appContext.packageName)
                    if (contentLength > 0L) setSize(contentLength)
                }
                val sessionId = installer.createSession(params)
                session = installer.openSession(sessionId)
                val digest = MessageDigest.getInstance("SHA-256")
                var totalRead = 0L
                var lastReportMs = 0L
                connection.inputStream.use { input ->
                    session.openWrite("base.apk", 0L, if (contentLength > 0L) contentLength else -1L).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            totalRead += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L || (contentLength > 0L && totalRead >= contentLength)) {
                                lastReportMs = now
                                onProgress(totalRead, contentLength)
                            }
                        }
                        session.fsync(output)
                    }
                }
                val actualSha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
                if (!actualSha256.equals(release.sha256, ignoreCase = true)) {
                    session.abandon()
                    session = null
                    return "Downloaded APK failed SHA-256 verification."
                }
                val statusIntent = Intent(appContext, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
                val pending = PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    statusIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(pending.intentSender)
                session.close()
                session = null
                return null
            } finally {
                connection.disconnect()
            }
        } catch (failure: IOException) {
            session?.abandon()
            return "Download interrupted. Check your connection and try again."
        } catch (failure: SecurityException) {
            session?.abandon()
            return "Install permission is required to update."
        } catch (failure: IllegalStateException) {
            session?.abandon()
            return "Could not prepare the update installer."
        }
    }

    fun parseRelease(json: String, feedTracking: Boolean): ReleaseInfo? {
        val root = JSONObject(json)
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val tag = root.optString("tag_name").trim()
        val version = normalizeVersion(tag)
        if (version.isEmpty()) return null
        val body = root.optString("body", "")
        val assetName = if (feedTracking) "just-one-more-full.apk" else "just-one-more.apk"
        val assets = root.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") != assetName) continue
            val url = asset.optString("browser_download_url").trim()
            if (!isSafeDownloadUrl(url)) return null
            val digest = asset.optString("digest", "").removePrefix("sha256:").lowercase(Locale.ROOT).trim()
            val sha256 = digest.takeIf { SHA256_REGEX.matches(it) } ?: extractBodySha256(body, assetName) ?: return null
            val size = asset.optLong("size", -1L)
            return ReleaseInfo(
                version = version,
                tag = tag,
                notes = cleanNotes(body),
                downloadUrl = url,
                sha256 = sha256,
                sizeBytes = size
            )
        }
        return null
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        val remoteParts = versionParts(remote) ?: return false
        val currentParts = versionParts(current) ?: return false
        val count = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until count) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    fun isSafeDownloadUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.startsWith("https://github.com/reniyas717/just-one-more/releases/download/") ||
            lower.startsWith("https://objects.githubusercontent.com/")
    }

    private fun normalizeVersion(tag: String): String =
        tag.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+').trim()

    private fun versionParts(version: String): List<Int>? {
        val clean = normalizeVersion(version)
        if (clean.isEmpty()) return null
        val parts = clean.split('.')
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        return numbers.takeIf { it.isNotEmpty() }
    }

    private fun extractBodySha256(body: String, assetName: String): String? {
        val matches = SHA256_REGEX_FIND.findAll(body).map { it.value.lowercase(Locale.ROOT) }.toList()
        if (matches.size == 1) return matches.first()
        val named = Regex("(?i)${Regex.escape(assetName)}[^0-9a-f]{0,40}([0-9a-f]{64})").find(body)
        return named?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
    }

    private fun cleanNotes(body: String): String =
        body.substringBefore("### APK SHA-256").substringBefore("### Install").trim()

    private fun openGet(urlString: String, etag: String?): HttpURLConnection =
        (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "JustOneMore/${BuildConfig.VERSION_NAME}")
            if (!etag.isNullOrBlank()) setRequestProperty("If-None-Match", etag)
        }

    private fun openFollowRedirects(urlString: String): HttpURLConnection {
        var current = urlString
        repeat(5) {
            if (!current.startsWith("https://", ignoreCase = true)) {
                throw IOException("Blocked non-HTTPS redirect")
            }
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "JustOneMore/${BuildConfig.VERSION_NAME}")
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                connection.disconnect()
                if (location.isEmpty()) throw IOException("Empty redirect location")
                current = URL(URL(current), location).toString()
            } else {
                return connection
            }
        }
        throw IOException("Too many redirects")
    }

    private fun cacheRelease(editor: android.content.SharedPreferences.Editor, release: ReleaseInfo) = editor
        .putString(KEY_TAG, release.tag)
        .putString(KEY_NOTES, release.notes)
        .putString(KEY_URL, release.downloadUrl)
        .putString(KEY_SHA, release.sha256)
        .putLong(KEY_SIZE, release.sizeBytes)

    private fun clearCachedRelease(editor: android.content.SharedPreferences.Editor) = editor
        .remove(KEY_TAG).remove(KEY_NOTES).remove(KEY_URL).remove(KEY_SHA).remove(KEY_SIZE)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    private val SHA256_REGEX_FIND = Regex("\\b[0-9a-fA-F]{64}\\b")
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) AppUpdater.onConfirmNeeded(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                AppUpdater.onInstallError("Update cancelled.")
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                AppUpdater.onInstallError(
                    if (detail.isNotBlank()) "Update failed: $detail" else "Could not install update."
                )
            }
        }
    }
}
