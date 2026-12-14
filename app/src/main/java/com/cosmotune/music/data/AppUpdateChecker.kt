package com.cosmotune.music.data

import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cosmotune.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import com.cosmotune.ReleaseHighlight
import com.cosmotune.ReleaseHighlights
import okhttp3.Request
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.io.File
import kotlin.concurrent.thread

/**
 * Cosmotune ships as a sideloaded APK off GitHub Releases rather than through
 * a store, so there's nothing to push an update notice on its own — this
 * polls the repo's "latest release" once per launch and compares its tag
 * against the running build.
 *
 * The update itself is also handled here: the release's `.apk` asset is
 * downloaded into the app's cache and handed to the system package installer,
 * so the whole round trip stays inside the app instead of bouncing out to a
 * browser.
 */
object AppUpdateChecker {

    data class UpdateInfo(
        val version: String,
        val releaseUrl: String,
        val apkUrl: String?,
        /** The release's own Markdown body: the full notes, which the update card links to rather than shows. */
        val notes: String?,
        /** What the update card shows of [notes]: their Highlights, or an older release's first lines ([ReleaseHighlights]). */
        val highlights: List<ReleaseHighlight> = ReleaseHighlights.of(notes),
        /** The size in bytes of the APK at [apkUrl], when the release says. */
        val apkSize: Long? = null,
        /** GitHub's `digest` for the APK ("sha256:..."): the download must hash to it before it installs. Null when the release gives none. */
        val apkDigest: String? = null,
    )

    /** The release the running build came from, for the "what's new" card on the first launch after an update. */
    data class WelcomeInfo(
        val version: String,
        val releaseUrl: String,
        val highlights: List<ReleaseHighlight>,
        /** The releases skipped since the version last run, newest first and short ([com.cosmotune.SkippedReleases]). */
        val earlier: List<com.cosmotune.ReleaseHighlightSet> = emptyList(),
    )

    private const val CACHE_SUBDIR = "updates"

    private const val LATEST_RELEASE_URL = com.cosmotune.CosmoConfig.LATEST_RELEASE_API

    /** The release published for one tag (`v1.0.21`): where the welcome card reads the running build's own notes. */
    private fun releaseForTagUrl(version: String) =
        "https://api.github.com/repos/${com.cosmotune.CosmoConfig.PROJECT_REPO}/releases/tags/v$version"

    /** The welcome card's own small store: whether the first launch after an update still owes the listener one. */
    private const val WELCOME_PREFS = "cosmotune_whats_new"
    private const val KEY_WELCOME_PENDING = "welcome_pending"

    /** The version name last run, so the welcome after a jump over releases can say what each of them brought. */
    private const val KEY_LAST_VERSION_NAME = "last_version_name"

    private val json = Json { ignoreUnknownKeys = true }

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available = _available.asStateFlow()

