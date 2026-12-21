package com.github.soundpod.utils

import com.github.innertube.Innertube
import com.github.innertube.models.NavigationEndpoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException

class PlaylistMixUtilsTest {

    private fun song(id: String) = Innertube.SongItem(
        info = Innertube.Info(
            name = "Song $id",
            endpoint = NavigationEndpoint.Endpoint.Watch(videoId = id)
        ),
        authors = null,
        album = null,
        durationText = null,
        thumbnail = null
    )

    private fun page(items: List<Innertube.SongItem>, continuation: String?) =
        Innertube.PlaylistOrAlbumPage(
            title = "Test",
            authors = null,
            year = null,
            thumbnail = null,
            url = null,
            songsPage = Innertube.ItemsPage(items = items, continuation = continuation),
            otherVersions = null,
            relatedAlbums = null
        )

    @Test
    fun `isMixBrowseId identifies dynamic mixes and excludes curated or user playlists`() {
        assertTrue("RDMM".isMixBrowseId())
        assertTrue("VLRDMM".isMixBrowseId())
        assertTrue("RDATg8k_example".isMixBrowseId())
        assertTrue("VLRDTMAK5uy_kset8DisdE7LSD4TNjEVvrKRTmG7a56sY".isMixBrowseId())
        assertTrue("RDEM12345".isMixBrowseId())
        assertTrue("https://music.youtube.com/playlist?list=RDAT123".isMixBrowseId())

        assertFalse("RDCLAK5uy_curatedPlaylist".isMixBrowseId())
        assertFalse("VLRDCLAK5uy_curatedPlaylist".isMixBrowseId())
        assertFalse("PL123456".isMixBrowseId())
        assertFalse("VLPL123456".isMixBrowseId())
        assertFalse("OLAK5uy_album".isMixBrowseId())
        assertFalse("VLLM".isMixBrowseId())
        assertFalse((null as String?).isMixBrowseId())
        assertFalse("   ".isMixBrowseId())
    }

    @Test
    fun `completeSongsPages stops when continuation returns null result`() = runBlocking {
        var calls = 0
        val completed = page(listOf(song("s1")), continuation = "token_1")
            .completeSongsPages(
                maxPages = 10,
                fetchContinuation = {
                    calls++
                    Result.success(null)
                }
            )

        assertEquals(1, calls)
        assertEquals(listOf("s1"), completed.songsPage?.items?.map { it.key })
    }

    @Test
    fun `completeSongsPages stops on repeated continuation token`() = runBlocking {
        var calls = 0
        val completed = page(listOf(song("s1")), continuation = "token_loop")
            .completeSongsPages(
                maxPages = 10,
                fetchContinuation = { token ->
                    calls++
                    Result.success(
                        Innertube.ItemsPage(
                            items = listOf(song("s2")),
                            continuation = token
                        )
                    )
                }
            )

        assertEquals(1, calls)
        assertEquals(listOf("s1", "s2"), completed.songsPage?.items?.map { it.key })
    }

    @Test
    fun `completeSongsPages caps unbounded continuation streams at maxPages`() = runBlocking {
        var calls = 0
        val completed = page(listOf(song("s0")), continuation = "token_1")
            .completeSongsPages(
                maxPages = 3,
                fetchContinuation = { token ->
                    calls++
                    val index = token.substringAfter("token_").toInt()
                    Result.success(
                        Innertube.ItemsPage(
                            items = listOf(song("s$index")),
                            continuation = "token_${index + 1}"
                        )
                    )
                }
            )

        assertEquals(3, calls)
        assertEquals(listOf("s0", "s1", "s2", "s3"), completed.songsPage?.items?.map { it.key })
    }

    @Test
    fun `completeSongsPages fetches all pages for finite playlist and deduplicates songs`() =
        runBlocking {
            val completed = page(listOf(song("s1")), continuation = "token_1")
                .completeSongsPages(
                    maxPages = 10,
                    fetchContinuation = { token ->
                        when (token) {
                            "token_1" -> Result.success(
                                Innertube.ItemsPage(
                                    items = listOf(song("s1"), song("s2")),
                                    continuation = "token_2"
                                )
                            )

                            "token_2" -> Result.success(
                                Innertube.ItemsPage(items = listOf(song("s3")), continuation = null)
                            )

                            else -> Result.success(null)
                        }
                    }
                )

            assertEquals(listOf("s1", "s2", "s3"), completed.songsPage?.items?.map { it.key })
            assertEquals(null, completed.songsPage?.continuation)
        }

    @Test
    fun `isNetworkError detects direct and wrapped network exceptions`() {
        assertTrue(IOException("offline").isNetworkError())
        assertTrue(UnknownHostException("music.youtube.com").isNetworkError())
        assertTrue(UnresolvedAddressException().isNetworkError())
        assertTrue(IllegalStateException("wrapped", UnknownHostException()).isNetworkError())
        assertFalse(IllegalStateException("other").isNetworkError())
        assertFalse((null as Throwable?).isNetworkError())
    }
}
