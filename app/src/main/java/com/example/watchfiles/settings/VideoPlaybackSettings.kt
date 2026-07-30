package com.example.watchfiles.settings

import android.content.Context

internal class VideoPlaybackSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun keepScreenOnWhilePlaying(): Boolean =
        preferences.getBoolean(KEY_KEEP_SCREEN_ON_WHILE_PLAYING, false)

    fun setKeepScreenOnWhilePlaying(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_KEEP_SCREEN_ON_WHILE_PLAYING, enabled).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "watchfiles_video_playback"
        const val KEY_KEEP_SCREEN_ON_WHILE_PLAYING = "keep_screen_on_while_playing"
    }
}
