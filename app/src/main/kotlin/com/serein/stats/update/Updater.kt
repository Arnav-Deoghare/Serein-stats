package com.serein.stats.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.serein.stats.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Which branch this copy of Serein was built from. It decides how updates work. */
enum class Channel {
    /** main: a newer stable release has to be installed before you can go on. */
    STABLE,
    /** develop: nothing happens on its own. Settings has a Software update screen. */
    TEST,
    /** run.bat: signed with the laptop's key, so Android would refuse a GitHub release over it. */
    LAPTOP,
}

/**
 * Updates from GitHub Releases, since Serein isn't on the Play Store. This is the only code in
 * Serein that uses the internet, and it sends no usage data. Android asks before installing, and
 * refuses an APK signed with a different key.
 */
object Updater {

    sealed interface State {
        object Idle : State
        object Checking : State
        object UpToDate : State
        data class Available(val version: String, val apkUrl: String) : State
        data class Downloading(val version: String, val percent: Int) : State
        data class Failed(val reason: String) : State
    }

    private const val TAG = "SereinUpdate"
    private const val HOUR_MS = 60 * 60 * 1000L
    private const val SITE = "https://github.com/${BuildConfig.UPDATE_REPO}"

    val channel: Channel = when {
        BuildConfig.DEBUG -> Channel.LAPTOP
        Versions.isTestBuild(BuildConfig.VERSION_NAME) -> Channel.TEST
        else -> Channel.STABLE
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** The stable release that must be installed before going on. Only ever set on [Channel.STABLE]. */
    private val _required = MutableStateFlow<State.Available?>(null)
    val required: StateFlow<State.Available?> = _required

    /**
     * Stable builds only: looks for a newer stable release each time Serein is opened, at most once
     * an hour. A required update is remembered, so closing Serein or going offline doesn't skip it.
     */
    fun checkOnOpen(context: Context) {
        if (channel != Channel.STABLE) return
        val prefs = prefs(context)
        val savedVersion = prefs.getString("version", null)
        val savedUrl = prefs.getString("url", null)
        if (_required.value == null && savedVersion != null && savedUrl != null &&
            Versions.isNewer(savedVersion, BuildConfig.VERSION_NAME)
        ) _required.value = State.Available(savedVersion, savedUrl)

        val sinceLast = System.currentTimeMillis() - prefs.getLong("checked", 0)
        if (sinceLast !in 0 until HOUR_MS) check(context)
    }

    /** Asks GitHub for a newer version. Test builds are also offered newer test builds. */
    fun check(context: Context) {
        if (channel == Channel.LAPTOP) return
        if (_state.value is State.Checking || _state.value is State.Downloading) return
        val prefs = prefs(context)
        _state.value = State.Checking
        scope.launch {
            val result = withContext(Dispatchers.IO) { fetchNewest() }
            // An update that was already required can be started while this runs. Leave it alone.
            if (_state.value is State.Checking) _state.value = result
            if (result is State.Failed) return@launch
            val found = result as? State.Available
            prefs.edit().putLong("checked", System.currentTimeMillis())
                .putString("version", found?.version).putString("url", found?.apkUrl).apply()
            if (channel == Channel.STABLE) _required.value = found
        }
    }

    /** Lets you in when a required update can't be downloaded. It is asked for again next time. */
    fun skipForNow() { _required.value = null }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("serein_update", Context.MODE_PRIVATE)

    private fun fetchNewest(): State = try {
        val connection = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=30")
        try {
            when (val code = connection.responseCode) {
                200 -> newestIn(connection.inputStream.bufferedReader().use { it.readText() },
                    BuildConfig.VERSION_NAME, testBuilds = channel == Channel.TEST)
                // GitHub allows 60 of these an hour per network. The public feed doesn't count.
                403, 429 -> fromFeed() ?: State.Failed("GitHub's hourly limit is used up. Try again later.")
                404 -> State.Failed("Serein's releases weren't found on GitHub.")
                else -> State.Failed("GitHub answered with error $code.")
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        Log.w(TAG, "Check failed", e)
        State.Failed("Couldn't reach GitHub. Check your connection.")
    }

    /** Picks the newest release with an APK from GitHub's release list. */
    internal fun newestIn(body: String, installed: String, testBuilds: Boolean): State {
        val releases = JSONArray(body)
        val apks = mutableMapOf<String, String>()
        for (r in 0 until releases.length()) {
            val release = releases.getJSONObject(r)
            if (release.optBoolean("draft") || (release.optBoolean("prerelease") && !testBuilds)) continue
            val assets = release.optJSONArray("assets") ?: continue
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val url = asset.optString("browser_download_url")
                if (asset.optString("name").endsWith(".apk") && url.startsWith("https://")) {
                    apks[release.optString("tag_name").removePrefix("v")] = url
                    break
                }
            }
        }
        val best = Versions.newest(apks.keys.toList(), testBuilds)
        return if (best != null && Versions.isNewer(best, installed)) State.Available(best, apks.getValue(best))
        else State.UpToDate
    }

    /**
     * The fallback when GitHub's limit is used up. The feed has versions but no files, so this
     * builds the APK's address the way release.yml names it, and checks that it is there.
     */
    private fun fromFeed(): State? {
        val feed = open("$SITE/releases.atom")
        val versions = try {
            if (feed.responseCode != 200) return null
            versionsInFeed(feed.inputStream.bufferedReader().use { it.readText() })
        } finally {
            feed.disconnect()
        }
        val best = Versions.newest(versions, testBuilds = channel == Channel.TEST) ?: return null
        if (!Versions.isNewer(best, BuildConfig.VERSION_NAME)) return State.UpToDate
        val url = "$SITE/releases/download/v$best/serein-$best.apk"
        val apk = open(url).apply { requestMethod = "HEAD" }
        return try {
            if (apk.responseCode == 200) State.Available(best, url) else null
        } finally {
            apk.disconnect()
        }
    }

    internal fun versionsInFeed(feed: String): List<String> =
        Regex("""<id>tag:github\.com,2008:Repository/\d+/v?([0-9][^<\s]*)</id>""")
            .findAll(feed).map { it.groupValues[1] }.toList()

    /** Downloads [update] and opens Android's installer. */
    fun install(context: Context, update: State.Available) {
        if (_state.value is State.Downloading) return
        downloadAndInstall(context.applicationContext, update)
    }

    private fun downloadAndInstall(app: Context, update: State.Available) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            // One-time: let Serein install updates. Back in Serein, tap Update again.
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        _state.value = State.Downloading(update.version, 0)
        scope.launch {
            val apk = withContext(Dispatchers.IO) { download(app, update) }
            _state.value = when {
                apk == null -> State.Failed("The download didn't finish.")
                !openInstaller(app, apk) -> State.Failed("Android's installer couldn't be opened.")
                else -> update
            }
        }
    }

    private fun download(app: Context, update: State.Available): File? {
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "serein-${update.version}.apk")
        return try {
            val connection = open(update.apkUrl)
            try {
                if (connection.responseCode != 200) return null
                val total = connection.contentLengthLong
                var done = 0L
                connection.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (total > 0) {
                                _state.value = State.Downloading(update.version, (done * 100 / total).toInt())
                            }
                        }
                    }
                }
                if (total > 0 && done != total) null else out
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Download failed", e)
            null
        }
    }

    private fun openInstaller(app: Context, apk: File): Boolean = try {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", apk)
        app.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't open the installer", e)
        false
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "Serein")
        }
}
