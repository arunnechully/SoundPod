package com.github.soundpod.ui.screens.settings.subscreen

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.github.soundpod.R
import com.github.soundpod.enums.AppIconColor
import com.github.soundpod.enums.AppThemeColor
import com.github.soundpod.enums.ProgressBar
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.screens.settings.EnumValueSelectorSettingsEntry
import com.github.soundpod.ui.screens.settings.MultiSelectorSettingsEntry
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.utils.AppIconManager
import com.github.soundpod.utils.HomeStyle
import com.github.soundpod.utils.HomeTab
import com.github.soundpod.utils.PlayerLayout
import com.github.soundpod.utils.appIconColorKey
import com.github.soundpod.utils.appTheme
import com.github.soundpod.utils.homeStyleKey
import com.github.soundpod.utils.playerlayout
import com.github.soundpod.utils.progressBarStyle
import com.github.soundpod.utils.rememberPreference

@Composable
fun AppearanceSettingsContent(
    onAccentColorClick: () -> Unit,
    onBackgroundClick: () -> Unit
) {

    var appThemeColor by rememberPreference(appTheme, AppThemeColor.System)
    var appIconColor by rememberPreference(appIconColorKey, AppIconColor.System)
    var progressBarStyle by rememberPreference(progressBarStyle, ProgressBar.Default)
    var playerlayout by rememberPreference(playerlayout, PlayerLayout.SamsungMusic)
    var homeStyle by rememberPreference(homeStyleKey, HomeStyle.SoundPodHome)

    val homeTabsVisibility = HomeTab.entries.associateWith { tab ->
        rememberPreference(tab.key, tab.defaultEnabled)
    }

    SettingsGroup(
        title = stringResource(id = R.string.theme),
    ) {
        EnumValueSelectorSettingsEntry(
            title = stringResource(id = R.string.app_theme),
            selectedValue = appThemeColor,
            onValueSelected = { appThemeColor = it },
            icon = IconSource.Icon(painterResource(id = R.drawable.dark_mode)),
            valueText = { stringResource(it.resourceId) }
        )

        EnumValueSelectorSettingsEntry(
            title = stringResource(id = R.string.app_icon_color),
            selectedValue = appIconColor,
            onValueSelected = {
                appIconColor = it
                AppIconManager.scheduleApply(it)
            },
            icon = IconSource.Icon(painterResource(id = R.drawable.app_icon)),
            valueText = { stringResource(it.resourceId) }
        )

        SettingsColumn(
            icon = IconSource.Icon(painterResource(id = R.drawable.color_mode)),
            title = stringResource(id = R.string.accent_color),
            description = stringResource(id = R.string.accent_color_discription),
            onClick = onAccentColorClick,
        )
    }

    SettingsGroup(
        title = stringResource(id = R.string.player_style),
    ) {
        EnumValueSelectorSettingsEntry(
            title = stringResource(id = R.string.player_layout),
            selectedValue = playerlayout,
            onValueSelected = { playerlayout = it },
            icon = IconSource.Icon(painterResource(id = R.drawable.layout)),
            valueText = { stringResource(it.resourceId) }
        )
    }

    SettingsGroup {
        EnumValueSelectorSettingsEntry(
            title = stringResource(id = R.string.progress_bar_style),
            selectedValue = progressBarStyle,
            onValueSelected = { progressBarStyle = it },
            icon = IconSource.Icon(painterResource(id = R.drawable.wave)),
            valueText = { stringResource(it.resourceId) }
        )
        SettingsColumn(
            icon = IconSource.Vector(Icons.Default.BlurOn),
            title = stringResource(id = R.string.background_style),
            description = stringResource(id = R.string.background_style_discription),
            onClick = onBackgroundClick,
        )
    }

    SettingsGroup(
        title = stringResource(id = R.string.home_screen),
    ) {
        EnumValueSelectorSettingsEntry(
            title = stringResource(id = R.string.home_style),
            selectedValue = homeStyle,
            onValueSelected = {
                homeStyle = it
            },
            icon = IconSource.Icon(painterResource(id = R.drawable.interface_ui_tabs)),
            valueText = { stringResource(it.resourceId) }
        )
        MultiSelectorSettingsEntry(
            title = stringResource(id = R.string.home_screen),
            selectedValues = homeTabsVisibility.filter { it.value.value }.keys.toSet(),
            values = HomeTab.entries,
            onConfirm = { newSelected ->
                HomeTab.entries.forEach { tab ->
                    homeTabsVisibility[tab]?.value = newSelected.contains(tab)
                }
            },
            icon = IconSource.Icon(painterResource(id = R.drawable.tabs)),
            valueText = { stringResource(id = it.title) }
        )
    }
}
