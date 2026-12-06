package com.github.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header

class ReleaseService(
    private val client: HttpClient
) {
    suspend fun getReleases(): List<Release> {
        return try {
            val response =
                client.get("https://api.github.com/repos/arunnechully/SoundPod/releases") {
                    header("X-GitHub-Api-Version", "2022-11-28")
                }
            response.body()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isNightlyRelease(release: Release): Boolean {
        return release.tagName.startsWith("nightly", ignoreCase = true) ||
            release.assets.any {
                it.name.contains("nightly", ignoreCase = true) &&
                    it.name.endsWith(".apk", ignoreCase = true)
            }
    }

    suspend fun getLatestRelease(channel: ReleaseChannel): Release? {
        val releases = getReleases()
        return releases.firstOrNull { release ->
            if (release.draft) return@firstOrNull false
            when (channel) {
                ReleaseChannel.STABLE -> !release.prerelease && !isNightlyRelease(release)
                ReleaseChannel.BETA -> !isNightlyRelease(release)
                ReleaseChannel.NIGHTLY -> isNightlyRelease(release)
            }
        }
    }

    suspend fun getLatestReleaseApkUrl(flavorName: String, channel: ReleaseChannel): String? {
        val latestRelease = getLatestRelease(channel) ?: return null

        val matchedAsset = latestRelease.assets.find { asset ->
            asset.name.contains(flavorName, ignoreCase = true) &&
                asset.name.endsWith(".apk", ignoreCase = true)
        } ?: latestRelease.assets.firstOrNull { asset ->
            asset.name.endsWith(".apk", ignoreCase = true)
        }

        return matchedAsset?.browserDownloadUrl
    }

    suspend fun getLatestReleaseApkUrl(flavorName: String, includePrerelease: Boolean = false): String? {
        val channel = if (includePrerelease) ReleaseChannel.BETA else ReleaseChannel.STABLE
        return getLatestReleaseApkUrl(flavorName, channel)
    }
}