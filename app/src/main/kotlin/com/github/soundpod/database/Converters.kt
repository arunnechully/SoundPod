package com.github.soundpod.database

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.github.soundpod.utils.cleanArtistSeparators
import org.json.JSONArray
import org.json.JSONObject

@OptIn(UnstableApi::class)
@TypeConverters
object Converters {

    private const val LIST_SEPARATOR = "\u001F"
    private const val FLOAT_KEYS_FIELD = "__floatKeys"

    @TypeConverter
    fun stringListFromText(value: String?): List<String> {
        if (value.isNullOrEmpty()) return emptyList()
        if (value.startsWith("[")) {
            return try {
                val array = JSONArray(value)
                List(array.length()) { i -> array.getString(i) }.filter { it.isNotEmpty() }
            } catch (_: Exception) {
                emptyList()
            }
        }
        val delimiter = if (value.contains(LIST_SEPARATOR)) LIST_SEPARATOR else ","
        return value.split(delimiter).filter { it.isNotEmpty() }
    }

    @TypeConverter
    fun stringListToText(list: List<String>?): String? {
        return list?.let { JSONArray(it).toString() }
    }

    @TypeConverter
    fun mediaItemFromByteArray(value: ByteArray?): MediaItem? {
        if (value == null) return null

        return try {
            val jsonString = String(value, Charsets.UTF_8)
            val json = JSONObject(jsonString)

            val metadataBuilder = MediaMetadata.Builder()
            if (!json.isNull("title")) metadataBuilder.setTitle(json.getString("title"))
            if (!json.isNull("artist")) metadataBuilder.setArtist(
                json.getString("artist").cleanArtistSeparators()
            )
            if (!json.isNull("albumTitle")) metadataBuilder.setAlbumTitle(json.getString("albumTitle"))
            if (!json.isNull("artworkUri")) metadataBuilder.setArtworkUri(json.getString("artworkUri").toUri())

            if (!json.isNull("extras")) {
                val extrasJson = json.getJSONObject("extras")
                val floatKeys = buildSet {
                    if (!extrasJson.isNull(FLOAT_KEYS_FIELD)) {
                        val arr = extrasJson.getJSONArray(FLOAT_KEYS_FIELD)
                        for (i in 0 until arr.length()) add(arr.getString(i))
                    }
                }
                val bundle = Bundle()
                extrasJson.keys().forEach { key ->
                    if (key == "isFromPersistentQueue" || key == FLOAT_KEYS_FIELD) return@forEach
                    when (val extraVal = extrasJson.get(key)) {
                        is String -> bundle.putString(key, extraVal)
                        is Boolean -> bundle.putBoolean(key, extraVal)
                        is Int -> bundle.putInt(key, extraVal)
                        is Long -> bundle.putLong(key, extraVal)
                        is Double -> {
                            if (key in floatKeys) bundle.putFloat(key, extraVal.toFloat())
                            else bundle.putDouble(key, extraVal)
                        }
                        is JSONArray -> {
                            val list = ArrayList<String>(extraVal.length())
                            for (i in 0 until extraVal.length()) {
                                list.add(extraVal.getString(i))
                            }
                            bundle.putStringArrayList(key, list)
                        }
                    }
                }
                if (!bundle.isEmpty) {
                    metadataBuilder.setExtras(bundle)
                }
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
                mediaItem.mediaMetadata.title?.let { put("title", it.toString()) }
                mediaItem.mediaMetadata.artist?.let { put("artist", it.toString()) }
                mediaItem.mediaMetadata.albumTitle?.let { put("albumTitle", it.toString()) }
                mediaItem.mediaMetadata.artworkUri?.let { put("artworkUri", it.toString()) }

                mediaItem.mediaMetadata.extras?.let { extras ->
                    val extrasJson = JSONObject()
                    val floatKeys = JSONArray()
                    extras.keySet().forEach { key ->
                        if (key == "isFromPersistentQueue") return@forEach
                        @Suppress("DEPRECATION")
                        when (val extraVal = extras.get(key)) {
                            is String, is Boolean, is Int, is Long, is Double ->
                                extrasJson.put(key, extraVal)

                            is Float -> {
                                extrasJson.put(key, extraVal.toDouble())
                                floatKeys.put(key)
                            }
                            is ArrayList<*> -> extrasJson.put(key, JSONArray(extraVal))
                        }
                    }
                    if (floatKeys.length() > 0) {
                        extrasJson.put(FLOAT_KEYS_FIELD, floatKeys)
                    }
                    if (extrasJson.length() > 0) {
                        put("extras", extrasJson)
                    }
                }
            }
            json.toString().toByteArray(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
