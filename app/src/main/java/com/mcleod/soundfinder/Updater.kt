package com.mcleod.soundfinder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app updates from GitHub Releases. The ONLY network code in SoundFinder.
 *
 * It goes online only when the user taps "Check for updates" or "Download and install",
 * and only to GitHub:
 *  1. Check: GET api.github.com/repos/<REPO>/releases/latest and compare its tag (e.g. "v1.6.9")
 *     with the installed versionName.
 *  2. Download: fetch the release's .apk (GitHub serves it from its own download hosts) into the
 *     app's private cache, then verify its SHA-256 matches the digest GitHub publishes for that
 *     asset. A mismatch is discarded.
 *  3. Install: hand the file to Android's PackageInstaller, which shows its own confirmation.
 *     Android only accepts the update if it is signed with the same key as the installed app,
 *     so a tampered or impostor APK cannot replace SoundFinder.
 *
 * Nothing about the user or the microphone is sent; the requests carry only what any browser
 * request does (IP address, a User-Agent of "SoundFinder-updater").
 */
object Updater {
    private const val TAG = "Updater"
    const val REPO = "pmcleod23/SoundFinder"
    const val REPO_URL = "https://github.com/$REPO"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val APK_FILE = "update.apk"
    const val ACTION_INSTALL_STATUS = "com.mcleod.soundfinder.action.INSTALL_STATUS"

    data class Release(val version: String, val apkUrl: String, val sha256: String, val size: Long, val pageUrl: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val version: String) : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class NeedsPermission(val release: Release) : State
        data object Installing : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Asks GitHub for the latest release and compares it with [installed] (e.g. "1.6.8"). */
    suspend fun check(installed: String) {
        _state.value = State.Checking
        _state.value = try {
            val release = withContext(Dispatchers.IO) { fetchLatest() }
            if (isNewer(release.version, installed)) State.Available(release) else State.UpToDate(installed)
        } catch (e: Exception) {
            Log.w(TAG, "Update check failed", e)
            State.Failed("Couldn't reach GitHub. Check your connection and try again.")
        }
    }

    /** Downloads, verifies and installs [release]. Asks for "Install unknown apps" first if needed. */
    suspend fun downloadAndInstall(context: Context, release: Release) {
        val ctx = context.applicationContext
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            _state.value = State.NeedsPermission(release)
            return
        }
        try {
            val file = withContext(Dispatchers.IO) {
                download(ctx, release) { p -> _state.value = State.Downloading(release, p) }
            }
            _state.value = State.Installing
            withContext(Dispatchers.IO) { install(ctx, file) }
        } catch (e: SecurityException) {
            Log.w(TAG, "Verification failed", e)
            _state.value = State.Failed(e.message ?: "The download didn't match GitHub's checksum.")
        } catch (e: Exception) {
            Log.w(TAG, "Update failed", e)
            _state.value = State.Failed("Download failed. Check your connection and try again.")
        }
    }

    /** Opens Settings > Install unknown apps for SoundFinder. */
    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun reset() { _state.value = State.Idle }

    internal fun onInstallResult(status: Int, message: String?) {
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> State.Idle // normally the app restarts before this
            PackageInstaller.STATUS_FAILURE_ABORTED -> State.Failed("Install cancelled.")
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                State.Failed("Android refused the update (it isn't signed with this app's key).")
            else -> State.Failed("Install failed${message?.let { ": $it" } ?: "."}")
        }
    }

    // --- Pure helpers (unit-tested) --------------------------------------------------------

    /** True if [candidate] (e.g. "1.7" or "v1.6.10") is a higher version than [installed]. */
    fun isNewer(candidate: String, installed: String): Boolean {
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** Pulls the version, APK asset and its SHA-256 out of GitHub's "latest release" JSON. */
    fun parseRelease(json: String): Release {
        val o = JSONObject(json)
        val tag = o.getString("tag_name")
        val assets = o.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (!a.getString("name").endsWith(".apk", ignoreCase = true)) continue
            val digest = a.optString("digest", "")
            require(digest.startsWith("sha256:")) { "Release APK has no SHA-256 digest" }
            return Release(
                version = tag.removePrefix("v"),
                apkUrl = a.getString("browser_download_url"),
                sha256 = digest.removePrefix("sha256:").lowercase(),
                size = a.optLong("size", -1),
                pageUrl = o.optString("html_url", "$REPO_URL/releases/latest"),
            )
        }
        throw IllegalArgumentException("Latest release has no APK")
    }

    // --- Network / install ---------------------------------------------------------------

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true // GitHub redirects downloads to its own https hosts
            setRequestProperty("User-Agent", "SoundFinder-updater")
        }

    private fun fetchLatest(): Release {
        val c = open(LATEST_API)
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) throw IOException("GitHub returned ${c.responseCode}")
            return parseRelease(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun download(ctx: Context, r: Release, onProgress: (Float) -> Unit): File {
        require(r.apkUrl.startsWith("https://github.com/$REPO/")) { "Unexpected download location" }
        val out = File(ctx.cacheDir, APK_FILE)
        val digest = MessageDigest.getInstance("SHA-256")
        val c = open(r.apkUrl)
        try {
            if (c.responseCode != 200) throw IOException("Download returned ${c.responseCode}")
            val total = if (r.size > 0) r.size else c.contentLengthLong
            var done = 0L
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != r.sha256) {
            out.delete()
            throw SecurityException("The download didn't match GitHub's checksum, so it was deleted.")
        }
        return out
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val callback = PendingIntent.getBroadcast(
                ctx, id,
                Intent(ctx, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS),
                // Mutable: the installer adds the status extras. Explicit intent, so safe.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            session.commit(callback.intentSender)
        }
    }
}

/** Receives PackageInstaller results; shows Android's confirmation screen when it asks for one. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            return
        }
        Updater.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
