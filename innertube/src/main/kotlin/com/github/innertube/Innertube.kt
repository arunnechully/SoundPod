@file:Suppress("SpellCheckingInspection")

package com.github.innertube

import com.github.innertube.models.NavigationEndpoint
import com.github.innertube.models.Runs
import com.github.innertube.models.Thumbnail
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.brotli
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.TimeZone
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

object Innertube {

    var visitorData: String? = null
        set(value) {
            field = value
            onVisitorDataChanged?.invoke(value)
        }

    var onVisitorDataChanged: ((String?) -> Unit)? = null

    @Volatile
    var signatureTimestamp: Int? = null

    @Volatile
    var signatureTimestampAtMs: Long = 0L
    var onSignatureTimestampChanged: ((Int, Long) -> Unit)? = null
    var cookies: String? = null
    var authUser: String? = null
    var dataSyncId: String? = null
    var pageId: String? = null
    var apiKey: String = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"
    var regionCode: String? = null

    val isLoggedIn: Boolean
        get() = hasAuthCookies(cookies)

    fun parseCookieMap(cookieHeader: String?): Map<String, String> {
        if (cookieHeader.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        cookieHeader.split(';').forEach { part ->
            val trimmed = part.trim()
            val eqIndex = trimmed.indexOf('=')
            if (eqIndex > 0) {
                val name = trimmed.substring(0, eqIndex).trim()
                val value = trimmed.substring(eqIndex + 1).trim()
                if (name.isNotEmpty()) {
                    result[name] = value
                }
            }
        }
        return result
    }

    fun hasAuthCookies(cookieHeader: String?): Boolean {
        val map = parseCookieMap(cookieHeader)
        val hasSapisid = !map["SAPISID"].isNullOrBlank() ||
                !map["__Secure-1PAPISID"].isNullOrBlank() ||
                !map["__Secure-3PAPISID"].isNullOrBlank()
        val hasLoginInfo = !map["LOGIN_INFO"].isNullOrBlank()
        return hasSapisid && hasLoginInfo
    }

    private val TIMEZONE_COUNTRY_FALLBACKS = mapOf(
        "Asia/Kolkata" to "IN",
        "Asia/Calcutta" to "IN",
        "Asia/Karachi" to "PK",
        "Asia/Dhaka" to "BD",
        "Asia/Colombo" to "LK",
        "Asia/Kathmandu" to "NP",
        "Asia/Katmandu" to "NP",
        "Asia/Dubai" to "AE",
        "Asia/Riyadh" to "SA",
        "Asia/Qatar" to "QA",
        "Asia/Kuwait" to "KW",
        "Asia/Muscat" to "OM",
        "Asia/Bahrain" to "BH",
        "Asia/Singapore" to "SG",
        "Asia/Kuala_Lumpur" to "MY",
        "Asia/Jakarta" to "ID",
        "Asia/Bangkok" to "TH",
        "Asia/Manila" to "PH",
        "Asia/Ho_Chi_Minh" to "VN",
        "Asia/Saigon" to "VN",
        "Asia/Tokyo" to "JP",
        "Asia/Seoul" to "KR",
        "Asia/Taipei" to "TW",
        "Asia/Hong_Kong" to "HK",
        "Europe/London" to "GB",
        "Europe/Paris" to "FR",
        "Europe/Berlin" to "DE",
        "Europe/Madrid" to "ES",
        "Europe/Rome" to "IT",
        "Europe/Amsterdam" to "NL",
        "Europe/Zurich" to "CH",
        "Europe/Stockholm" to "SE",
        "Europe/Oslo" to "NO",
        "Europe/Copenhagen" to "DK",
        "Europe/Helsinki" to "FI",
        "Europe/Warsaw" to "PL",
        "Europe/Moscow" to "RU",
        "Europe/Istanbul" to "TR",
        "Europe/Dublin" to "IE",
        "Europe/Lisbon" to "PT",
        "Europe/Vienna" to "AT",
        "Europe/Brussels" to "BE",
        "America/Toronto" to "CA",
        "America/Vancouver" to "CA",
        "America/Montreal" to "CA",
        "America/Mexico_City" to "MX",
        "America/Sao_Paulo" to "BR",
        "America/Argentina/Buenos_Aires" to "AR",
        "America/Bogota" to "CO",
        "America/Santiago" to "CL",
        "America/Lima" to "PE",
        "Australia/Sydney" to "AU",
        "Australia/Melbourne" to "AU",
        "Australia/Brisbane" to "AU",
        "Australia/Perth" to "AU",
        "Pacific/Auckland" to "NZ",
        "Africa/Johannesburg" to "ZA",
        "Africa/Cairo" to "EG",
        "Africa/Lagos" to "NG",
        "Africa/Nairobi" to "KE",
    )

    private fun String?.toValidIsoCountry(): String? {
        val trimmed = this?.trim()?.uppercase(Locale.ROOT) ?: return null
        return trimmed.takeIf { it.length == 2 && it[0] in 'A'..'Z' && it[1] in 'A'..'Z' }
    }

    fun resolvedRegionCode(): String {
        regionCode.toValidIsoCountry()?.let { return it }
        Locale.getDefault().country.toValidIsoCountry()?.let { return it }
        val tzId = TimeZone.getDefault().id
        TIMEZONE_COUNTRY_FALLBACKS[tzId]?.let { return it }
        if (tzId.startsWith("Australia/")) return "AU"
        return "US"
    }

    fun resolvedLanguageCode(): String {
        return when (val raw = Locale.getDefault().language.trim().lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> raw.takeIf { it.length in 2..3 && it.all(Char::isLetter) } ?: "en"
        }
    }

    val client = HttpClient(OkHttp) {
        expectSuccess = true

        engine {
            addInterceptor { chain ->
                val original = chain.request()
                val request = original.newBuilder()
                val isMusicHost = original.url.host.equals("music.youtube.com", ignoreCase = true)
                val origin = "https://${original.url.host}"
                if (isMusicHost) {
                    cookies?.takeIf { it.isNotBlank() }?.let { request.header("Cookie", it) }
                }
                visitorData?.takeIf { it.isNotBlank() }
                    ?.let { request.header("X-Goog-Visitor-Id", it) }
                if (original.header("Accept-Language") == null) {
                    val gl = resolvedRegionCode()
                    val hl = resolvedLanguageCode()
                    val acceptLanguage = if (hl == "en") {
                        "en-$gl,en;q=0.9"
                    } else {
                        "$hl-$gl,$hl;q=0.9,en;q=0.8"
                    }
                    request.addHeader("Accept-Language", acceptLanguage)
                }

                // Only attach YouTube Music session auth headers to music.youtube.com requests
                // so www.youtube.com calls (like anonymous like-count lookups) aren't rejected.
                if (isMusicHost) {
                    val authHeader = generateAuthHeader(cookies, origin = origin)
                    if (authHeader != null) {
                        request.header("Authorization", authHeader)
                        request.header("Origin", origin)
                        request.header("X-Origin", origin)
                        request.header(
                            "X-Goog-AuthUser",
                            authUser?.takeIf { it.isNotBlank() } ?: "0")
                        pageId?.takeIf { it.isNotBlank() }?.let {
                            request.header("X-Goog-PageId", it)
                        }
                    }
                }

                chain.proceed(request.build())
            }
        }

        install(HttpTimeout) {
            requestTimeoutMillis = 30.seconds.inWholeMilliseconds
            connectTimeoutMillis = 30.seconds.inWholeMilliseconds
            socketTimeoutMillis = 30.seconds.inWholeMilliseconds
        }

        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                explicitNulls = false
                encodeDefaults = true
                isLenient = true
                coerceInputValues = true
            })
        }

        install(ContentEncoding) {
            brotli()
            gzip()
            deflate()
        }

        defaultRequest {
            url(scheme = "https", host ="music.youtube.com") {
                contentType(ContentType.Application.Json)
                headers.append("X-Goog-Api-Key", apiKey)
                parameters.append("prettyPrint", "false")
            }
        }
    }

    fun generateAuthHeader(
        cookies: String?,
        origin: String = "https://music.youtube.com"
    ): String? {
        if (!hasAuthCookies(cookies)) return null
        val cookieMap = parseCookieMap(cookies)
        val timestamp = System.currentTimeMillis() / 1000
        val parts = mutableListOf<String>()

        val sapisid = cookieMap["SAPISID"]?.takeIf { it.isNotBlank() }
        val sapisid1p = cookieMap["__Secure-1PAPISID"]?.takeIf { it.isNotBlank() }
        val sapisid3p = cookieMap["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }

        (sapisid ?: sapisid3p)?.let { value ->
            parts.add("SAPISIDHASH ${timestamp}_${sha1("$timestamp $value $origin")}")
        }
        sapisid1p?.let { value ->
            parts.add("SAPISID1PHASH ${timestamp}_${sha1("$timestamp $value $origin")}")
        }
        sapisid3p?.let { value ->
            parts.add("SAPISID3PHASH ${timestamp}_${sha1("$timestamp $value $origin")}")
        }

        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    private fun sha1(input: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-1").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    @Serializable
    private data class VisitorDataResponse(
        val responseContext: ResponseContext
    ) {
        @Serializable
        data class ResponseContext(
            val visitorData: String
        )
    }

    suspend fun fetchVisitorData(): String? {
        return runCatching {
            client.post("https://music.youtube.com/youtubei/v1/music/get_search_suggestions") {
                setBody(
                    mapOf(
                        "context" to YouTubeClient.WEB_REMIX.toContext(
                            localized = false,
                            gl = resolvedRegionCode(),
                            hl = "en",
                            visitorData = null,
                        ),
                        "input" to "",
                    )
                )
            }.body<VisitorDataResponse>().responseContext.visitorData
        }.getOrNull()?.also {
            visitorData = it
        }
    }

    suspend fun waitForSession(timeoutMs: Long = 10000): Boolean {
        return visitorData != null || coroutineScope {
            val result = withTimeoutOrNull(timeoutMs.milliseconds) {
                if (visitorData == null) fetchVisitorData() else visitorData
            }
            result != null
        }
    }

    val hasRequiredTokens: Boolean
        get() = !visitorData.isNullOrBlank()

    internal const val ACCOUNT_MENU = "/youtubei/v1/account/account_menu"
    internal const val BROWSE = "/youtubei/v1/browse"
    internal const val LIKE = "/youtubei/v1/like/like"
    internal const val REMOVE_LIKE = "/youtubei/v1/like/removelike"
    internal const val SUBSCRIBE = "/youtubei/v1/subscription/subscribe"
    internal const val UNSUBSCRIBE = "/youtubei/v1/subscription/unsubscribe"
    internal const val NEXT = "/youtubei/v1/next"
    internal const val PLAYER = "/youtubei/v1/player"
    internal const val QUEUE = "/youtubei/v1/music/get_queue"
    internal const val SEARCH = "/youtubei/v1/search"
    internal const val SEARCH_SUGGESTIONS = "/youtubei/v1/music/get_search_suggestions"

    internal const val MUSIC_RESPONSIVE_LIST_ITEM_RENDERER_MASK =
        "musicResponsiveListItemRenderer(flexColumns,fixedColumns,thumbnail,navigationEndpoint)"
    internal const val MUSIC_TWO_ROW_ITEM_RENDERER_MASK =
        "musicTwoRowItemRenderer(thumbnailRenderer,title,subtitle,navigationEndpoint)"
    const val PLAYLIST_PANEL_VIDEO_RENDERER_MASK =
        "playlistPanelVideoRenderer(title,navigationEndpoint,longBylineText,shortBylineText,thumbnail,lengthText)"

    internal fun HttpRequestBuilder.mask(value: String = "*") =
        header("X-Goog-FieldMask", value)

    @Serializable
    data class Info<T : NavigationEndpoint.Endpoint>(
        val name: String?,
        val endpoint: T?
    ) {
        @Suppress("UNCHECKED_CAST")
        constructor(run: Runs.Run) : this(
            name = cleanName(run.text),
            endpoint = run.navigationEndpoint?.endpoint as T?
        )

        companion object {
            fun cleanName(name: String?): String? {
                if (name == null || name.lowercase(Locale.ROOT) == "null" || name.isBlank()) return null
                
                // Remove "- Topic", " - Topic", "(Topic)", " Topic", etc. with various hyphens
                val cleaned = name
                    .replace(Regex("[\\s\\-–—]+Topic$", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("[\\s\\-–—]*\\(?Topic\\)?\\s*$", RegexOption.IGNORE_CASE), "")
                    .trim()
                
                return if (cleaned.lowercase(Locale.ROOT) == "topic" || cleaned.isEmpty()) null else cleaned
            }
        }
    }

    @JvmInline
    value class SearchFilter(val value: String) {
        companion object {
            val Song = SearchFilter("EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
            val Video = SearchFilter("EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D")
            val Album = SearchFilter("EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D")
            val Artist = SearchFilter("EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D")
            val CommunityPlaylist = SearchFilter("EgeKAQQoAEABagoQAxAEEAoQCRAF")
            val FeaturedPlaylist = SearchFilter("EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ%3D")
        }
    }

    @Serializable
    sealed class Item {
        abstract val thumbnail: Thumbnail?
        abstract val key: String
    }

    @Serializable
    data class SongItem(
        val info: Info<NavigationEndpoint.Endpoint.Watch>?,
        val authors: List<Info<NavigationEndpoint.Endpoint.Browse>>?,
        val album: Info<NavigationEndpoint.Endpoint.Browse>?,
        val durationText: String?,
        override val thumbnail: Thumbnail?
    ) : Item() {
        override val key get() = info?.endpoint?.videoId ?: ""

        companion object
    }

    @Serializable
    data class VideoItem(
        val info: Info<NavigationEndpoint.Endpoint.Watch>?,
        val authors: List<Info<NavigationEndpoint.Endpoint.Browse>>?,
        val viewsText: String?,
        val durationText: String?,
        override val thumbnail: Thumbnail?
    ) : Item() {
        override val key get() = info?.endpoint?.videoId ?: ""

        val isOfficialMusicVideo: Boolean
            get() = info
                ?.endpoint
                ?.watchEndpointMusicSupportedConfigs
                ?.watchEndpointMusicConfig
                ?.musicVideoType == "MUSIC_VIDEO_TYPE_OMV"

        companion object
    }

    @Serializable
    data class AlbumItem(
        val info: Info<NavigationEndpoint.Endpoint.Browse>?,
        val authors: List<Info<NavigationEndpoint.Endpoint.Browse>>?,
        val year: String?,
        override val thumbnail: Thumbnail?
    ) : Item() {
        override val key get() = info?.endpoint?.browseId ?: ""

        companion object
    }

    @Serializable
    data class ArtistItem(
        val info: Info<NavigationEndpoint.Endpoint.Browse>?,
        val subscribersCountText: String?,
        override val thumbnail: Thumbnail?
    ) : Item() {
        override val key get() = info?.endpoint?.browseId ?: ""

        companion object
    }

    @Serializable
    data class PlaylistItem(
        val info: Info<NavigationEndpoint.Endpoint.Browse>?,
        val channel: Info<NavigationEndpoint.Endpoint.Browse>?,
        val songCount: Int?,
        override val thumbnail: Thumbnail?
    ) : Item() {
        override val key get() = info?.endpoint?.browseId ?: ""

        companion object
    }

    @Serializable
    data class ArtistPage(
        val name: String?,
        val description: String?,
        val thumbnail: Thumbnail?,
        val shuffleEndpoint: NavigationEndpoint.Endpoint.Watch?,
        val radioEndpoint: NavigationEndpoint.Endpoint.Watch?,
        val songs: List<SongItem>?,
        val songsEndpoint: NavigationEndpoint.Endpoint.Browse?,
        val albums: List<AlbumItem>?,
        val albumsEndpoint: NavigationEndpoint.Endpoint.Browse?,
        val singles: List<AlbumItem>?,
        val singlesEndpoint: NavigationEndpoint.Endpoint.Browse?,
        val playlists: List<PlaylistItem>?,
        val featuredPlaylists: List<PlaylistItem>?,
        val relatedArtists: List<ArtistItem>?
    )

    @Serializable
    data class PlaylistOrAlbumPage(
        val title: String?,
        val authors: List<Info<NavigationEndpoint.Endpoint.Browse>>?,
        val year: String?,
        val thumbnail: Thumbnail?,
        val url: String?,
        val songsPage: ItemsPage<SongItem>?,
        val otherVersions: List<AlbumItem>?,
        val relatedAlbums: List<AlbumItem>?
    )

    @Serializable
    data class NextPage(
        val itemsPage: ItemsPage<SongItem>?,
        val playlistId: String?,
        val params: String? = null,
        val playlistSetVideoId: String? = null
    )

    @Serializable
    data class RelatedPage(
        val songs: List<SongItem>? = null,
        val playlists: List<PlaylistItem>? = null,
        val albums: List<AlbumItem>? = null,
        val artists: List<ArtistItem>? = null,
    )

    @Serializable
    data class ItemsPage<T : Item>(
        val items: List<T>?,
        val continuation: String?
    )
}
