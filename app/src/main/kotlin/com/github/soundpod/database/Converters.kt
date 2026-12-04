package com.github.soundpod.database

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import org.json.JSONArray
import org.json.JSONObject

@OptIn(UnstableApi::class)
@TypeConverters
object Converters {

    @TypeConverter
    fun stringListFromText(value: String?): List<String> {
        return value?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()
    }

    @TypeConverter
    fun stringListToText(list: List<String>?): String? {
        return list?.joinToString(",")
    }

    @TypeConverter
    fun mediaItemFromByteArray(value: ByteArray?): MediaItem? {
        if (value == null) return null

        return try {
            val jsonString = String(value, Charsets.UTF_8)
            val json = JSONObject(jsonString)

            val metadataBuilder = MediaMetadata.Builder()
            if (json.has("title")) metadataBuilder.setTitle(json.getString("title"))
            if (json.has("artist")) metadataBuilder.setArtist(json.getString("artist"))
            if (json.has("albumTitle")) metadataBuilder.setAlbumTitle(json.getString("albumTitle"))
            if (json.has("artworkUri")) metadataBuilder.setArtworkUri(json.getString("artworkUri").toUri())

            if (json.has("extras")) {
                val extrasJson = json.getJSONObject("extras")
                val bundle = Bundle()
                extrasJson.keys().forEach { key ->
                    when (val extraVal = extrasJson.get(key)) {
                        is String -> bundle.putString(key, extraVal)
                        is Boolean -> bundle.putBoolean(key, extraVal)
                        is Int -> bundle.putInt(key, extraVal)
                        is Long -> bundle.putLong(key, extraVal)
                        is Double -> bundle.putDouble(key, extraVal)
                        is Float -> bundle.putFloat(key, extraVal)
                        is JSONArray -> {
                            val list = ArrayList<String>()
                            for (i in 0 until extraVal.length()) {
                                list.add(extraVal.getString(i))
                            }
                            bundle.putStringArrayList(key, list)
                        }
                    }
                }
                metadataBuilder.setExtras(bundle)
            }
            MediaItem.Builder()
                .setMediaId(json.getString("mediaId"))
                .setMediaMetadata(metadataBuilder.build())
                .build()
        } catch (_: Exception) {
            null
        }
    }

    @TypeConverter
    fun mediaItemToByteArray(mediaItem: MediaItem?): ByteArray? {
        if (mediaItem == null) return null

        return try {
            val json = JSONObject().apply {
                put("mediaId", mediaItem.mediaId)
                put("title", mediaItem.mediaMetadata.title)
                put("artist", mediaItem.mediaMetadata.artist)
                put("albumTitle", mediaItem.mediaMetadata.albumTitle)
                mediaItem.mediaMetadata.artworkUri?.let { put("artworkUri", it.toString()) }

                mediaItem.mediaMetadata.extras?.let { extras ->
                    val extrasJson = JSONObject()
                    extras.keySet().forEach { key ->
                        @Suppress("DEPRECATION")
                        when (val extraVal = extras.get(key)) {
                            is String, is Boolean, is Int, is Long, is Double, is Float ->
                                extrasJson.put(key, extraVal)
                            is ArrayList<*> -> extrasJson.put(key, JSONArray(extraVal))
                        }
                    }
                    put("extras", extrasJson)
                }
            }
            json.toString().toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
