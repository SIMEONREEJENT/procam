package com.example.procam.camera

import android.app.Activity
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
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-dependency GitHub Releases in-app updater.
 * Uses HttpURLConnection + org.json + SHA-256 verification + FileProvider package installer.
 *
 * Key reliability guarantees:
 * - Default repository slug is pre-configured so auto-check works out of the box.
 * - Cancelable downloads with partial-file cleanup and strict byte-count + SHA-256 checks.
 * - Seamless Android "Install unknown apps" permission recovery via [onAppResumed] using
 *   pure, unit-tested [UpdatePermissionRules].
 */
class GitHubUpdateChecker(private val context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ProCam-Updater").apply { isDaemon = true }
    }
    private val cancelFlag = AtomicBoolean(false)
    @Volatile private var waitingForPermissionReturn = false

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state = _state.asStateFlow()

    private val _repoSlug = MutableStateFlow(
        prefs.getString(KEY_REPO, null)?.takeIf { it.isNotBlank() } ?: UpdateCheckRules.DEFAULT_REPO_SLUG
    )
    val repoSlug = _repoSlug.asStateFlow()

    private val _autoCheck = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK, false))
    val autoCheck = _autoCheck.asStateFlow()

    private val _lastCheckedAtMs = MutableStateFlow<Long?>(
        prefs.getLong(KEY_LAST_CHECK_MS, 0L).takeIf { it > 0L }
    )
    val lastCheckedAtMs = _lastCheckedAtMs.asStateFlow()

    private val _canInstall = MutableStateFlow(canInstallPackages())
    val canInstall = _canInstall.asStateFlow()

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
        val current = _state.value
        if (current is UpdateUiState.Checking || current is UpdateUiState.Downloading) return

        val repo = UpdateRepoParser.parse(_repoSlug.value.ifBlank { UpdateCheckRules.DEFAULT_REPO_SLUG })
        if (repo == null) {
            _state.value = UpdateUiState.Error("Enter a valid GitHub repo (owner/repo).")
            return
        }
        waitingForPermissionReturn = false
        _state.value = UpdateUiState.Checking
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(repo.latestReleaseApiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ProCam-Android/${currentVersionName()}")
                    optionalToken?.takeIf { it.isNotBlank() }?.let {
                        setRequestProperty("Authorization", "Bearer $it")
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    _state.value = UpdateUiState.Error(UpdateCheckRules.httpErrorMessage(code, repo.slug))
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
                val now = System.currentTimeMillis()
                _lastCheckedAtMs.value = now
                prefs.edit().putLong(KEY_LAST_CHECK_MS, now).apply()

                if (tag.isBlank()) {
                    _state.value = UpdateUiState.Error("Latest GitHub release has no version tag.")
                    return@execute
                }
                if (!UpdateCheckRules.isNewer(currentVersionName(), tag)) {
                    cleanupStaleApk()
                    _state.value = UpdateUiState.UpToDate(currentVersionName())
                    return@execute
                }
                if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) {
                    _state.value = UpdateUiState.Error("Release $tag has no .apk asset attached.")
                    return@execute
                }
                val sha = UpdateCheckRules.extractSha256(assetDigest, notes)
                val release = ReleaseInfo(tag, apkName, apkUrl, apkSize, notes.trim().take(600), sha)
                _state.value = UpdateUiState.Available(release)
            } catch (_: UnknownHostException) {
                _state.value = UpdateUiState.Error("No internet connection. Check Wi-Fi or mobile data and retry.")
            } catch (_: SocketTimeoutException) {
                _state.value = UpdateUiState.Error("Connection timed out while checking GitHub. Tap Retry.")
            } catch (e: Exception) {
                _state.value = UpdateUiState.Error("Update check failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    fun downloadAndInstall(release: ReleaseInfo, optionalToken: String? = null) {
        if (_state.value is UpdateUiState.Downloading) return
        if (!release.downloadUrl.startsWith("https://", ignoreCase = true)) {
            _state.value = UpdateUiState.Error("Refused non-HTTPS update download URL.", release)
            return
        }
        cancelFlag.set(false)
        waitingForPermissionReturn = false
        _state.value = UpdateUiState.Downloading(release, 0)
        executor.execute {
            val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, APK_FILE_NAME)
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
                    _state.value = UpdateUiState.Error(
                        UpdateCheckRules.httpErrorMessage(code, _repoSlug.value),
                        retryRelease = release,
                    )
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
                            if (cancelFlag.get()) {
                                output.flush()
                                outFile.delete()
                                _state.value = UpdateUiState.Available(release)
                                return@execute
                            }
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

                if (!UpdateCheckRules.isDownloadedSizeValid(readTotal, total)) {
                    outFile.delete()
                    _state.value = UpdateUiState.Error(
                        "Download was incomplete (${UpdateCheckRules.formatMb(readTotal)}). Tap Retry.",
                        retryRelease = release,
                    )
                    return@execute
                }

                release.sha256?.let { expected ->
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        outFile.delete()
                        _state.value = UpdateUiState.Error(
                            "Integrity check failed (SHA-256 mismatch). File discarded — tap Retry.",
                            retryRelease = release,
                        )
                        return@execute
                    }
                }

                val allowed = canInstallPackages()
                _canInstall.value = allowed
                _state.value = if (allowed) {
                    UpdateUiState.ReadyToInstall(release, outFile.absolutePath)
                } else {
                    UpdateUiState.NeedsInstallPermission(release, outFile.absolutePath)
                }
            } catch (_: UnknownHostException) {
                if (outFile.exists()) outFile.delete()
                _state.value = UpdateUiState.Error("Lost internet connection during download. Tap Retry.", release)
            } catch (_: SocketTimeoutException) {
                if (outFile.exists()) outFile.delete()
                _state.value = UpdateUiState.Error("Download timed out. Tap Retry.", release)
            } catch (e: Exception) {
                if (outFile.exists()) outFile.delete()
                _state.value = UpdateUiState.Error("Download error: ${e.message ?: e.javaClass.simpleName}", release)
            } finally {
                conn?.disconnect()
            }
        }
    }

    fun canInstallPackages(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else true
    }.getOrDefault(false)

    /** Builds the exact Android Settings intent for granting "Install unknown apps". */
    fun buildInstallPermissionIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${appContext.packageName}"),
    )

    fun markWaitingForPermissionReturn() {
        waitingForPermissionReturn = true
    }

    fun openInstallPermissionSettings(activityContext: Context) {
        waitingForPermissionReturn = true
        val intent = buildInstallPermissionIntent()
        if (activityContext !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { activityContext.startActivity(intent) }
            .onFailure {
                waitingForPermissionReturn = false
                val cur = _state.value
                val rel = (cur as? UpdateUiState.NeedsInstallPermission)?.release
                _state.value = UpdateUiState.Error("Could not open Android install permission Settings.", rel)
            }
    }

    /**
     * MUST be called from ON_RESUME (and ActivityResult callback) whenever Settings is visible.
     * Immediately transitions [UpdateUiState.NeedsInstallPermission] -> [UpdateUiState.ReadyToInstall]
     * once the user enables "Allow from this source" and auto-launches the installer once.
     */
    fun onAppResumed(activityContext: Context? = null) {
        val allowed = canInstallPackages()
        _canInstall.value = allowed
        val cur = _state.value
        val apkPath = when (cur) {
            is UpdateUiState.NeedsInstallPermission -> cur.apkPath
            is UpdateUiState.ReadyToInstall -> cur.apkPath
            else -> null
        }
        val exists = apkPath != null && File(apkPath).let { it.exists() && it.length() > 0L }
        val decision = UpdatePermissionRules.resolveOnResume(
            current = cur,
            canInstallPackages = allowed,
            apkExists = exists,
            waitingForPermissionReturn = waitingForPermissionReturn,
        )
        waitingForPermissionReturn = false
        _state.value = decision.nextState
        if (decision.shouldAutoLaunchInstaller && activityContext != null && apkPath != null) {
            launchInstaller(activityContext, apkPath)
        }
    }

    fun launchInstaller(activityContext: Context, apkPath: String): Boolean {
        val allowed = canInstallPackages()
        _canInstall.value = allowed
        val file = File(apkPath)
        if (!file.exists() || file.length() <= 0L) {
            val rel = (_state.value as? UpdateUiState.ReadyToInstall)?.release
                ?: (_state.value as? UpdateUiState.NeedsInstallPermission)?.release
            _state.value = if (rel != null) {
                UpdateUiState.Available(rel)
            } else {
                UpdateUiState.Error("Update file is no longer cached. Please check & download again.")
            }
            return false
        }
        if (!allowed) {
            val rel = (_state.value as? UpdateUiState.ReadyToInstall)?.release
                ?: (_state.value as? UpdateUiState.NeedsInstallPermission)?.release
            if (rel != null) {
                _state.value = UpdateUiState.NeedsInstallPermission(rel, apkPath)
            }
            openInstallPermissionSettings(activityContext)
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (activityContext !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activityContext.startActivity(intent)
            true
        }.onFailure { e ->
            val rel = (_state.value as? UpdateUiState.ReadyToInstall)?.release
            _state.value = UpdateUiState.Error("Could not launch installer: ${e.message ?: e.javaClass.simpleName}", rel)
        }.getOrDefault(false)
    }

    fun cleanupStaleApk() {
        runCatching {
            val f = File(File(appContext.cacheDir, "updates"), APK_FILE_NAME)
            if (f.exists()) f.delete()
        }
    }

    fun release() {
        cancelFlag.set(true)
        executor.shutdownNow()
    }

    companion object {
        private const val PREFS_NAME = "procam_updater"
        private const val KEY_REPO = "github_repo"
        private const val KEY_AUTO_CHECK = "auto_check"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val APK_FILE_NAME = "ProCam-update.apk"
    }
}
