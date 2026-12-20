package com.github.innertube.requests

import com.github.innertube.Innertube
import com.github.innertube.models.Context
import com.github.innertube.models.Runs
import com.github.innertube.models.Thumbnail
import com.github.innertube.models.YouTubeClient
import com.github.innertube.utils.runCatchingNonCancellable
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.Serializable

@Serializable
data class AccountInfo(
    val name: String,
    val email: String? = null,
    val channelHandle: String? = null,
    val thumbnailUrl: String? = null,
)

@Serializable
private data class AccountMenuBody(
    val context: Context = YouTubeClient.WEB_REMIX.toContext(localized = true)
)

@Serializable
private data class AccountMenuResponse(
    val actions: List<Action>? = null
) {
    @Serializable
    data class Action(
        val openPopupAction: OpenPopupAction? = null
    )

    @Serializable
    data class OpenPopupAction(
        val popup: Popup? = null
    )

    @Serializable
    data class Popup(
        val multiPageMenuRenderer: MultiPageMenuRenderer? = null
    )

    @Serializable
    data class MultiPageMenuRenderer(
        val header: Header? = null
    )

    @Serializable
    data class Header(
        val activeAccountHeaderRenderer: ActiveAccountHeaderRenderer? = null
    )

    @Serializable
    data class ActiveAccountHeaderRenderer(
        val accountName: Runs? = null,
        val email: Runs? = null,
        val channelHandle: Runs? = null,
        val accountPhoto: ThumbnailsHolder? = null,
    )

    @Serializable
    data class ThumbnailsHolder(
        val thumbnails: List<Thumbnail>? = null
    )
}

suspend fun Innertube.accountMenu(): Result<AccountInfo?>? = runCatchingNonCancellable {
    if (!isLoggedIn) return@runCatchingNonCancellable null

    val response = client.post(ACCOUNT_MENU) {
        setBody(
            AccountMenuBody(
                context = YouTubeClient.WEB_REMIX.toContext(
                    localized = true,
                    gl = resolvedRegionCode(),
                    hl = resolvedLanguageCode(),
                    visitorData = visitorData
                )
            )
        )
    }.body<AccountMenuResponse>()

    val header = response.actions
        ?.firstNotNullOfOrNull { it.openPopupAction?.popup?.multiPageMenuRenderer?.header?.activeAccountHeaderRenderer }
        ?: return@runCatchingNonCancellable null

    val name = header.accountName?.text?.trim()?.takeIf { it.isNotEmpty() }
        ?: return@runCatchingNonCancellable null

    val avatar = header.accountPhoto?.thumbnails
        ?.maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
        ?.url

    AccountInfo(
        name = name,
        email = header.email?.text?.trim()?.takeIf { it.isNotEmpty() },
        channelHandle = header.channelHandle?.text?.trim()?.takeIf { it.isNotEmpty() },
        thumbnailUrl = avatar,
    )
}
