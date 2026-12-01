package com.github.soundpod.ui.screens.settings.subscreen

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonColors
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.enums.AccentColorMode
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.utils.accentColorModeKey
import com.github.soundpod.utils.customAccentColorKey
import com.github.soundpod.utils.defaultAccentColorArgb
import com.github.soundpod.utils.maxSavedAccentColors
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.savedAccentColorsKey
import java.util.Locale

private val DefaultAccentColorPresets = listOf(
    Color(defaultAccentColorArgb),
    Color(0xFF42A5F5),
    Color(0xFF66BB6A),
)

private fun parseSavedColors(raw: String): List<Int> {
    if (raw.isBlank()) return emptyList()
    return raw.split(",")
        .mapNotNull { it.trim().toIntOrNull() }
        .distinct()
        .take(maxSavedAccentColors)
}

private fun encodeSavedColors(colors: List<Int>): String =
    colors.distinct().take(maxSavedAccentColors).joinToString(",")

@Composable
fun AccentColorSettingsContent() {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val (colorPalette) = LocalAppearance.current

    val defaultAccentMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        AccentColorMode.System
    } else {
        AccentColorMode.Custom
    }

    var accentColorMode by rememberPreference(accentColorModeKey, defaultAccentMode)
    var customAccentColor by rememberPreference(customAccentColorKey, defaultAccentColorArgb)
    var savedAccentColorsRaw by rememberPreference(savedAccentColorsKey, "")
    var showAddColorDialog by remember { mutableStateOf(false) }

    val savedColorInts = remember(savedAccentColorsRaw) {
        parseSavedColors(savedAccentColorsRaw)
    }

    val initialHsv = remember {
        FloatArray(3).also { android.graphics.Color.colorToHSV(customAccentColor, it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var brightness by remember { mutableFloatStateOf(initialHsv[2]) }

    LaunchedEffect(customAccentColor) {
        if (Color.hsv(hue, saturation, brightness).toArgb() != customAccentColor) {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(customAccentColor, hsv)
            hue = hsv[0]
            saturation = hsv[1]
            brightness = hsv[2]
        }
    }

    val currentCustomColor = Color.hsv(hue, saturation, brightness)

    val systemWallpaperColor = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dynamicLightColorScheme(context).primary
        } else {
            null
        }
    }

    val effectiveMode = if (
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
        accentColorMode == AccentColorMode.System
    ) {
        AccentColorMode.Custom
    } else {
        accentColorMode
    }

    val defaultPresetArgbs = remember { DefaultAccentColorPresets.map { it.toArgb() } }

    fun savePreferredColor(colorArgb: Int) {
        accentColorMode = AccentColorMode.Custom
        customAccentColor = colorArgb
        if (colorArgb !in defaultPresetArgbs &&
            colorArgb !in savedColorInts &&
            savedColorInts.size < maxSavedAccentColors
        ) {
            savedAccentColorsRaw = encodeSavedColors(savedColorInts + colorArgb)
        }
    }

    if (showAddColorDialog) {
        AddAccentColorDialog(
            initialColor = currentCustomColor,
            onDismiss = { showAddColorDialog = false },
            onSave = { pickedColor ->
                savePreferredColor(pickedColor.toArgb())
                showAddColorDialog = false
            },
        )
    }

    Column {
        SettingsGroup(
            title = stringResource(id = R.string.style)
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AccentOptionItem(
                    title = stringResource(id = R.string.System_default),
                    description = stringResource(id = R.string.dynamic_colors),
                    previewColor = systemWallpaperColor ?: Color(defaultAccentColorArgb),
                    selected = effectiveMode == AccentColorMode.System,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        accentColorMode = AccentColorMode.System
                    }
                )
            }

            AccentOptionItem(
                title = stringResource(id = R.string.custom),
                description = stringResource(id = R.string.accent_color_discription),
                previewColor = currentCustomColor,
                selected = effectiveMode == AccentColorMode.Custom,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    accentColorMode = AccentColorMode.Custom
                }
            )

            AccentOptionItem(
                title = stringResource(id = R.string.off),
                description = stringResource(id = R.string.off_description),
                previewColor = colorPalette.text,
                selected = effectiveMode == AccentColorMode.Off,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    accentColorMode = AccentColorMode.Off
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        SettingsGroup(
            title = stringResource(id = R.string.presets)
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .alpha(if (effectiveMode == AccentColorMode.Custom) 1f else 0.75f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DefaultAccentColorPresets.forEach { preset ->
                    val isSelected = effectiveMode == AccentColorMode.Custom &&
                        customAccentColor == preset.toArgb()

                    Box(
                        modifier = Modifier
                            .size(46.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(preset)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) colorPalette.text else colorPalette.text.copy(alpha = 0.2f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    accentColorMode = AccentColorMode.Custom
                                    customAccentColor = preset.toArgb()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = if (preset.luminance() > 0.5f) Color.Black else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                savedColorInts.forEach { savedArgb ->
                    val savedColor = Color(savedArgb)
                    val isSelected = effectiveMode == AccentColorMode.Custom &&
                        customAccentColor == savedArgb

                    Box(
                        modifier = Modifier.size(46.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(savedColor)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) colorPalette.text else colorPalette.text.copy(alpha = 0.2f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    accentColorMode = AccentColorMode.Custom
                                    customAccentColor = savedArgb
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = if (savedColor.luminance() > 0.5f) Color.Black else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(colorPalette.boxColor)
                                .border(1.dp, colorPalette.text.copy(alpha = 0.35f), CircleShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    savedAccentColorsRaw = encodeSavedColors(savedColorInts - savedArgb)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                tint = colorPalette.text,
                                modifier = Modifier.size(10.dp)
                            )
                        }
                    }
                }

                if (savedColorInts.size < maxSavedAccentColors) {
                    Box(
                        modifier = Modifier.size(46.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(colorPalette.glass)
                                .border(
                                    width = 1.dp,
                                    color = colorPalette.text.copy(alpha = 0.25f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showAddColorDialog = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.add),
                                contentDescription = stringResource(id = R.string.add),
                                tint = colorPalette.text,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = effectiveMode == AccentColorMode.Custom,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column {
                Spacer(modifier = Modifier.height(8.dp))

                SettingsGroup(
                    title = stringResource(id = R.string.custom)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val canSaveCurrentColor = customAccentColor !in defaultPresetArgbs &&
                            customAccentColor !in savedColorInts &&
                            savedColorInts.size < maxSavedAccentColors

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(id = R.string.accent_color),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colorPalette.text
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (canSaveCurrentColor) {
                                    TextButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            savePreferredColor(customAccentColor)
                                        }
                                    ) {
                                        Text(
                                            text = stringResource(id = R.string.save),
                                            color = colorPalette.accent
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(currentCustomColor)
                                        .border(1.dp, colorPalette.text.copy(alpha = 0.25f), CircleShape)
                                )
                                Text(
                                    text = String.format(Locale.US, "#%06X", 0xFFFFFF and currentCustomColor.toArgb()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colorPalette.text
                                )
                            }
                        }

                        ColorGradientSlider(
                            label = stringResource(id = R.string.hue),
                            value = hue,
                            valueRange = 0f..360f,
                            onValueChange = {
                                hue = it
                                customAccentColor = Color.hsv(hue, saturation, brightness).toArgb()
                            },
                            gradientColors = listOf(
                                Color.Red,
                                Color.Yellow,
                                Color.Green,
                                Color.Cyan,
                                Color.Blue,
                                Color.Magenta,
                                Color.Red
                            ),
                            thumbColor = currentCustomColor
                        )

                        ColorGradientSlider(
                            label = stringResource(id = R.string.saturation),
                            value = saturation,
                            valueRange = 0f..1f,
                            onValueChange = {
                                saturation = it
                                customAccentColor = Color.hsv(hue, saturation, brightness).toArgb()
                            },
                            gradientColors = listOf(
                                Color.hsv(hue, 0f, brightness),
                                Color.hsv(hue, 1f, brightness)
                            ),
                            thumbColor = currentCustomColor
                        )

                        ColorGradientSlider(
                            label = stringResource(id = R.string.brightness),
                            value = brightness,
                            valueRange = 0f..1f,
                            onValueChange = {
                                brightness = it
                                customAccentColor = Color.hsv(hue, saturation, brightness).toArgb()
                            },
                            gradientColors = listOf(
                                Color.Black,
                                Color.hsv(hue, saturation, 1f)
                            ),
                            thumbColor = currentCustomColor
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(48.dp))
    }
}

@Composable
private fun AddAccentColorDialog(
    initialColor: Color,
    onDismiss: () -> Unit,
    onSave: (Color) -> Unit,
) {
    val colorPalette = LocalAppearance.current.colorPalette
    val initialHsv = remember(initialColor) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var brightness by remember { mutableFloatStateOf(initialHsv[2]) }

    val pickedColor = Color.hsv(hue, saturation, brightness)

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            color = colorPalette.boxColor,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(id = R.string.add_custom),
                        style = MaterialTheme.typography.titleLarge,
                        color = colorPalette.text
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(pickedColor)
                                .border(1.dp, colorPalette.text.copy(alpha = 0.25f), CircleShape)
                        )
                        Text(
                            text = String.format(Locale.US, "#%06X", 0xFFFFFF and pickedColor.toArgb()),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = colorPalette.text
                        )
                    }
                }

                ColorGradientSlider(
                    label = stringResource(id = R.string.hue),
                    value = hue,
                    valueRange = 0f..360f,
                    onValueChange = { hue = it },
                    gradientColors = listOf(
                        Color.Red,
                        Color.Yellow,
                        Color.Green,
                        Color.Cyan,
                        Color.Blue,
                        Color.Magenta,
                        Color.Red
                    ),
                    thumbColor = pickedColor
                )

                ColorGradientSlider(
                    label = stringResource(id = R.string.saturation),
                    value = saturation,
                    valueRange = 0f..1f,
                    onValueChange = { saturation = it },
                    gradientColors = listOf(
                        Color.hsv(hue, 0f, brightness),
                        Color.hsv(hue, 1f, brightness)
                    ),
                    thumbColor = pickedColor
                )

                ColorGradientSlider(
                    label = stringResource(id = R.string.brightness),
                    value = brightness,
                    valueRange = 0f..1f,
                    onValueChange = { brightness = it },
                    gradientColors = listOf(
                        Color.Black,
                        Color.hsv(hue, saturation, 1f)
                    ),
                    thumbColor = pickedColor
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(id = R.string.cancel),
                            color = colorPalette.text
                        )
                    }
                    TextButton(onClick = { onSave(pickedColor) }) {
                        Text(
                            text = stringResource(id = R.string.save),
                            color = colorPalette.text
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccentOptionItem(
    title: String,
    description: String,
    previewColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val (colorPalette) = LocalAppearance.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            colors = RadioButtonColors(
                selectedColor = colorPalette.accent,
                unselectedColor = colorPalette.iconColor,
                disabledSelectedColor = colorPalette.textDisabled,
                disabledUnselectedColor = colorPalette.textDisabled
            ),
            onClick = null
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colorPalette.text
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colorPalette.accent
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(previewColor)
                .border(1.dp, colorPalette.text.copy(alpha = 0.25f), CircleShape)
        )
    }
}

@Composable
private fun ColorGradientSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    gradientColors: List<Color>,
    thumbColor: Color
) {
    val colorPalette = LocalAppearance.current.colorPalette
    val sliderState = rememberSliderState(
        value = value,
        trackRange = valueRange
    )
    sliderState.value = value

    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colorPalette.textSecondary
        )
        Slider(
            state = sliderState,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            thumb = {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .background(thumbColor, CircleShape)
                        .border(2.dp, colorPalette.text, CircleShape)
                )
            },
            track = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(gradientColors))
                        .border(1.dp, colorPalette.text.copy(alpha = 0.2f), CircleShape)
                )
            },
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent
            )
        )
    }
}
