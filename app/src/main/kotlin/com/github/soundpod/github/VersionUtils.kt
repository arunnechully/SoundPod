package com.github.soundpod.github

import com.github.api.Release
import com.github.api.ReleaseChannel

object VersionUtils {
    fun extractVersion(text: String): String {
        // Matches v1.2.3 or 1.2.3 and keeps suffixes like -rc1 or -nightly-abc1234
        val regex = Regex("""v?(\d+(?:\.\d+)+(?:-[a-zA-Z0-9.]+)*)""")
        return regex.find(text)?.groupValues?.get(1) ?: "0"
    }

    fun extractReleaseVersion(release: Release): String {
        val fromTag = extractVersion(release.tagName)
        if (fromTag != "0") return fromTag

        val fromName = release.name?.let(::extractVersion)?.takeIf { it != "0" }
        if (fromName != null) return fromName

        val fromBody = release.body?.let(::extractVersion)?.takeIf { it != "0" }
        return fromBody ?: release.tagName.removePrefix("v")
    }

    fun extractNightlyVersionCode(release: Release): Int? {
        val fromTag = Regex("""nightly-v(\d+)""", RegexOption.IGNORE_CASE)
            .find(release.tagName)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()
        if (fromTag != null) return fromTag

        return release.name?.let { name ->
            Regex("""code\s+(\d+)""", RegexOption.IGNORE_CASE)
                .find(name)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        }
    }

    fun extractNightlySha(text: String): String? {
        return Regex("""-nightly-([0-9a-fA-F]{7,})""", RegexOption.IGNORE_CASE)
            .find(text)
            ?.groupValues
            ?.get(1)
            ?.take(7)
    }

    private fun extractCommitShaFromBody(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return Regex("""Commit:\s*([0-9a-fA-F]{7,})""", RegexOption.IGNORE_CASE)
            .find(body)
            ?.groupValues
            ?.get(1)
            ?.take(7)
    }

    fun isUpdateAvailable(
        release: Release,
        currentVersion: String,
        currentVersionCode: Int,
        isCurrentBuildNightly: Boolean,
        channel: ReleaseChannel
    ): Boolean {
        val latestVersion = extractReleaseVersion(release)
        if (latestVersion == "0") return false

        return when (channel) {
            ReleaseChannel.NIGHTLY -> {
                if (!isCurrentBuildNightly) {
                    true
                } else {
                    val latestCode = extractNightlyVersionCode(release)
                    if (latestCode != null) {
                        when {
                            latestCode > currentVersionCode -> true
                            latestCode < currentVersionCode -> false
                            else -> {
                                val currentSha = extractNightlySha(currentVersion)
                                val latestSha = extractNightlySha(latestVersion)
                                    ?: extractCommitShaFromBody(release.body)
                                when {
                                    currentSha != null && latestSha != null ->
                                        !currentSha.equals(latestSha, ignoreCase = true)
                                    else -> isNewerVersion(latestVersion, currentVersion)
                                }
                            }
                        }
                    } else {
                        isNewerVersion(latestVersion, currentVersion)
                    }
                }
            }

            ReleaseChannel.STABLE, ReleaseChannel.BETA -> {
                if (isCurrentBuildNightly) {
                    true
                } else {
                    isNewerVersion(latestVersion, currentVersion)
                }
            }
        }
    }

    fun isNewerVersion(latest: String, current: String): Boolean {
        val latestClean = latest.replace("v", "")
        val currentClean = current.replace("v", "")

        val latestBase = latestClean.split("-")[0].split(".")
        val currentBase = currentClean.split("-")[0].split(".")
        val latestSuffix = latestClean.substringAfter("-", "")
        val currentSuffix = currentClean.substringAfter("-", "")

        val maxLength = maxOf(latestBase.size, currentBase.size)

        for (i in 0 until maxLength) {
            val latestNum = latestBase.getOrNull(i)?.toIntOrNull() ?: 0
            val currentNum = currentBase.getOrNull(i)?.toIntOrNull() ?: 0

            if (latestNum > currentNum) return true
            if (latestNum < currentNum) return false
        }

        // If numeric parts are equal, compare suffixes
        return when {
            // latest is stable (no suffix), current is pre-release (has suffix) -> latest is newer
            latestSuffix.isEmpty() && currentSuffix.isNotEmpty() -> true
            // latest is pre-release, current is stable -> latest is NOT newer
            latestSuffix.isNotEmpty() && currentSuffix.isEmpty() -> false
            // Both are pre-releases, compare alphabetically (simple rc1 vs rc2)
            latestSuffix.isNotEmpty() && currentSuffix.isNotEmpty() -> latestSuffix > currentSuffix
            // Both are stable and equal
            else -> false
        }
    }
}
