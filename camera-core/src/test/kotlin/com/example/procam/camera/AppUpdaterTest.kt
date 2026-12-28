package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    private val sampleRelease = ReleaseInfo(
        tagName = "v0.9",
        assetName = "ProCam-0.9.apk",
        downloadUrl = "https://github.com/SIMEONREEJENT/procam/releases/download/v0.9/ProCam-0.9.apk",
        sizeBytes = 50_000_000L,
        releaseNotes = "Bug fixes and redesign",
        sha256 = "a".repeat(64),
    )

    @Test fun parsesOwnerRepoAndFullGithubUrls() {
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("alice/ProCam"))
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("https://github.com/alice/ProCam"))
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("https://github.com/alice/ProCam.git"))
        assertNull(UpdateRepoParser.parse("not-a-repo"))
        assertNull(UpdateRepoParser.parse(""))
        assertNotNull(UpdateRepoParser.parse(UpdateCheckRules.DEFAULT_REPO_SLUG))
    }

    @Test fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateCheckRules.isNewer("0.1", "v0.2"))
        assertTrue(UpdateCheckRules.isNewer("0.1", "v0.1.1"))
        assertTrue(UpdateCheckRules.isNewer("v1.0.0-beta.1", "v1.0.0"))
        assertTrue(UpdateCheckRules.isNewer("0.8", "v0.9"))
        assertFalse(UpdateCheckRules.isNewer("0.2.0", "v0.2"))
        assertFalse(UpdateCheckRules.isNewer("0.3", "v0.2.9"))
    }

    @Test fun extractsSha256FromDigestOrNotes() {
        val hash = "a".repeat(64)
        assertEquals(hash, UpdateCheckRules.extractSha256("sha256:$hash", null))
        assertEquals(hash, UpdateCheckRules.extractSha256("sha256:${hash.uppercase()}", null))
        assertEquals(hash, UpdateCheckRules.extractSha256(null, "Build ok\nSHA256: $hash\nEnjoy"))
        assertNull(UpdateCheckRules.extractSha256("sha256:short", null))
        assertNull(UpdateCheckRules.extractSha256(null, "No hash here"))
    }

    @Test fun formatsFriendlyHttpErrorMessages() {
        assertTrue(UpdateCheckRules.httpErrorMessage(403, "a/b").contains("rate limit", ignoreCase = true))
        assertTrue(UpdateCheckRules.httpErrorMessage(429, "a/b").contains("rate limit", ignoreCase = true))
        assertTrue(UpdateCheckRules.httpErrorMessage(404, "a/b").contains("a/b"))
        assertTrue(UpdateCheckRules.httpErrorMessage(503, "a/b").contains("503"))
        assertTrue(UpdateCheckRules.httpErrorMessage(418, "a/b").contains("418"))
    }

    @Test fun validatesDownloadedFileSize() {
        assertFalse(UpdateCheckRules.isDownloadedSizeValid(0L, 100L))
        assertFalse(UpdateCheckRules.isDownloadedSizeValid(-1L, 100L))
        assertFalse(UpdateCheckRules.isDownloadedSizeValid(90L, 100L))
        assertTrue(UpdateCheckRules.isDownloadedSizeValid(100L, 100L))
        assertTrue(UpdateCheckRules.isDownloadedSizeValid(1024L, 0L))
        assertEquals("1.5 MB", UpdateCheckRules.formatMb((1.5 * 1_048_576).toLong()))
        assertEquals("Unknown size", UpdateCheckRules.formatMb(0L))
    }

    @Test fun permissionGrantedAfterSettingsReturnTransitionsToReadyAndAutoInstallsOnce() {
        val waiting = UpdateUiState.NeedsInstallPermission(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = waiting,
            canInstallPackages = true,
            apkExists = true,
            waitingForPermissionReturn = true,
        )
        assertTrue(decision.nextState is UpdateUiState.ReadyToInstall)
        assertTrue(decision.shouldAutoLaunchInstaller)
    }

    @Test fun permissionGrantedOutsideSettingsTransitionsToReadyWithoutLoopingInstaller() {
        val waiting = UpdateUiState.NeedsInstallPermission(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = waiting,
            canInstallPackages = true,
            apkExists = true,
            waitingForPermissionReturn = false,
        )
        assertTrue(decision.nextState is UpdateUiState.ReadyToInstall)
        assertFalse(decision.shouldAutoLaunchInstaller)
    }

    @Test fun permissionStillDeniedAfterReturnShowsHelpfulHint() {
        val waiting = UpdateUiState.NeedsInstallPermission(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = waiting,
            canInstallPackages = false,
            apkExists = true,
            waitingForPermissionReturn = true,
        )
        val next = decision.nextState as UpdateUiState.NeedsInstallPermission
        assertNotNull(next.hint)
        assertFalse(decision.shouldAutoLaunchInstaller)
    }

    @Test fun missingApkWhileWaitingResetsCleanlyToAvailable() {
        val waiting = UpdateUiState.NeedsInstallPermission(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = waiting,
            canInstallPackages = true,
            apkExists = false,
            waitingForPermissionReturn = true,
        )
        assertEquals(UpdateUiState.Available(sampleRelease), decision.nextState)
        assertFalse(decision.shouldAutoLaunchInstaller)
    }

    @Test fun revokedPermissionWhileReadyRevertsToNeedsInstallPermission() {
        val ready = UpdateUiState.ReadyToInstall(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = ready,
            canInstallPackages = false,
            apkExists = true,
            waitingForPermissionReturn = false,
        )
        assertTrue(decision.nextState is UpdateUiState.NeedsInstallPermission)
        assertFalse(decision.shouldAutoLaunchInstaller)
    }

    @Test fun missingApkWhileReadyRevertsToAvailable() {
        val ready = UpdateUiState.ReadyToInstall(sampleRelease, "/cache/updates/ProCam-update.apk")
        val decision = UpdatePermissionRules.resolveOnResume(
            current = ready,
            canInstallPackages = true,
            apkExists = false,
            waitingForPermissionReturn = false,
        )
        assertEquals(UpdateUiState.Available(sampleRelease), decision.nextState)
    }

    @Test fun unrelatedStatesStayUnchangedOnResume() {
        val states = listOf(
            UpdateUiState.Idle,
            UpdateUiState.Checking,
            UpdateUiState.UpToDate("0.8"),
            UpdateUiState.Available(sampleRelease),
            UpdateUiState.Downloading(sampleRelease, 42),
            UpdateUiState.Error("Offline"),
        )
        states.forEach { s ->
            val decision = UpdatePermissionRules.resolveOnResume(s, canInstallPackages = true, apkExists = false, waitingForPermissionReturn = true)
            assertEquals(s, decision.nextState)
            assertFalse(decision.shouldAutoLaunchInstaller)
        }
    }

    @Test fun settingsCodecRoundTripsAllNewFields() {
        val original = PersistedCameraSettings(
            mode = Mode.VIDEO,
            front = true,
            quality = VideoQuality.UHD,
            targetFps = 60,
            photoAspectRatio = PhotoAspectRatio.RATIO_1_1,
            photoTimer = PhotoTimer.S10,
            burstCount = 5,
            activeColorProfile = ColorProfile.FLAT_TONE_CURVE,
            activeLutFile = "builtin_teal_orange.cube",
            activeLutBake = true,
            blurMode = BlurMode.CINEMATIC,
            blurStrength = 0.72f,
            blurFocusRadius = 0.31f,
            blurHighlightBoost = 0.6f,
            blurUseMl = false,
            blurPreferDeviceBokeh = true,
            blurBakeIntoVideo = true,
            faceTrackingEnabled = true,
            faceEyeAfEnabled = true,
            faceLinkBlur = false,
            enhancePreset = EnhancePreset.CRISP,
            enhanceDenoise = 0.3f,
            enhanceSharpen = 0.4f,
            enhanceClarity = 0.25f,
            enhanceContrast = 0.5f,
            enhanceVibrance = 0.45f,
            enhanceMicroTone = true,
            enhanceFaceAware = false,
            guide = CompositionGuide.GOLDEN_RATIO,
            levelEnabled = true,
            levelMetersEnabled = false,
            useSlateNaming = true,
            slateProject = "FILM",
            slateReel = "B002",
            slateScene = "07",
            slateTake = 12,
            orientationLock = OrientationLockMode.LANDSCAPE_LEFT,
            volumeButtonAction = VolumeButtonAction.ZOOM_STEP,
            zebraEnabled = true,
            zebraThreshold = 230,
            focusPeakingEnabled = true,
            histogramEnabled = true,
            waveformEnabled = true,
            falseColorEnabled = true,
            paradeEnabled = true,
            vectorscopeEnabled = true,
            simpleHud = true,
            hapticsEnabled = false,
        )
        val restored = SettingsCodec.fromMap(SettingsCodec.toMap(original))
        assertEquals(original, restored)
    }
}
