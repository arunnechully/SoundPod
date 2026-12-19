package com.github.api

import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

object GitHub {
    val client = HttpClient {
        install(ContentNegotiation) {
            json(
                Json { ignoreUnknownKeys = true }
            )
        }
    }

    suspend fun getLastestRelease(channel: ReleaseChannel): Release? {
        return ReleaseService(client = client).getLatestRelease(channel)
    }

    suspend fun getLatestReleaseApkUrl(flavorName: String, channel: ReleaseChannel): String? {
        return ReleaseService(client = client).getLatestReleaseApkUrl(flavorName, channel)
    }
}