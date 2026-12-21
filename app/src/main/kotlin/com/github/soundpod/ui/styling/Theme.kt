package com.github.soundpod.ui.styling

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.github.core.ui.BuiltInFontFamily.System
import com.github.core.ui.ColorMode
import com.github.core.ui.ColorSource
import com.github.core.ui.Darkness
import com.github.core.ui.LocalAppearance
import com.github.core.ui.appearance
import com.github.core.visuals.CoreBlurOverlayHost
import com.github.soundpod.enums.AccentColorMode
import com.github.soundpod.utils.accentColorModeKey
import com.github.soundpod.utils.customAccentColorKey
import com.github.soundpod.utils.defaultAccentColorArgb
import com.github.soundpod.utils.rememberPreference

private val PureBlackColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White
)

private val OffsetWhiteColorScheme = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    background = Color(0xFFF6F6F8),
    onBackground = Color.Black,
    surface = Color(0xFFF6F6F8),
    onSurface = Color.Black
)

private val MaterialDarkScheme = darkColorScheme(
    background = Color(0xFF121212),
    surface = Color(0xFF121212)
)

private val MaterialLightScheme = lightColorScheme(
    background = Color.White,
    surface = Color.White
)

@Composable
fun AppTheme(
    usePureBlack: Boolean = false,
    useMaterialNeutral: Boolean = false,
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current

    val defaultAccentMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AccentColorMode.System
    } else {
        AccentColorMode.Custom
    }
    val accentMode by rememberPreference(accentColorModeKey, defaultAccentMode)
    val customAccentColor by rememberPreference(customAccentColorKey, defaultAccentColorArgb)

    val baseColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        useMaterialNeutral && darkTheme -> MaterialDarkScheme
        useMaterialNeutral && !darkTheme -> MaterialLightScheme

        usePureBlack && darkTheme -> PureBlackColorScheme

        darkTheme -> PureBlackColorScheme
        else -> OffsetWhiteColorScheme
    }

    val materialAccentColor = if (
        accentMode == AccentColorMode.System &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        dynamicLightColorScheme(context).primary
    } else {
        null
    }

    val baseAppearance = appearance(
        source = if (materialAccentColor != null) ColorSource.MaterialYou else ColorSource.Default,
        mode = if (darkTheme) ColorMode.Dark else ColorMode.Light,
        darkness = if (usePureBlack && darkTheme) Darkness.AMOLED else Darkness.Normal,
        materialAccentColor = materialAccentColor,
        sampleBitmap = null,
        fontFamily = System,
        applyFontPadding = true,
        thumbnailRoundness = 8.dp
    )

    val appearance = remember(baseAppearance, accentMode, customAccentColor) {
        when (accentMode) {
            AccentColorMode.System -> baseAppearance
            AccentColorMode.Custom -> {
                val selectedColor = Color(customAccentColor)
                baseAppearance.copy(
                    colorPalette = baseAppearance.colorPalette.copy(
                        accent = selectedColor,
                        onAccent = if (selectedColor.luminance() > 0.5f) Color.Black else Color.White,
                        isDefault = customAccentColor == defaultAccentColorArgb
                    )
                )
            }
            AccentColorMode.Off -> {
                val textColor = baseAppearance.colorPalette.text
                baseAppearance.copy(
                    colorPalette = baseAppearance.colorPalette.copy(
                        accent = textColor,
                        onAccent = if (textColor.luminance() > 0.5f) Color.Black else Color.White,
                        isDefault = false
                    )
                )
            }
        }
    }

    CompositionLocalProvider(LocalAppearance provides appearance) {
        MaterialTheme(
            colorScheme = baseColorScheme,
            typography = Typography,
        ) {
            CoreBlurOverlayHost(content = content)
        }
    }

}
