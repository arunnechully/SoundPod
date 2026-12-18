package com.github.innertube.models

import kotlinx.serialization.Serializable

@Serializable
data class Thumbnail(
    val url: String,
    val height: Int?,
    val width: Int?
) {
    fun size(size: Int): String = resizeUrl(url, size)

    companion object {
        private val YT_IMG_QUALITY_REGEX =
            Regex("/(default|mqdefault|hqdefault|sddefault|maxresdefault|hq720)\\.jpg")

        fun isYtImgUrl(url: String): Boolean = url.contains("i.ytimg.com")

        fun isGoogleImageUrl(url: String): Boolean =
            url.contains("googleusercontent.com") || url.contains("ggpht.com")

        fun resizeUrl(url: String, size: Int): String {
            if (size <= 0) return url

            return when {
                isYtImgUrl(url) -> {
                    val quality = when {
                        size <= 120 -> "default.jpg"
                        size <= 320 -> "mqdefault.jpg"
                        size <= 480 -> "hqdefault.jpg"
                        size <= 640 -> "sddefault.jpg"
                        else -> "maxresdefault.jpg"
                    }
                    url.replace(YT_IMG_QUALITY_REGEX, "/$quality")
                }

                isGoogleImageUrl(url) -> {
                    val cleanUrl = url.substringBefore("=")
                    "$cleanUrl=w$size-h$size-p-l100-rj"
                }

                else -> url
            }
        }
    }
}

fun String?.thumbnail(size: Int): String? = this?.let { Thumbnail.resizeUrl(it, size) }
