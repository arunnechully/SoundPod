package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class LikeData(
    val likeCountIfIndifferent: String? = null,
    val likeCountIfLiked: String? = null,
    val likeCountIfDisliked: String? = null,
    val expandedLikeCountIfIndifferent: String? = null,
    val expandedLikeCountIfLiked: String? = null,
    val expandedLikeCountIfDisliked: String? = null,
    val likeCountNumber: Long? = null,
    val likeCountIfLikedNumber: Long? = null,
    val likeCountIfDislikedNumber: Long? = null
)

private const val LIKE_DATA_FIELD_MASK =
    "contents.twoColumnWatchNextResults.results.results.contents.videoPrimaryInfoRenderer" +
            ".videoActions.menuRenderer.topLevelButtons.segmentedLikeDislikeButtonViewModel" +
            ".likeButtonViewModel.likeButtonViewModel.toggleButtonViewModel.toggleButtonViewModel" +
            "(defaultButtonViewModel.buttonViewModel(title,accessibilityText)," +
            "toggledButtonViewModel.buttonViewModel(title,accessibilityText))," +
            "frameworkUpdates.entityBatchUpdate.mutations.payload.likeCountEntity"

private val EXACT_COUNT_REGEX = Regex("""\d[\d,.\s\u00A0\u202F]*""")

private fun parseExactCountFromAccessibility(text: String?): Pair<String, Long>? {
    if (text.isNullOrBlank()) return null
    val match = EXACT_COUNT_REGEX.find(text)?.value?.trim() ?: return null
    val digitsOnly = match.filter(Char::isDigit)
    val number = digitsOnly.toLongOrNull() ?: return null
    return match to number
}

private fun JsonObject.obj(key: String): JsonObject? =
    (this[key] as? JsonObject)

private fun JsonObject.arr(key: String): JsonArray? =
    (this[key] as? JsonArray)

private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

@Serializable
private data class LikeDataBody(
    val context: Context,
    val videoId: String
)

suspend fun Innertube.likeData(videoId: String): Result<LikeData?>? = runCatchingNonCancellable {
    if (videoId.isBlank()) return@runCatchingNonCancellable null

    val root = client.post("https://www.youtube.com$NEXT") {
        header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
        setBody(
            LikeDataBody(
                context = Context(
                    client = Context.Client(
                        clientName = "WEB",
                        clientVersion = "2.20260101.00.00",
                        userAgent = YouTubeClient.WEB_REMIX.userAgent,
                        gl = resolvedRegionCode(),
                        hl = "en",
                    )
                ),
                videoId = videoId
            )
        )
        mask(LIKE_DATA_FIELD_MASK)
    }.body<JsonObject>()

    // 1. Prefer legacy likeCountEntity if YouTube returns it
    val entity = root
        .obj("frameworkUpdates")
        ?.obj("entityBatchUpdate")
        ?.arr("mutations")
        ?.firstNotNullOfOrNull { element ->
            (element as? JsonObject)?.obj("payload")?.obj("likeCountEntity")
        }

    if (entity != null) {
        val indifferentText =
            entity.obj("likeCountIfIndifferent")?.str("content")?.takeIf { it.any(Char::isDigit) }
        val likedText =
            entity.obj("likeCountIfLiked")?.str("content")?.takeIf { it.any(Char::isDigit) }
        val dislikedText =
            entity.obj("likeCountIfDisliked")?.str("content")?.takeIf { it.any(Char::isDigit) }

        val indifferentNumber = entity.str("likeCountIfIndifferentNumber")?.toLongOrNull()
        val likedNumber = entity.str("likeCountIfLikedNumber")?.toLongOrNull()
        val dislikedNumber = entity.str("likeCountIfDislikedNumber")?.toLongOrNull()

        if (indifferentText != null || likedText != null || dislikedText != null || indifferentNumber != null) {
            return@runCatchingNonCancellable LikeData(
                likeCountIfIndifferent = indifferentText,
                likeCountIfLiked = likedText,
                likeCountIfDisliked = dislikedText,
                expandedLikeCountIfIndifferent = entity.obj("expandedLikeCountIfIndifferent")
                    ?.str("content")?.takeIf { it.any(Char::isDigit) },
                expandedLikeCountIfLiked = entity.obj("expandedLikeCountIfLiked")?.str("content")
                    ?.takeIf { it.any(Char::isDigit) },
                expandedLikeCountIfDisliked = entity.obj("expandedLikeCountIfDisliked")
                    ?.str("content")?.takeIf { it.any(Char::isDigit) },
                likeCountNumber = indifferentNumber,
                likeCountIfLikedNumber = likedNumber,
                likeCountIfDislikedNumber = dislikedNumber
            )
        }
    }

    // 2. Current YouTube WEB response: segmentedLikeDislikeButtonViewModel
    val toggle = root
        .obj("contents")
        ?.obj("twoColumnWatchNextResults")
        ?.obj("results")
        ?.obj("results")
        ?.arr("contents")
        ?.firstNotNullOfOrNull { item ->
            (item as? JsonObject)
                ?.obj("videoPrimaryInfoRenderer")
                ?.obj("videoActions")
                ?.obj("menuRenderer")
                ?.arr("topLevelButtons")
                ?.firstNotNullOfOrNull { btn ->
                    (btn as? JsonObject)
                        ?.obj("segmentedLikeDislikeButtonViewModel")
                        ?.obj("likeButtonViewModel")
                        ?.obj("likeButtonViewModel")
                        ?.obj("toggleButtonViewModel")
                        ?.obj("toggleButtonViewModel")
                }
        } ?: return@runCatchingNonCancellable null

    val defaultBtn = toggle.obj("defaultButtonViewModel")?.obj("buttonViewModel")
    val toggledBtn = toggle.obj("toggledButtonViewModel")?.obj("buttonViewModel")

    val indifferentText = defaultBtn?.str("title")?.takeIf { it.any(Char::isDigit) }
    val likedText = toggledBtn?.str("title")?.takeIf { it.any(Char::isDigit) } ?: indifferentText
    val exactDefault = parseExactCountFromAccessibility(defaultBtn?.str("accessibilityText"))
    val exactToggled = parseExactCountFromAccessibility(toggledBtn?.str("accessibilityText"))

    val indifferentNumber = exactDefault?.second
    val likedNumber = exactToggled?.second ?: indifferentNumber?.plus(1L)

    if (indifferentText == null && likedText == null && indifferentNumber == null) {
        return@runCatchingNonCancellable null
    }

    LikeData(
        likeCountIfIndifferent = indifferentText ?: indifferentNumber?.toString(),
        likeCountIfLiked = likedText ?: likedNumber?.toString(),
        likeCountIfDisliked = indifferentText ?: indifferentNumber?.toString(),
        expandedLikeCountIfIndifferent = exactDefault?.first,
        expandedLikeCountIfLiked = exactToggled?.first ?: exactDefault?.first,
        expandedLikeCountIfDisliked = exactDefault?.first,
        likeCountNumber = indifferentNumber,
        likeCountIfLikedNumber = likedNumber,
        likeCountIfDislikedNumber = indifferentNumber,
    )
}
