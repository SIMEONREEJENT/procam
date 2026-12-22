package com.example.procam.camera

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Zero-dependency GitHub Releases in-app updater.
 * Uses HttpURLConnection + org.json + SHA-256 verification + FileProvider package installer.
 */
class GitHubUpdateChecker(private val context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ProCam-Updater").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state = _state.asStateFlow()

    private val _repoSlug = MutableStateFlow(prefs.getString(KEY_REPO, "").orEmpty())
    val repoSlug = _repoSlug.asStateFlow()

    private val _autoCheck = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK, false))
    val autoCheck = _autoCheck.asStateFlow()

    fun currentVersionName(): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "0.1"
    }.getOrDefault("0.1")

    fun currentVersionCode(): Long = runCatching {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(1L)

    fun setRepoSlug(raw: String) {
        val trimmed = raw.trim()
        _repoSlug.value = trimmed
        prefs.edit().putString(KEY_REPO, trimmed).apply()
    }

    fun setAutoCheck(enabled: Boolean) {
        _autoCheck.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun checkForUpdates(optionalToken: String? = null) {
        val repo = UpdateRepoParser.parse(_repoSlug.value)
        if (repo == null) {
            _state.value = UpdateUiState.Error("Enter a valid GitHub repo (owner/repo)")
            return
        }
        _state.value = UpdateUiState.Checking
        executor.execute {
            val conn = (URL(repo.latestReleaseApiUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "ProCam-Android/${currentVersionName()}")
                optionalToken?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            try {
                val code = conn.responseCode
                if (code == 404) {
                    _state.value = UpdateUiState.Error("No release found at ${repo.slug} (or repo is private)")
                    return@execute
                }
                if (code !in 200..299) {
                    _state.value = UpdateUiState.Error("GitHub returned HTTP $code")
                    return@execute
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name")
                val notes = json.optString("body")
                val assets = json.optJSONArray("assets")
                var apkUrl: String? = null
                var apkName: String? = null
                var apkSize = 0L
                var assetDigest: String? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkName = name
                            apkUrl = a.optString("browser_download_url")
                            apkSize = a.optLong("size", 0L)
                            assetDigest = a.optString("digest").takeIf { it.isNotBlank() }
                            break
                        }
                    }
                }
                if (tag.isBlank()) {
                    _state.value = UpdateUiState.Error("Release has no version tag")
                    return@execute
                }
                if (!UpdateCheckRules.isNewer(currentVersionName(), tag)) {
                    _state.value = UpdateUiState.UpToDate(currentVersionName())
                    return@execute
                }
                if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) {
                    _state.value = UpdateUiState.Error("Release $tag has no .apk asset attached")
                    return@execute
                }
                val sha = UpdateCheckRules.extractSha256(assetDigest, notes)
                _state.value = UpdateUiState.Available(
                    ReleaseInfo(tag, apkName, apkUrl, apkSize, notes.take(400), sha)
                )
            } catch (e: Exception) {
                _state.value = UpdateUiState.Error("Update check failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                conn.disconnect()
            }
        }
    }

    fun downloadAndInstall(release: ReleaseInfo, optionalToken: String? = null) {
        if (!release.downloadUrl.startsWith("https://", ignoreCase = true)) {
            _state.value = UpdateUiState.Error("Refused non-HTTPS update download URL")
            return
        }
        _state.value = UpdateUiState.Downloading(release, 0)
        executor.execute {
            val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, "ProCam-update.apk")
            if (outFile.exists()) outFile.delete()

            var conn: HttpURLConnection? = null
            try {
                val url = URL(release.downloadUrl)
                val isGitHubHost = url.host.equals("github.com", ignoreCase = true) ||
                    url.host.equals("api.github.com", ignoreCase = true)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "ProCam-Android/${currentVersionName()}")
                    if (isGitHubHost) {
                        optionalToken?.takeIf { it.isNotBlank() }?.let {
                            setRequestProperty("Authorization", "Bearer $it")
                        }
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    _state.value = UpdateUiState.Error("Download failed (HTTP $code)")
                    return@execute
                }
                val total = if (conn.contentLengthLong > 0L) conn.contentLengthLong else release.sizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var readTotal = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            readTotal += n
                            if (total > 0L) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = UpdateUiState.Downloading(release, pct)
                                }
                            }
                        }
                    }
                }

                release.sha256?.let { expected ->
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        outFile.delete()
                        _state.value = UpdateUiState.Error("SHA-256 mismatch; downloaded file discarded")
                        return@execute
                    }
                }

                if (!canInstallPackages()) {
                    _state.value = UpdateUiState.NeedsInstallPermission(release, outFile.absolutePath)
                } else {
                    _state.value = UpdateUiState.ReadyToInstall(release, outFile.absolutePath)
                }
            } catch (e: Exception) {
                if (outFile.exists()) outFile.delete()
                _state.value = UpdateUiState.Error("Download error: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun canInstallPackages(): Boolean =
        appContext.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(activityContext: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activityContext.startActivity(intent) }
    }

    fun launchInstaller(activityContext: Context, apkPath: String): Boolean = runCatching {
        val file = File(apkPath)
        if (!file.exists()) return false
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activityContext.startActivity(intent)
        true
    }.getOrDefault(false)

    fun release() {
        executor.shutdownNow()
    }

    companion object {
        private const val PREFS_NAME = "procam_updater"
        private const val KEY_REPO = "github_repo"
        private const val KEY_AUTO_CHECK = "auto_check"
    }
}
