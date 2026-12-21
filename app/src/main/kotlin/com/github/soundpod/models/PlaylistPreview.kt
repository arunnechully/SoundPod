package com.github.soundpod.models

import androidx.compose.runtime.Immutable
import com.github.soundpod.utils.isMixBrowseId

@Immutable
data class PlaylistPreview(
    val id: Long,
    val name: String,
    val songCount: Int,
    val thumbnails: List<String?> = emptyList(),
    val browseId: String? = null
) {
    val playlist by lazy {
        Playlist(
            id = id,
            name = name,
            browseId = browseId
        )
    }

    val isOnlineMix: Boolean
        get() = browseId.isMixBrowseId()
}
