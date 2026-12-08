@file:Suppress("AssignedValueIsNeverRead")

package com.github.soundpod.ui.screens.settings.subscreen

import android.annotation.SuppressLint
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ManageHistory
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.github.core.ui.LocalAppearance
import com.github.piper.KnowledgeLevel
import com.github.soundpod.R
import com.github.soundpod.db
import com.github.soundpod.enums.QuickPicksSource
import com.github.soundpod.piper.PiperManager
import com.github.soundpod.query
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.components.SwitchSetting
import com.github.soundpod.ui.navigation.SettingsDestinations
import com.github.soundpod.ui.screens.settings.SettingsAlertDialog
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.ui.screens.settings.SettingsProgress
import com.github.soundpod.utils.pauseSearchHistoryKey
import com.github.soundpod.utils.quickPicksSourceKey
import com.github.soundpod.utils.rememberPreference
import kotlinx.coroutines.flow.distinctUntilChanged

@SuppressLint("LocalContextGetResourceValueCall")
@OptIn(UnstableApi::class)
@Composable
fun DatabaseSettingsContent(
    onOptionClick: (String) -> Unit
) {
    var pauseSearchHistory by rememberPreference(pauseSearchHistoryKey, false)
    val eventsCount by remember {
        db.eventsCount().distinctUntilChanged()
    }.collectAsState(initial = 0)
    val blacklistedCount by remember {
        db.blacklistedSongsCount().distinctUntilChanged()
    }.collectAsState(initial = 0)
    var quickPicksSource by rememberPreference(quickPicksSourceKey, QuickPicksSource.Default)
    var showClearQuickPicksDialog by remember { mutableStateOf(false) }
    val personalization by remember {
        PiperManager.personalizationProgressFlow
    }.collectAsState(initial = PiperManager.PersonalizationProgress())

    Column {
        SettingsGroup(title = stringResource(id = R.string.personalization)) {
            val (colorPalette) = LocalAppearance.current
            val statusText = when (personalization.level) {
                KnowledgeLevel.ESTABLISHED -> stringResource(id = R.string.taste_status_personalized)
                KnowledgeLevel.FAMILIAR -> stringResource(id = R.string.personalization_status_familiar)
                KnowledgeLevel.LEARNING -> stringResource(id = R.string.taste_status_warming)
                KnowledgeLevel.DISCOVERING -> stringResource(id = R.string.taste_status_learning)
            }
            val stageLabel = when (personalization.level) {
                KnowledgeLevel.ESTABLISHED -> stringResource(id = R.string.personalization_stage_established)
                KnowledgeLevel.FAMILIAR -> stringResource(id = R.string.personalization_stage_familiar)
                KnowledgeLevel.LEARNING -> stringResource(id = R.string.personalization_stage_learning)
                KnowledgeLevel.DISCOVERING -> stringResource(id = R.string.personalization_stage_discovering)
            }
            val descriptionText = if (personalization.knowsUser) {
                stringResource(id = R.string.personalization_ready_description)
            } else {
                stringResource(id = R.string.personalization_progress_description)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (personalization.knowsUser) colorPalette.accent else colorPalette.text
                )
                SettingsProgress(
                    text = stageLabel,
                    progress = personalization.progress
                )
                Text(
                    text = descriptionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colorPalette.textSecondary
                )
            }
        }
        SettingsGroup {
            SettingsColumn(
                title = stringResource(id = R.string.quick_picks_source),
                description = stringResource(id = quickPicksSource.resourceId),
                onClick = { onOptionClick(SettingsDestinations.QUICK_PICKS) },
                icon = IconSource.Vector(Icons.Default.AutoAwesome),
            )
            SwitchSetting(
                icon = IconSource.Vector(Icons.Outlined.ManageHistory),
                title = stringResource(id = R.string.pause_search_history),
                description = stringResource(id = R.string.pause_search_history_description),
                switchState = pauseSearchHistory,
                onSwitchChange = { pauseSearchHistory = it }
            )
        }
        SettingsGroup {
            SettingsColumn(
                icon = IconSource.Vector(Icons.Outlined.Block),
                title = stringResource(id = R.string.blacklist),
                description = if (blacklistedCount > 0) {
                    stringResource(id = R.string.blacklisted_songs_count, blacklistedCount)
                } else {
                    stringResource(id = R.string.no_blacklisted_songs)
                },
                onClick = { onOptionClick(SettingsDestinations.BLACKLIST) },
            )
        }
        SettingsGroup {
            SettingsColumn(
                icon = IconSource.Vector(Icons.Outlined.RestartAlt),
                title = stringResource(id = R.string.reset_quick_picks),
                description = if (eventsCount > 0) {
                    stringResource(id = R.string.delete_playback_events, eventsCount)
                } else {
                    stringResource(id = R.string.quick_picks_cleared)
                },
                onClick = { showClearQuickPicksDialog = true },
                isEnabled = eventsCount > 0,
            )
        }

        if (showClearQuickPicksDialog) {
            SettingsAlertDialog(
                title = stringResource(id = R.string.reset_quick_picks),
                onDismissRequest = { showClearQuickPicksDialog = false },
                onConfirmClick = {
                    query { db.clearEvents() }
                    showClearQuickPicksDialog = false
                },
                alertMessage = stringResource(id = R.string.reset_quick_picks_alert)
            )
        }
    }
}
