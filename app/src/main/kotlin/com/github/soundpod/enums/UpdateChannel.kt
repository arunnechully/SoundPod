package com.github.soundpod.enums

import androidx.annotation.StringRes
import com.github.api.ReleaseChannel
import com.github.soundpod.R

enum class UpdateChannel(
    @get:StringRes val resourceId: Int
) {
    Stable(
        resourceId = R.string.update_channel_stable
    ),
    Beta(
        resourceId = R.string.update_channel_beta
    ),
    Nightly(
        resourceId = R.string.update_channel_nightly
    );

    fun toApiChannel(): ReleaseChannel = when (this) {
        Stable -> ReleaseChannel.STABLE
        Beta -> ReleaseChannel.BETA
        Nightly -> ReleaseChannel.NIGHTLY
    }
}
