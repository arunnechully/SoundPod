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
    Nightly(
        resourceId = R.string.update_channel_nightly
    );

    fun toApiChannel(): ReleaseChannel = when (this) {
        Stable -> ReleaseChannel.STABLE
        Nightly -> ReleaseChannel.NIGHTLY
    }
}
