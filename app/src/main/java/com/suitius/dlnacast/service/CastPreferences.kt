package com.suitius.dlnacast.service

import android.content.Context
import com.suitius.dlnacast.audio.AudioChannelRoute
import androidx.core.content.edit

class CastPreferences(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("cast_preferences", Context.MODE_PRIVATE)

    val captureUid: Int?
        get() = preferences.getInt(KEY_CAPTURE_UID, NO_UID).takeUnless { it == NO_UID }

    val channelRoute: AudioChannelRoute
        get() = preferences.getString(KEY_CHANNEL_ROUTE, null)?.let { stored ->
            AudioChannelRoute.entries.firstOrNull { it.name == stored }
        } ?: AudioChannelRoute.Stereo

    val rendererIds: List<String>
        get() = preferences.getString(KEY_RENDERER_IDS, null)
            ?.split(RENDERER_SEPARATOR)
            ?.filter(String::isNotBlank)
            .orEmpty()

    val stereoSplit: Boolean
        get() = preferences.getBoolean(KEY_STEREO_SPLIT, false)

    fun saveRendererIds(rendererIds: List<String>) {
        preferences.edit {
            putString(KEY_RENDERER_IDS, rendererIds.joinToString(RENDERER_SEPARATOR))
        }
    }

    fun save(
        captureUid: Int?,
        channelRoute: AudioChannelRoute,
        rendererIds: List<String>,
        stereoSplit: Boolean,
    ) {
        preferences.edit {
            putInt(KEY_CAPTURE_UID, captureUid ?: NO_UID)
            putString(KEY_CHANNEL_ROUTE, channelRoute.name)
            putString(KEY_RENDERER_IDS, rendererIds.joinToString(RENDERER_SEPARATOR))
            putBoolean(KEY_STEREO_SPLIT, stereoSplit)
        }
    }

    private companion object {
        const val NO_UID = -1
        const val RENDERER_SEPARATOR = "\u001f"
        const val KEY_CAPTURE_UID = "capture_uid"
        const val KEY_CHANNEL_ROUTE = "channel_route"
        const val KEY_RENDERER_IDS = "renderer_ids"
        const val KEY_STEREO_SPLIT = "stereo_split"
    }
}
