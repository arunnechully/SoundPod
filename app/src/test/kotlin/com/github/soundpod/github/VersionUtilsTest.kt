package com.github.soundpod.github

import com.github.api.Release
import com.github.api.ReleaseChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionUtilsTest {

    private fun nightlyRelease(
        versionName: String = "2.1.0-nightly-def5678",
        versionCode: Int = 35,
        commitSha: String = "def5678901234567890"
    ) = Release(
        tagName = "nightly-v$versionCode",
        draft = false,
        name = "SoundPod Nightly 20261206 (v$versionName, code $versionCode)",
        prerelease = true,
        body = "- Version: `$versionName` (code `$versionCode`)\n- Commit: $commitSha"
    )

    private fun stableRelease(version: String = "2.0.0") = Release(
        tagName = "v$version",
        draft = false,
        name = "SoundPod $version",
        prerelease = false
    )

    @Test
    fun `extractReleaseVersion falls back to release name for nightly tags`() {
        val release = nightlyRelease(versionName = "2.1.0-nightly-abc1234", versionCode = 35)
        assertEquals("2.1.0-nightly-abc1234", VersionUtils.extractReleaseVersion(release))
        assertEquals(35, VersionUtils.extractNightlyVersionCode(release))
        assertEquals("abc1234", VersionUtils.extractNightlySha("2.1.0-nightly-abc1234"))
    }

    @Test
    fun `same nightly sha with same versionCode is up to date`() {
        val release = nightlyRelease(versionName = "2.1.0-nightly-abc1234", versionCode = 35)
        assertFalse(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.1.0-nightly-abc1234",
                currentVersionCode = 35,
                isCurrentBuildNightly = true,
                channel = ReleaseChannel.NIGHTLY
            )
        )
    }

    @Test
    fun `different nightly sha with same versionCode detects update even when hex sorts lower`() {
        val release = nightlyRelease(versionName = "2.1.0-nightly-0123456", versionCode = 35)
        assertTrue(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.1.0-nightly-fedcba9",
                currentVersionCode = 35,
                isCurrentBuildNightly = true,
                channel = ReleaseChannel.NIGHTLY
            )
        )
    }

    @Test
    fun `higher nightly versionCode detects update`() {
        val release = nightlyRelease(versionName = "2.1.0-nightly-0000001", versionCode = 36)
        assertTrue(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.1.0-nightly-0000001",
                currentVersionCode = 35,
                isCurrentBuildNightly = true,
                channel = ReleaseChannel.NIGHTLY
            )
        )
    }

    @Test
    fun `switching from stable to nightly offers update`() {
        val release = nightlyRelease(versionName = "2.1.0-nightly-abc1234", versionCode = 35)
        assertTrue(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.1.0",
                currentVersionCode = 35,
                isCurrentBuildNightly = false,
                channel = ReleaseChannel.NIGHTLY
            )
        )
    }

    @Test
    fun `switching from nightly to stable offers update even if stable version is lower`() {
        val release = stableRelease("2.0.0")
        assertTrue(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.1.0-nightly-abc1234",
                currentVersionCode = 35,
                isCurrentBuildNightly = true,
                channel = ReleaseChannel.STABLE
            )
        )
    }

    @Test
    fun `stable channel up to date when version matches`() {
        val release = stableRelease("2.0.0")
        assertFalse(
            VersionUtils.isUpdateAvailable(
                release = release,
                currentVersion = "2.0.0",
                currentVersionCode = 34,
                isCurrentBuildNightly = false,
                channel = ReleaseChannel.STABLE
            )
        )
    }
}
