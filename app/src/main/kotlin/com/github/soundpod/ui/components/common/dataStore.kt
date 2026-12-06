@file:Suppress("KotlinConstantConditions")

package com.github.soundpod.ui.components.common

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.github.soundpod.BuildConfig
import com.github.soundpod.enums.UpdateChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

val Context.updateDataStore by preferencesDataStore("update_prefs")

object UpdatePrefs {
    val SHOW_UPDATE_ALERT = booleanPreferencesKey("show_update_alert")
    val INCLUDE_PRERELEASE = booleanPreferencesKey("include_prerelease")
    val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
}

fun defaultUpdateChannel(): UpdateChannel =
    if (BuildConfig.BUILD_TYPE == "nightly") UpdateChannel.Nightly else UpdateChannel.Stable

fun showUpdateAlert(context: Context) =
    context.updateDataStore.data.map {
        it[UpdatePrefs.SHOW_UPDATE_ALERT] ?: true   // default ON
    }

suspend fun setShowUpdateAlert(context: Context, value: Boolean) {
    context.updateDataStore.edit {
        it[UpdatePrefs.SHOW_UPDATE_ALERT] = value
    }
}

fun updateChannel(context: Context): Flow<UpdateChannel> =
    context.updateDataStore.data.map { prefs ->
        val stored = prefs[UpdatePrefs.UPDATE_CHANNEL]
        when {
            stored != null -> UpdateChannel.entries.firstOrNull { it.name == stored }
                ?: defaultUpdateChannel()
            prefs[UpdatePrefs.INCLUDE_PRERELEASE] == true -> UpdateChannel.Beta
            else -> defaultUpdateChannel()
        }
    }

suspend fun setUpdateChannel(context: Context, channel: UpdateChannel) {
    context.updateDataStore.edit {
        it[UpdatePrefs.UPDATE_CHANNEL] = channel.name
        it[UpdatePrefs.INCLUDE_PRERELEASE] = (channel == UpdateChannel.Beta)
    }
}

fun includePrerelease(context: Context) =
    updateChannel(context).map { it == UpdateChannel.Beta }

suspend fun setIncludePrerelease(context: Context, value: Boolean) {
    setUpdateChannel(context, if (value) UpdateChannel.Beta else UpdateChannel.Stable)
}


private val SEAMLESS_UPDATE_ENABLED = booleanPreferencesKey("seamless_update_enabled")

fun seamlessUpdateEnabled(context: Context): Flow<Boolean> = context.updateDataStore.data
    .map { preferences ->
        preferences[SEAMLESS_UPDATE_ENABLED] ?: false
    }
suspend fun setSeamlessUpdateEnabled(context: Context, enabled: Boolean) {
    context.updateDataStore.edit { preferences ->
        preferences[SEAMLESS_UPDATE_ENABLED] = enabled
    }
}

sealed class UpdateStatus {
    object Checking : UpdateStatus()
    object UpToDate : UpdateStatus()
    data class Available(val version: String, val downloadUrl: String, val size: Long) : UpdateStatus()
    data class Downloading(val progress: Float) : UpdateStatus()
    data class ReadyToInstall(val file: File) : UpdateStatus()
    data class DownloadedToPublic(val file: File) : UpdateStatus()
    object Installing : UpdateStatus()
    object Error : UpdateStatus()
}