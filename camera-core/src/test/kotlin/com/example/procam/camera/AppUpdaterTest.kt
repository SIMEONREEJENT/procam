package com.example.procam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test fun parsesOwnerRepoAndFullGithubUrls() {
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("alice/ProCam"))
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("https://github.com/alice/ProCam"))
        assertEquals(UpdateRepo("alice", "ProCam"), UpdateRepoParser.parse("https://github.com/alice/ProCam.git"))
        assertNull(UpdateRepoParser.parse("not-a-repo"))
        assertNull(UpdateRepoParser.parse(""))
    }

    @Test fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateCheckRules.isNewer("0.1", "v0.2"))
        assertTrue(UpdateCheckRules.isNewer("0.1", "v0.1.1"))
        assertTrue(UpdateCheckRules.isNewer("v1.0.0-beta.1", "v1.0.0"))
        assertFalse(UpdateCheckRules.isNewer("0.2.0", "v0.2"))
        assertFalse(UpdateCheckRules.isNewer("0.3", "v0.2.9"))
    }

    @Test fun extractsSha256FromDigestOrNotes() {
        val hash = "a".repeat(64)
        assertEquals(hash, UpdateCheckRules.extractSha256("sha256:$hash", null))
        assertEquals(hash, UpdateCheckRules.extractSha256(null, "Build ok\nSHA256: $hash\nEnjoy"))
        assertNull(UpdateCheckRules.extractSha256(null, "No hash here"))
    }
}
