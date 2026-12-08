package com.github.soundpod.ui.screens.settings.subscreen

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.github.core.ui.LocalAppearance
import com.github.soundpod.R
import com.github.soundpod.backup.RestoreOutcome
import com.github.soundpod.backup.SoundPodBackupManager
import com.github.soundpod.enums.AutoBackUp
import com.github.soundpod.service.PlayerService
import com.github.soundpod.ui.components.SwitchSetting
import com.github.soundpod.ui.components.common.IconSource
import com.github.soundpod.ui.screens.settings.EnumValueSelectorSettingsEntry
import com.github.soundpod.ui.screens.settings.SettingsColumn
import com.github.soundpod.ui.screens.settings.SettingsGroup
import com.github.soundpod.ui.screens.settings.SettingsInformation
import com.github.soundpod.utils.autoBackup
import com.github.soundpod.utils.autoBackupUriPrefKey
import com.github.soundpod.utils.intent
import com.github.soundpod.utils.rememberPreference
import com.github.soundpod.utils.toast
import com.github.soundpod.worker.scheduleAutoBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.system.exitProcess

@Suppress("SpellCheckingInspection")
@SuppressLint("RestrictedApi")
@Composable
fun BackupSettingsContent() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var autoBackup by rememberPreference(autoBackup, AutoBackUp.OFF)
    var autoBackupUriString by rememberPreference(autoBackupUriPrefKey, "")

    val autoBackupUri = remember(autoBackupUriString) {
        if (autoBackupUriString.isNotEmpty()) autoBackupUriString.toUri() else null
    }

    val directoryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, takeFlags)

            autoBackupUriString = uri.toString()
            scheduleAutoBackup(context, autoBackup)

            context.toast(context.getString(R.string.backup_location_saved))
        }
    }

    val backupLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult

            coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val stream = context.applicationContext.contentResolver.openOutputStream(uri)
                        ?: error("Could not open backup output stream")
                    stream.use { outputStream ->
                        SoundPodBackupManager.writeJsonBackup(outputStream)
                    }
                }
                withContext(Dispatchers.Main) {
                    if (result.isSuccess) {
                        context.toast(context.getString(R.string.backup_success))
                    } else {
                        context.toast(context.getString(R.string.backup_failed))
                    }
                }
            }
        }

    val restoreLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult

            coroutineScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val stream = context.applicationContext.contentResolver.openInputStream(uri)
                        ?: error("Could not open backup input stream")
                    stream.use { inputStream ->
                        SoundPodBackupManager.restoreFromStream(inputStream)
                    }
                }
                withContext(Dispatchers.Main) {
                    result.onSuccess { outcome ->
                        when (outcome) {
                            RestoreOutcome.FULL_JSON_RESTORED ->
                                context.toast(context.getString(R.string.restore_success))

                            RestoreOutcome.PIPER_PROFILE_RESTORED ->
                                context.toast(context.getString(R.string.restore_piper_success))

                            RestoreOutcome.LEGACY_DB_RESTORED -> {
                                context.stopService(context.intent<PlayerService>())
                                exitProcess(0)
                            }
                        }
                    }.onFailure {
                        context.toast(context.getString(R.string.restore_failed))
                    }
                }
            }
        }

    Column {
        SettingsGroup(
            title = stringResource(id = R.string.localbackup)
        ) {
            SettingsColumn(
                icon = IconSource.Icon(painterResource(id = R.drawable.local_backup)),
                title = stringResource(id = R.string.backup),
                description = stringResource(id = R.string.backup_description),
                onClick = {
                    val formatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)
                    val formattedDate = LocalDateTime.now().format(formatter)

                    try {
                        backupLauncher.launch("SoundPod_Manual_$formattedDate.json")
                    } catch (_: ActivityNotFoundException) {
                        context.toast(context.getString(R.string.document_creator_not_found))
                    }
                },
            )

            SettingsColumn(
                icon = IconSource.Vector(Icons.Default.Restore),
                title = stringResource(id = R.string.restore),
                description = stringResource(id = R.string.restore_description),
                onClick = {
                    try {
                        restoreLauncher.launch(
                            arrayOf(
                                "application/json",
                                "text/*",
                                "application/vnd.sqlite3",
                                "application/x-sqlite3",
                                "application/octet-stream"
                            )
                        )
                    } catch (_: ActivityNotFoundException) {
                        context.toast(context.getString(R.string.document_opener_not_found))
                    }
                }
            )
        }
        SettingsGroup {
            SwitchSetting(
                icon = IconSource.Vector(Icons.Default.Autorenew),
                title = stringResource(id = R.string.auto_backup),
                description = stringResource(id = R.string.auto_backup_description),
                switchState = autoBackup != AutoBackUp.OFF,
                onSwitchChange = { isChecked ->
                    val newFrequency = if (isChecked) AutoBackUp.DAILY else AutoBackUp.OFF
                    autoBackup = newFrequency
                    scheduleAutoBackup(context, newFrequency)
                },
            )
            AnimatedVisibility(
                visible = autoBackup != AutoBackUp.OFF,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    SettingsColumn(
                        icon = IconSource.Vector(Icons.Default.Folder),
                        title = stringResource(id = R.string.backup_location),
                        description = autoBackupUri?.lastPathSegment
                            ?: stringResource(R.string.backup_location_description),
                        onClick = { directoryPickerLauncher.launch(null) },
                        descriptionColor = LocalAppearance.current.colorPalette.accent
                    )
                    EnumValueSelectorSettingsEntry(
                        title = stringResource(id = R.string.auto_backup),
                        selectedValue = autoBackup,
                        onValueSelected = { newFrequency ->
                            autoBackup = newFrequency
                            scheduleAutoBackup(context, newFrequency)
                        },
                        icon = IconSource.Vector(Icons.Default.DateRange),
                        valueText = { stringResource(it.resourceId) }
                    )
                }
            }
        }
        SettingsInformation(text = stringResource(id = R.string.restore_information))
    }
}
