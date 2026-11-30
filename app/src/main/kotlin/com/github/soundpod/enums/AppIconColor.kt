package com.github.soundpod.enums

import androidx.annotation.StringRes
import com.github.soundpod.R

enum class AppIconColor(
    @get:StringRes val resourceId: Int,
) {
    Dark(
        resourceId = R.string.dark_icon,
    ),
    Light(
        resourceId = R.string.light_icon,
    ),
    System(
        resourceId = R.string.System_default,
    )
}