    /** Where this update's APK download currently stands, for the dialog's progress row. */
    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(val fraction: Float) : DownloadState
        data class Ready(val file: File) : DownloadState
        /** [file] has been handed over: [stage] is where the install stands, so the card never sits still after a tap. */
        data class Installing(val file: File, val stage: InstallStage) : DownloadState
        /** [file] is set when the download itself is fine, so another try installs it without downloading again. */
        data class Failed(val message: String, val file: File? = null) : DownloadState
    }

    /** The steps of an install the listener can see, each with the [line] the card shows. */
    enum class InstallStage(val line: String) {
        COPYING("Preparing the update"),
        CHECKING("Android is checking the update. Cosmotune closes when it is installed"),
        CONFIRM("Tap Update in Android's window"),
    }

    private val _welcome = MutableStateFlow<WelcomeInfo?>(null)

    /** The running build's "what's new", set once per update on its first launch (see [markUpdated]) until it is seen. */
    val welcome = _welcome.asStateFlow()

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download = _download.asStateFlow()

    /** Set from the UI thread when the user cancels; polled between network reads. */
    @Volatile
    private var downloadCancelled = false

    suspend fun check() = withContext(Dispatchers.IO) {
        lastAttemptMs = System.currentTimeMillis()
        runCatching {
            val request = Request.Builder().url(LATEST_RELEASE_URL).build()
            val body = Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            } ?: return@runCatching
            val release = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching
            val tag = release["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
            val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
            val apkUrl = apkAssetUrl(release)
            val notes = release["body"]?.jsonPrimitive?.contentOrNull
            val latest = tag.removePrefix("v")
            if (isNewer(latest, BuildConfig.VERSION_NAME)) {
                _available.value = UpdateInfo(latest, url, apkUrl, notes, apkSize = apkUrl?.let { assetSize(release, it) }, apkDigest = apkUrl?.let { assetDigest(release, it) })
            }
        }
    }

    /**
     * Called from the application's start when the installed versionCode has risen since the last launch (an update, never a
     * fresh install): the next [checkWelcome] owes the listener the new build's "what's new".
     */
    fun markUpdated(context: Context) {
        context.getSharedPreferences(WELCOME_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WELCOME_PENDING, true).apply()
    }

    /**
     * When an update is owed its welcome, reads the running build's own release and sets [welcome] to its highlights. The debt
     * stays until [welcomeSeen], so a launch without the network tries again next time; a build that has no release (a beta, a
     * local build) or whose notes give nothing to show settles it quietly.
     */
    suspend fun checkWelcome(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(WELCOME_PREFS, Context.MODE_PRIVATE)
        val version = BuildConfig.VERSION_NAME
        if (!prefs.getBoolean(KEY_WELCOME_PENDING, false)) {
            prefs.edit().putString(KEY_LAST_VERSION_NAME, version).apply()
            return@withContext
        }
        val since = prefs.getString(KEY_LAST_VERSION_NAME, null)?.takeIf { it != version }
        runCatching {
            val request = Request.Builder().url(releaseForTagUrl(version)).build()
            Http.client.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    prefs.edit().putBoolean(KEY_WELCOME_PENDING, false).apply()
                    return@runCatching
                }
                if (!response.isSuccessful) return@runCatching
                val release = json.parseToJsonElement(response.body?.string() ?: return@runCatching) as? JsonObject ?: return@runCatching
                val url = release["html_url"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
                val highlights = ReleaseHighlights.of(release["body"]?.jsonPrimitive?.contentOrNull)
                if (highlights.isEmpty()) prefs.edit().putBoolean(KEY_WELCOME_PENDING, false).apply()
                else _welcome.value = WelcomeInfo(version, url, highlights, earlier = since?.let { skippedSince(it, version) }.orEmpty())
            }
        }
        Unit
    }

    /** The releases between [since] and [version], from the recent releases' notes; nothing without the network. */
    private fun skippedSince(since: String, version: String): List<com.cosmotune.ReleaseHighlightSet> = runCatching {
        val request = Request.Builder().url("https://api.github.com/repos/${com.cosmotune.CosmoConfig.PROJECT_REPO}/releases?per_page=30").build()
        val body = Http.client.newCall(request).execute().use { response -> if (response.isSuccessful) response.body?.string() else null }
            ?: return@runCatching emptyList()
        val releases = json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }
            .filter { it["draft"]?.jsonPrimitive?.contentOrNull != "true" && it["prerelease"]?.jsonPrimitive?.contentOrNull != "true" }
            .mapNotNull { r -> r["tag_name"]?.jsonPrimitive?.contentOrNull?.let { it to r["body"]?.jsonPrimitive?.contentOrNull } }
        com.cosmotune.SkippedReleases.of(releases, since = since, current = version).filter { it.version != version }
    }.getOrDefault(emptyList())

    /** The welcome card was closed: it is not shown again for this build. */
    fun welcomeSeen(context: Context) {
        _welcome.value = null
        context.getSharedPreferences(WELCOME_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WELCOME_PENDING, false)
            .putString(KEY_LAST_VERSION_NAME, BuildConfig.VERSION_NAME).apply()
    }

    /** The size in bytes the release gives for the asset downloaded from [url]. */
    private fun assetSize(release: JsonObject, url: String): Long? = runCatching {
        release["assets"]?.jsonArray?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["browser_download_url"]?.jsonPrimitive?.contentOrNull == url }
            ?.get("size")?.jsonPrimitive?.longOrNull
    }.getOrNull()

    /** The `digest` GitHub gives for the asset downloaded from [url] ("sha256:" and 64 hex digits), when it gives one. */
    private fun assetDigest(release: JsonObject, url: String): String? = runCatching {
        release["assets"]?.jsonArray?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["browser_download_url"]?.jsonPrimitive?.contentOrNull == url }
            ?.get("digest")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    /**
     * Wipes any APK left over from a previous run. Called once at cold start
     * so a downloaded update is only ever "Install Now" for the session that
     * downloaded it — the next launch starts clean rather than trying to work
     * out whether a leftover file is still good.
     */
    suspend fun clearCache(context: Context) = withContext(Dispatchers.IO) {
        File(context.cacheDir, CACHE_SUBDIR).listFiles()?.forEach { it.delete() }
    }

    /**
     * A Cosmotune release carries four `.apk` files (one per CPU family and a
     * universal one), an older release may carry a single one. Take the direct
     * download URL of the one that fits this phone: [com.cosmotune.ApkPicker]
     * walks `Build.SUPPORTED_ABIS` in the phone's own order, then falls back to
     * the universal file, then to the first `.apk`. A release without any
     * (source-only draft, renamed asset) leaves [UpdateInfo.apkUrl] null and
     * the UI falls back to opening the releases page as before.
     */
    private fun apkAssetUrl(release: JsonObject): String? = runCatching {
        val apks = release["assets"]?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            ?.filter { asset ->
                asset["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true &&
                    asset["state"]?.jsonPrimitive?.contentOrNull == "uploaded"
            }
            ?.mapNotNull { asset ->
                val name = asset["name"]?.jsonPrimitive?.contentOrNull
                val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull
                if (name != null && url != null) name to url else null
            }
            .orEmpty()
        com.cosmotune.ApkPicker.choose(apks, Build.SUPPORTED_ABIS.toList(),
            target = if (BuildConfig.APPLICATION_ID.startsWith("com.cosmotune.tv")) com.cosmotune.ApkPicker.Target.TV else com.cosmotune.ApkPicker.Target.PHONE)
    }.getOrNull()

    /**
     * Streams the current update's APK into the app cache, reporting progress
     * through [download]. A finished file survives a cancelled dialog: until
     * the state is reset, "Install Now" comes straight back without a second
     * download.
     */
    suspend fun downloadApk(context: Context): Unit = withContext(Dispatchers.IO) {
        val info = _available.value ?: return@withContext
        val url = info.apkUrl ?: return@withContext
        downloadCancelled = false
        _download.value = DownloadState.Downloading(0f)

        runCatching {
            val dir = File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
            // Drop anything left over from an earlier attempt.
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "cosmotune-${info.version}.apk")

            val request = Request.Builder().url(url).build()
            Http.client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Download failed: HTTP ${response.code}" }
                val body = response.body ?: error("Empty download body")
                val total = body.contentLength().takeIf { it > 0 }

                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var readTotal = 0L
                        while (true) {
                            if (downloadCancelled) {
                                _download.value = DownloadState.Idle
                                return@withContext
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            readTotal += read
                            total?.let {
                                _download.value =
                                    DownloadState.Downloading((readTotal.toFloat() / it).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            // A file that does not hash to GitHub's digest is deleted and never offered for install.
            if (!com.cosmotune.UpdateDigest.matches(target, info.apkDigest)) {
                target.delete()
                _download.value = DownloadState.Failed(com.cosmotune.UpdateDigest.MISMATCH_MESSAGE)
                return@withContext
            }
            _download.value = DownloadState.Ready(target)
        }.onFailure { error ->
            _download.value = if (downloadCancelled) {
                DownloadState.Idle
            } else {
                DownloadState.Failed(error.message ?: "Download failed")
            }
        }
    }

    /** Stops an in-flight download; the next read loop sees this and bails. */
    fun cancelDownload() {
        downloadCancelled = true
    }

    /** Back to square one after a failure, so the dialog offers Download again. */
    fun resetDownload() {
        _download.value = DownloadState.Idle
    }

    /**
     * Sideloaded apps need the user's blessing per app ("install unknown apps"), so the user is sent to that one switch first and
     * taps Install again after.
     *
     * Hands the downloaded APK to Android through a [PackageInstaller] session. From Android 12 the session asks for no user action,
     * so once Cosmotune has installed itself this way, later updates go in without the "Install?" screen; the first one (and any
     * the system still wants confirmed) shows it through [UpdateInstallReceiver]. [download] follows it as [DownloadState.Installing];
     * a failure comes back as [DownloadState.Failed].
     */
    fun installApk(context: Context, file: File) {
        // Android may have cleared the cache since the download.
        if (!file.isFile) {
            resetDownload()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val app = context.applicationContext
        // The copy into the session is the APK's whole size: off the UI thread.
        if (!beginInstall()) return
        installing(file, InstallStage.COPYING)
        thread(name = "cosmotune-update-install") {
            var sessionId = -1
            runCatching {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    if (sessionRequiresNoUserAction(Build.VERSION.SDK_INT)) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val id = installer.createSession(params)
                sessionId = id
                installSession = id
                // An earlier try left waiting for an answer would keep its whole copy of the APK.
                installer.mySessions.forEach { if (it.sessionId != id) runCatching { installer.abandonSession(it.sessionId) } }
                installer.openSession(id).use { session ->
                    session.openWrite("cosmotune.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val status = PendingIntent.getBroadcast(
                        app, id,
                        Intent(app, UpdateInstallReceiver::class.java).setPackage(app.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    installing(file, InstallStage.CHECKING)
                    session.commit(status.intentSender)
                }
            }.onFailure {
                if (sessionId >= 0) runCatching { app.packageManager.packageInstaller.abandonSession(sessionId) }
                reportInstallFailure(NOT_INSTALLED)
            }
        }
    }

    /** Android 12 (API 31) is the first that lets an app update itself without the confirmation screen. */
    internal fun sessionRequiresNoUserAction(apiLevel: Int): Boolean = apiLevel >= 31

    /** The words for a finished session's [status], or null when it worked or is waiting for the person. */
    internal fun installStatusFailure(status: Int, message: String?): String? = when (status) {
        PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_PENDING_USER_ACTION -> null
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> BLOCKED
        // Android's own text is a code ("INSTALL_FAILED_..."): only the one that means Play Protect is worth telling apart.
        else -> if (message.orEmpty().contains("VERIFICATION_FAILURE")) BLOCKED else NOT_INSTALLED
    }

    private const val NOT_INSTALLED = "The update was not installed."
    private const val BLOCKED = "Play Protect or your phone's security settings stopped the update."

    /** The session the card is following, so the end of an older, abandoned one changes nothing. */
    @Volatile
    private var installSession = -1

    /** Whether a result for [sessionId] is about the install on screen; always so after the app was restarted. */
    internal fun followsInstall(sessionId: Int): Boolean = installSession == -1 || sessionId == installSession

    /** The APK of the install on screen, whatever its state. */
    private fun installFile(): File? = when (val state = _download.value) {
        is DownloadState.Ready -> state.file
        is DownloadState.Installing -> state.file
        is DownloadState.Failed -> state.file
        else -> null
    }

    internal fun installing(file: File, stage: InstallStage) {
        _download.value = DownloadState.Installing(file, stage)
    }

    /** Android wants an answer: [opened] says its window is up. Either way another tap on Install may ask again. */
    internal fun waitingForConfirmation(opened: Boolean) {
        endInstall()
        val file = installFile() ?: return
        _download.value = if (opened) DownloadState.Installing(file, InstallStage.CONFIRM) else DownloadState.Ready(file)
    }

    /** The person said no in Android's window: back to Install, which is no failure. */
    internal fun installCancelled() = waitingForConfirmation(opened = false)

    /** The install did not go through: the card shows why, with Try again, which keeps the download. */
    fun reportInstallFailure(message: String) {
        endInstall()
        _download.value = DownloadState.Failed(message, installFile())
    }

    /** When the last check was tried; a failed one counts (see [com.cosmotune.update.UpdateCheckSchedule]). */
    @Volatile
    internal var lastAttemptMs: Long? = null

    internal fun isCheckDue(nowMs: Long, trigger: com.cosmotune.update.UpdateTrigger): Boolean =
        com.cosmotune.update.UpdateCheckSchedule.shouldCheck(nowMs, lastAttemptMs, trigger)

    /** Whether a screen of the app is showing; [UpdateInstallReceiver] asks it before opening Android's "Install?" screen. */
    val foreground = ForegroundTracker()

    /**
     * Looks again when the app comes back to the front after every screen had gone (not at launch, which checks on its own, and not
     * when one screen opens another), when the schedule says so (at most once an hour). Registered once from the Application, so
     * the activities themselves stay untouched.
     */
    fun watchForeground(app: android.app.Application) {
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                if (!foreground.started()) return
                (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycleScope?.launch {
                    checkIfDue(com.cosmotune.update.UpdateTrigger.RETURNED)
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) = foreground.stopped()
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }

    private val installBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    /** One install at a time: false while one is already being handed to Android (a second tap on Install). */
    internal fun beginInstall(): Boolean = installBusy.compareAndSet(false, true)

    internal fun endInstall() = installBusy.set(false)

    /** The app came back to the front: look again when the schedule says so. */
    suspend fun checkIfDue(trigger: com.cosmotune.update.UpdateTrigger) {
        if (isCheckDue(System.currentTimeMillis(), trigger)) check()
    }

    /**
     * Numeric, dot-separated comparison — "1.10" outranks "1.9" — with one
     * extra rule: a "-betaN" build (see the debug build type's
     * `versionNameSuffix` in app/build.gradle.kts) is treated as older than a
     * plain release of the same numbers, since the beta by definition predates
     * the tag it was testing toward. Without this, a beta and the release it
     * matches compare equal and testers never get nudged onto the real build.
     * The rule is shared with the desktop's checker: [com.cosmotune.ReleaseVersion], tested by `ReleaseVersionTest`.
     */
    private fun isNewer(latest: String, current: String): Boolean = com.cosmotune.ReleaseVersion.isNewer(latest, current)
}
