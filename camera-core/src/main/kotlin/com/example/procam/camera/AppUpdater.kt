package com.example.procam.camera

data class UpdateRepo(val owner: String, val name: String) {
    val slug: String get() = "$owner/$name"
    val latestReleaseApiUrl: String get() = "https://api.github.com/repos/$owner/$name/releases/latest"
}

object UpdateRepoParser {
    private val slugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    /** Accepts either "owner/repo" or "https://github.com/owner/repo(.git)". */
    fun parse(raw: String): UpdateRepo? {
        val cleaned = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
            .removeSuffix(".git")
        if (!slugRegex.matches(cleaned)) return null
        val (owner, name) = cleaned.split("/", limit = 2)
        if (owner.isBlank() || name.isBlank()) return null
        return UpdateRepo(owner, name)
    }
}

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemanticVersion> {
    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease)
        }
    }

    companion object {
        private val regex = Regex("^[vV]?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:-([A-Za-z0-9.-]+))?")

        fun parse(raw: String): SemanticVersion? {
            val match = regex.find(raw.trim()) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: 0
            val patch = match.groupValues[3].toIntOrNull() ?: 0
            val pre = match.groupValues[4].takeIf { it.isNotEmpty() }
            return SemanticVersion(major, minor, patch, pre)
        }
    }
}

data class ReleaseInfo(
    val tagName: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val releaseNotes: String,
    val sha256: String? = null,
)

object UpdateCheckRules {
    const val DEFAULT_REPO_SLUG = "SIMEONREEJENT/procam"

    fun isNewer(currentVersionName: String, latestTag: String): Boolean {
        val cur = SemanticVersion.parse(currentVersionName)
        val lat = SemanticVersion.parse(latestTag)
        if (cur != null && lat != null) return lat > cur
        return latestTag.trim().removePrefix("v").removePrefix("V") !=
            currentVersionName.trim().removePrefix("v").removePrefix("V")
    }

    /** Extracts a 64-hex SHA-256 hash from GitHub asset digest ("sha256:...") or release notes. */
    fun extractSha256(digest: String?, body: String?): String? {
        digest?.trim()?.removePrefix("sha256:")?.takeIf { it.matches(HEX64) }?.let { return it.lowercase() }
        if (body != null) {
            val m = Regex("(?:sha256[:\\s]+)([a-fA-F0-9]{64})", RegexOption.IGNORE_CASE).find(body)
            if (m != null) return m.groupValues[1].lowercase()
        }
        return null
    }

    fun httpErrorMessage(statusCode: Int, repoSlug: String): String = when (statusCode) {
        403, 429 -> "GitHub rate limit reached. Wait a few minutes and try again."
        404 -> "No release found for $repoSlug (or repository is private)."
        in 500..599 -> "GitHub is temporarily unavailable (HTTP $statusCode). Try again shortly."
        else -> "GitHub returned HTTP $statusCode."
    }

    fun isDownloadedSizeValid(actualBytes: Long, expectedBytes: Long): Boolean {
        if (actualBytes <= 0L) return false
        if (expectedBytes > 0L && actualBytes != expectedBytes) return false
        return true
    }

    fun formatMb(bytes: Long): String =
        if (bytes > 0L) "%.1f MB".format(java.util.Locale.US, bytes / 1_048_576.0) else "Unknown size"

    private val HEX64 = Regex("^[a-fA-F0-9]{64}$")
}

/**
 * Pure, testable state transition rules for Android's "Install unknown apps" permission flow.
 * Fixes the bug where granting permission in Settings and returning left the UI stuck on
 * [UpdateUiState.NeedsInstallPermission].
 */
data class ResumeUpdateDecision(
    val nextState: UpdateUiState,
    val shouldAutoLaunchInstaller: Boolean = false,
)

object UpdatePermissionRules {
    fun resolveOnResume(
        current: UpdateUiState,
        canInstallPackages: Boolean,
        apkExists: Boolean,
        waitingForPermissionReturn: Boolean,
        wasStillDeniedMessage: String = "Permission is still off. Enable 'Allow from this source' in Settings, then return here.",
    ): ResumeUpdateDecision = when (current) {
        is UpdateUiState.NeedsInstallPermission -> when {
            !apkExists -> ResumeUpdateDecision(UpdateUiState.Available(current.release))
            canInstallPackages -> ResumeUpdateDecision(
                nextState = UpdateUiState.ReadyToInstall(current.release, current.apkPath),
                shouldAutoLaunchInstaller = waitingForPermissionReturn,
            )
            waitingForPermissionReturn -> ResumeUpdateDecision(
                nextState = current.copy(hint = wasStillDeniedMessage),
                shouldAutoLaunchInstaller = false,
            )
            else -> ResumeUpdateDecision(current)
        }
        is UpdateUiState.ReadyToInstall -> when {
            !apkExists -> ResumeUpdateDecision(UpdateUiState.Available(current.release))
            !canInstallPackages -> ResumeUpdateDecision(
                UpdateUiState.NeedsInstallPermission(current.release, current.apkPath)
            )
            else -> ResumeUpdateDecision(current)
        }
        else -> ResumeUpdateDecision(current)
    }
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String) : UpdateUiState
    data class Available(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(val release: ReleaseInfo, val progressPercent: Int) : UpdateUiState
    data class ReadyToInstall(val release: ReleaseInfo, val apkPath: String) : UpdateUiState
    data class NeedsInstallPermission(
        val release: ReleaseInfo,
        val apkPath: String,
        val hint: String? = null,
    ) : UpdateUiState
    data class Error(val message: String, val retryRelease: ReleaseInfo? = null) : UpdateUiState
}
