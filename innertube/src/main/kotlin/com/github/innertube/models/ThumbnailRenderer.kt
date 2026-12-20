package com.github.innertube.models

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ThumbnailRenderer(
    @JsonNames("croppedSquareThumbnailRenderer")
    val musicThumbnailRenderer: MusicThumbnailRenderer? = null
) {
    val bestThumbnail: Thumbnail?
        get() = musicThumbnailRenderer?.thumbnail?.bestThumbnail

    @Serializable
    data class MusicThumbnailRenderer(
        val thumbnail: Thumbnail? = null
    ) {
        @Serializable
        data class Thumbnail(
            val thumbnails: List<com.github.innertube.models.Thumbnail>? = null
        ) {
            val bestThumbnail: com.github.innertube.models.Thumbnail?
                get() = thumbnails?.lastOrNull()
        }
    }
}
