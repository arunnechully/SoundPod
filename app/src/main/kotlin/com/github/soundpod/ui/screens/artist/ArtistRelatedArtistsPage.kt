package com.github.soundpod.ui.screens.artist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.github.innertube.Innertube
import com.github.soundpod.ui.items.ArtistItem
import com.github.soundpod.utils.filterUniqueArtists

@UnstableApi
@Composable
fun ArtistRelatedArtistsPage(
    artists: List<Innertube.ArtistItem>,
    onArtistClick: (String) -> Unit,
    playerPadding: Dp
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 100.dp),
        contentPadding = PaddingValues(
            start = 8.dp,
            end = 8.dp,
            bottom = 16.dp + playerPadding
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(
            items = artists.filterUniqueArtists(),
            key = { it.key }
        ) { artist ->
            ArtistItem(
                artist = artist,
                onClick = { onArtistClick(artist.key) }
            )
        }
    }
}
