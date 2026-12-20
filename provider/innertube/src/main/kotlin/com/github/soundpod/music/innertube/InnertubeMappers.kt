package com.github.soundpod.music.innertube

import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.requests.LikeData
import com.github.soundpod.music.api.AlbumItem
import com.github.soundpod.music.api.ArtistItem
import com.github.soundpod.music.api.ArtistPage
import com.github.soundpod.music.api.BrowseTarget
import com.github.soundpod.music.api.ItemsPage
import com.github.soundpod.music.api.LikeStats
import com.github.soundpod.music.api.MediaRef
import com.github.soundpod.music.api.MusicItem
import com.github.soundpod.music.api.NextPage
import com.github.soundpod.music.api.PlaylistItem
import com.github.soundpod.music.api.PlaylistOrAlbumPage
import com.github.soundpod.music.api.RelatedPage
import com.github.soundpod.music.api.SongItem
import com.github.soundpod.music.api.Thumbnail
import com.github.soundpod.music.api.VideoItem
import com.github.innertube.models.Thumbnail as InnertubeThumbnail

internal fun InnertubeThumbnail.toDomain(): Thumbnail = Thumbnail(
    url = url,
    height = height,
    width = width,
)

internal fun NavigationEndpoint.Endpoint.Watch.toDomain(): BrowseTarget.Watch = BrowseTarget.Watch(
    videoId = videoId,
    playlistId = playlistId,
    params = params,
    index = index,
    playlistSetVideoId = playlistSetVideoId,
    musicVideoType = type,
)

internal fun NavigationEndpoint.Endpoint.WatchPlaylist.toDomain(): BrowseTarget.WatchPlaylist =
    BrowseTarget.WatchPlaylist(
        playlistId = playlistId,
        params = params,
    )

internal fun NavigationEndpoint.Endpoint.Browse.toDomain(): BrowseTarget.Browse =
    BrowseTarget.Browse(
        browseId = browseId,
        params = params,
        pageType = type,
    )

internal fun NavigationEndpoint.Endpoint.Search.toDomain(): BrowseTarget.Search =
    BrowseTarget.Search(
        query = query,
        params = params,
    )

internal fun Innertube.Info<NavigationEndpoint.Endpoint.Watch>.toWatchRef(): MediaRef<BrowseTarget.Watch> =
    MediaRef(
        name = name,
        target = endpoint?.toDomain(),
    )

internal fun Innertube.Info<NavigationEndpoint.Endpoint.Browse>.toBrowseRef(): MediaRef<BrowseTarget.Browse> =
    MediaRef(
        name = name,
        target = endpoint?.toDomain(),
    )

internal fun Innertube.SongItem.toDomain(): SongItem = SongItem(
    info = info?.toWatchRef(),
    authors = authors?.map { it.toBrowseRef() },
    album = album?.toBrowseRef(),
    durationText = durationText,
    thumbnail = thumbnail?.toDomain(),
)

internal fun Innertube.VideoItem.toDomain(): VideoItem = VideoItem(
    info = info?.toWatchRef(),
    authors = authors?.map { it.toBrowseRef() },
    viewsText = viewsText,
    durationText = durationText,
    thumbnail = thumbnail?.toDomain(),
)

internal fun Innertube.AlbumItem.toDomain(): AlbumItem = AlbumItem(
    info = info?.toBrowseRef(),
    authors = authors?.map { it.toBrowseRef() },
    year = year,
    thumbnail = thumbnail?.toDomain(),
)

internal fun Innertube.ArtistItem.toDomain(): ArtistItem = ArtistItem(
    info = info?.toBrowseRef(),
    subscribersCountText = subscribersCountText,
    thumbnail = thumbnail?.toDomain(),
)

internal fun Innertube.PlaylistItem.toDomain(): PlaylistItem = PlaylistItem(
    info = info?.toBrowseRef(),
    channel = channel?.toBrowseRef(),
    songCount = songCount,
    thumbnail = thumbnail?.toDomain(),
)

internal fun <T : Innertube.Item, R : MusicItem> Innertube.ItemsPage<T>.toDomain(
    mapper: (T) -> R,
): ItemsPage<R> = ItemsPage(
    items = items?.map(mapper),
    continuation = continuation,
)

internal fun Innertube.ArtistPage.toDomain(): ArtistPage = ArtistPage(
    name = name,
    description = description,
    thumbnail = thumbnail?.toDomain(),
    shuffleTarget = shuffleEndpoint?.toDomain(),
    radioTarget = radioEndpoint?.toDomain(),
    songs = songs?.map { it.toDomain() },
    songsTarget = songsEndpoint?.toDomain(),
    albums = albums?.map { it.toDomain() },
    albumsTarget = albumsEndpoint?.toDomain(),
    singles = singles?.map { it.toDomain() },
    singlesTarget = singlesEndpoint?.toDomain(),
    playlists = playlists?.map { it.toDomain() },
    featuredPlaylists = featuredPlaylists?.map { it.toDomain() },
    relatedArtists = relatedArtists?.map { it.toDomain() },
)

internal fun Innertube.PlaylistOrAlbumPage.toDomain(): PlaylistOrAlbumPage = PlaylistOrAlbumPage(
    title = title,
    authors = authors?.map { it.toBrowseRef() },
    year = year,
    thumbnail = thumbnail?.toDomain(),
    url = url,
    songsPage = songsPage?.toDomain { it.toDomain() },
    otherVersions = otherVersions?.map { it.toDomain() },
    relatedAlbums = relatedAlbums?.map { it.toDomain() },
)

internal fun Innertube.NextPage.toDomain(): NextPage = NextPage(
    itemsPage = itemsPage?.toDomain { it.toDomain() },
    playlistId = playlistId,
    params = params,
    playlistSetVideoId = playlistSetVideoId,
)

internal fun Innertube.RelatedPage.toDomain(): RelatedPage = RelatedPage(
    songs = songs?.map { it.toDomain() },
    playlists = playlists?.map { it.toDomain() },
    albums = albums?.map { it.toDomain() },
    artists = artists?.map { it.toDomain() },
)

internal fun LikeData.toDomain(): LikeStats = LikeStats(
    likeCountIfIndifferent = likeCountIfIndifferent,
    likeCountIfLiked = likeCountIfLiked,
    likeCountIfDisliked = likeCountIfDisliked,
    expandedLikeCountIfIndifferent = expandedLikeCountIfIndifferent,
    expandedLikeCountIfLiked = expandedLikeCountIfLiked,
    expandedLikeCountIfDisliked = expandedLikeCountIfDisliked,
    likeCountNumber = likeCountNumber,
    likeCountIfLikedNumber = likeCountIfLikedNumber,
    likeCountIfDislikedNumber = likeCountIfDislikedNumber,
)
