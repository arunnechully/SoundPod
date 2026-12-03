package com.github.soundpod.enums

import androidx.annotation.StringRes
import com.github.soundpod.R

enum class DownloadQuality(@get:StringRes val resourceId: Int) {
    Low(R.string.download_quality_low),
    Medium(R.string.download_quality_medium),
    High(R.string.download_quality_high)
}
