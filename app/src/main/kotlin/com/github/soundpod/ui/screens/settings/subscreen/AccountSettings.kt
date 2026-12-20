package com.github.soundpod.ui.screens.settings.subscreen

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.service.YouTubeLibrarySyncManager
import com.github.soundpod.service.YouTubeSessionManager
import com.github.soundpod.ui.components.SwitchSetting
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.screens.settings.SettingsAlertDialog
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.ui.screens.settings.SettingsInformation
import com.github.soundpod.utils.toast

@Composable
fun AccountSettingsContent(
    onOpenLogin: () -> Unit,
) {
    val context = LocalContext.current
    val (colorPalette) = LocalAppearance.current
    val authState by YouTubeSessionManager.authState.collectAsStateWithLifecycle()
    val syncState by YouTubeLibrarySyncManager.syncState.collectAsStateWithLifecycle()

    val signedOutMessage = stringResource(R.string.youtube_signed_out)
    var showSignOutDialog by remember { mutableStateOf(false) }

    if (showSignOutDialog) {
        SettingsAlertDialog(
            title = stringResource(R.string.youtube_logout),
            alertMessage = stringResource(R.string.youtube_logout_confirm),
            onDismissRequest = { showSignOutDialog = false },
            onConfirmClick = {
                showSignOutDialog = false
                YouTubeLibrarySyncManager.cancelSync()
                YouTubeSessionManager.signOut(context)
                context.toast(signedOutMessage)
            }
        )
    }

    Column {
        if (!authState.isLoggedIn) {
            SettingsGroup(title = stringResource(R.string.youtube_music)) {
                SettingsColumn(
                    icon = IconSource.Vector(Icons.AutoMirrored.Filled.Login),
                    title = stringResource(R.string.youtube_login),
                    description = stringResource(R.string.youtube_login_description),
                    onClick = onOpenLogin
                )
            }
            SettingsInformation(text = stringResource(R.string.youtube_login_warning))
        } else {
            val lastSyncText = authState.lastSyncAt?.let { timestamp ->
                val relative = DateUtils.getRelativeTimeSpanString(
                    timestamp,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS
                ).toString()
                stringResource(R.string.youtube_sync_last, relative)
            } ?: stringResource(R.string.youtube_sync_never)

            SettingsGroup(title = stringResource(R.string.youtube_music)) {
                SettingsColumn(
                    leadingContent = {
                        if (!authState.accountAvatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = authState.accountAvatarUrl,
                                contentDescription = authState.accountName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AccountCircle,
                                contentDescription = null,
                                tint = colorPalette.text,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    },
                    title = authState.accountName?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.youtube_signed_in_default),
                    description = authState.accountHandle?.takeIf { it.isNotBlank() }
                        ?: lastSyncText,
                    descriptionColor = colorPalette.accent,
                    showDivider = false
                )
            }
            SettingsGroup {
                SettingsColumn(
                    icon = IconSource.Vector(Icons.Default.Sync),
                    title = stringResource(R.string.youtube_sync_library),
                    description = when {
                        syncState.isSyncing -> syncState.statusMessage
                            ?: stringResource(R.string.youtube_sync_library_description)

                        syncState.lastError != null -> syncState.lastError
                        syncState.lastCompletedAt != null -> stringResource(
                            R.string.youtube_sync_summary,
                            syncState.likedSongsCount,
                            syncState.playlistsCount,
                            syncState.albumsCount,
                            syncState.artistsCount
                        )

                        else -> lastSyncText
                    },
                    descriptionColor = if (syncState.lastError != null && !syncState.isSyncing) {
                        MaterialTheme.colorScheme.error
                    } else {
                        colorPalette.accent
                    },
                    onClick = if (syncState.isSyncing) null else {
                        { YouTubeLibrarySyncManager.startSync(context) }
                    },
                    trailingContent = if (syncState.isSyncing) {
                        {
                            IconButton(onClick = { YouTubeLibrarySyncManager.cancelSync() }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.youtube_sync_cancel),
                                    tint = colorPalette.text
                                )
                            }
                        }
                    } else null,
                    showDivider = true
                )

                if (syncState.isSyncing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        color = colorPalette.accent
                    )
                }

                SwitchSetting(
                    icon = IconSource.Vector(Icons.Default.Autorenew),
                    title = stringResource(R.string.youtube_auto_sync),
                    description = stringResource(R.string.youtube_auto_sync_description),
                    switchState = authState.autoSyncOnLaunch,
                    onSwitchChange = { enabled ->
                        YouTubeSessionManager.setAutoSyncOnLaunch(context, enabled)
                    }
                )

                SwitchSetting(
                    icon = IconSource.Vector(Icons.Default.History),
                    title = stringResource(R.string.youtube_sync_history),
                    description = stringResource(R.string.youtube_sync_history_description),
                    switchState = authState.syncListenHistory,
                    onSwitchChange = { enabled ->
                        YouTubeSessionManager.setSyncListenHistory(context, enabled)
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            SettingsGroup {
                SettingsColumn(
                    icon = IconSource.Vector(Icons.AutoMirrored.Filled.Logout),
                    title = stringResource(R.string.youtube_logout),
                    titleColor = MaterialTheme.colorScheme.error,
                    onClick = { showSignOutDialog = true }
                )
            }

            SettingsInformation(text = stringResource(R.string.youtube_login_warning))
        }
    }
}
