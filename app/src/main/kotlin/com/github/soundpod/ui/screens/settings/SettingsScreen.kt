package com.github.soundpod.ui.screens.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.components.common.SettingsCard
import com.github.soundpod.ui.components.common.StaticScreenLayout
import com.github.soundpod.ui.navigation.SettingsDestinations
import com.github.soundpod.ui.screens.player.AddToListScreen
import com.github.soundpod.ui.screens.player.TrackDetails
import com.github.soundpod.ui.screens.settings.subscreen.AboutSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.AccentColorSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.AccountSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.AppearanceSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.BackgroundSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.BackupSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.BlacklistSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.DatabaseSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.MoreSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.PlayerSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.PrivacySettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.QuickPicksSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.SleepTimerSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.SongStatsSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.StorageSettingsContent
import com.github.soundpod.ui.screens.settings.subscreen.YouTubeLoginContent
import com.github.soundpod.viewmodels.SettingsViewModel

@Composable
fun SettingsScreen(
    screenId: String,
    onBackClick: () -> Unit,
    onOptionClick: (String) -> Unit
) {
    val title = when (screenId) {
        SettingsDestinations.MAIN -> stringResource(R.string.settings)
        SettingsDestinations.APPEARANCE -> stringResource(R.string.appearance)
        SettingsDestinations.ACCENT_COLOR -> stringResource(R.string.accent_color)
        SettingsDestinations.BACKGROUND -> stringResource(R.string.player_background)
        SettingsDestinations.PLAYER -> stringResource(R.string.player)
        SettingsDestinations.PRIVACY -> stringResource(R.string.privacy)
        SettingsDestinations.BACKUP -> stringResource(R.string.backup_restore)
        SettingsDestinations.DATABASE -> stringResource(R.string.database)
        SettingsDestinations.MORE -> stringResource(R.string.more_settings)
        SettingsDestinations.STORAGE -> stringResource(R.string.storage)
        SettingsDestinations.ABOUT -> stringResource(R.string.about)
        SettingsDestinations.SLEEP_TIMER -> stringResource(R.string.sleep_timer)
        SettingsDestinations.QUICK_PICKS -> stringResource(R.string.quick_picks)
        SettingsDestinations.TRACK_DETAILS -> stringResource(R.string.track_details)
        SettingsDestinations.ADD_TO_PLAYLIST -> stringResource(R.string.add_to_playlist)
        SettingsDestinations.BLACKLIST -> stringResource(R.string.blacklist)
        SettingsDestinations.SONG_STATS -> "Song Stats"
        SettingsDestinations.YOUTUBE_ACCOUNT -> stringResource(R.string.youtube_account)
        SettingsDestinations.YOUTUBE_LOGIN -> stringResource(R.string.youtube_login)
        else -> stringResource(R.string.settings)
    }

    val (colorPalette) = LocalAppearance.current

    StaticScreenLayout(
        title = title,
        titleColor = colorPalette.accent,
        shape = MaterialTheme.shapes.extraLarge,
        onBackClick = onBackClick,
        scrollable = screenId != SettingsDestinations.ADD_TO_PLAYLIST && screenId != SettingsDestinations.YOUTUBE_LOGIN,
        horizontalPadding = if (screenId == SettingsDestinations.ADD_TO_PLAYLIST || screenId == SettingsDestinations.YOUTUBE_LOGIN) 0.dp else 14.dp,
        content = {
            when (screenId) {
                SettingsDestinations.MAIN -> SettingsMainContent(onOptionClick)
                SettingsDestinations.YOUTUBE_ACCOUNT -> AccountSettingsContent(
                    onOpenLogin = { onOptionClick(SettingsDestinations.YOUTUBE_LOGIN) }
                )

                SettingsDestinations.YOUTUBE_LOGIN -> YouTubeLoginContent(
                    onLoginSuccess = onBackClick
                )
                SettingsDestinations.APPEARANCE -> AppearanceSettingsContent(
                    onAccentColorClick = { onOptionClick(SettingsDestinations.ACCENT_COLOR) },
                    onBackgroundClick = { onOptionClick(SettingsDestinations.BACKGROUND) }
                )

                SettingsDestinations.ACCENT_COLOR -> AccentColorSettingsContent()
                SettingsDestinations.BACKGROUND -> BackgroundSettingsContent()
                SettingsDestinations.PLAYER -> PlayerSettingsContent(
                    onSleepTimerClick = { onOptionClick(SettingsDestinations.SLEEP_TIMER) }
                )

                SettingsDestinations.SLEEP_TIMER -> SleepTimerSettingsContent()
                SettingsDestinations.PRIVACY -> PrivacySettingsContent()
                SettingsDestinations.BACKUP -> BackupSettingsContent()
                SettingsDestinations.DATABASE -> DatabaseSettingsContent(onOptionClick)
                SettingsDestinations.STORAGE -> StorageSettingsContent()
                SettingsDestinations.MORE -> MoreSettingsContent()
                SettingsDestinations.ABOUT -> AboutSettingsContent()
                SettingsDestinations.QUICK_PICKS -> QuickPicksSettingsContent()
                SettingsDestinations.TRACK_DETAILS -> TrackDetails()
                SettingsDestinations.ADD_TO_PLAYLIST -> AddToListScreen()
                SettingsDestinations.BLACKLIST -> BlacklistSettingsContent()
                SettingsDestinations.SONG_STATS -> SongStatsSettingsContent()
            }
        }
    )
}

@Composable
fun SettingsMainContent(
    onOptionClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel()
) {
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    Spacer(modifier = modifier.height(8.dp))

    sections.forEach { section ->
        SettingsCard {
            section.options.forEach { option ->
                if (option.icon != null) {
                    SettingRow(
                        title = stringResource(id = option.title),
                        icon = IconSource.Vector(option.icon),
                        onClick = { onOptionClick(option.screenId) }
                    )
                } else {
                    option.iconRes?.let { iconResId ->
                        SettingRow(
                            title = stringResource(id = option.title),
                            icon = IconSource.Icon(painterResource(iconResId)),
                            onClick = { onOptionClick(option.screenId) }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}
