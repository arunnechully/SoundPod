package com.github.innertube.utils

import com.github.innertube.Innertube
import com.github.innertube.models.MusicResponsiveListItemRenderer
import com.github.innertube.models.NavigationEndpoint

fun Innertube.SongItem.Companion.from(renderer: MusicResponsiveListItemRenderer): Innertube.SongItem? {
    val titleRun = renderer
        .flexColumns
        .getOrNull(0)
        ?.musicResponsiveListItemFlexColumnRenderer
        ?.text
        ?.runs
        ?.getOrNull(0)

    val titleWatchEndpoint = titleRun?.navigationEndpoint?.watchEndpoint
    val rawInfo = if (titleWatchEndpoint != null) {
        Innertube.Info(
            name = Innertube.Info.cleanName(titleRun.text),
            endpoint = titleWatchEndpoint
        )
    } else null

    val videoId = rawInfo?.endpoint?.videoId
        ?: renderer.navigationEndpoint?.watchEndpoint?.videoId
        ?: renderer.playlistItemData?.videoId

    if (videoId == null) return null

    val info = if (rawInfo?.endpoint?.videoId != null) {
        rawInfo
    } else {
        Innertube.Info(
            name = Innertube.Info.cleanName(titleRun?.text) ?: "",
            endpoint = NavigationEndpoint.Endpoint.Watch(videoId = videoId)
        )
    }

    return Innertube.SongItem(
        info = info,
        authors = renderer
            .flexColumns
            .getOrNull(1)
            ?.musicResponsiveListItemFlexColumnRenderer
            ?.text
            ?.runs
            ?.map { run ->
                Innertube.Info<NavigationEndpoint.Endpoint.Browse>(
                    name = Innertube.Info.cleanName(run.text),
                    endpoint = run.navigationEndpoint?.browseEndpoint
                )
            }
            ?.takeIf(List<Any>::isNotEmpty),
        durationText = renderer
            .fixedColumns
            ?.getOrNull(0)
            ?.musicResponsiveListItemFlexColumnRenderer
            ?.text
            ?.runs
            ?.getOrNull(0)
            ?.text,
        album = renderer
            .flexColumns
            .getOrNull(2)
            ?.musicResponsiveListItemFlexColumnRenderer
            ?.text
            ?.runs
            ?.firstOrNull()
            ?.let { run ->
                Innertube.Info<NavigationEndpoint.Endpoint.Browse>(
                    name = Innertube.Info.cleanName(run.text),
                    endpoint = run.navigationEndpoint?.browseEndpoint
                )
            },
        thumbnail = renderer.thumbnail?.bestThumbnail
    )
}
