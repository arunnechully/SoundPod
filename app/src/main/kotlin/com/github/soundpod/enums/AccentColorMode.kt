package com.github.soundpod.enums

import androidx.annotation.StringRes
import com.github.soundpod.R

enum class AccentColorMode(
    @get:StringRes val resourceId: Int
) {
    System(
        resourceId = R.string.System_default
    ),
    Custom(
        resourceId = R.string.custom
    ),
    Off(
        resourceId = R.string.off
    )
}
