package com.music.spotui.data.preferences

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Applies to the next source selection; changing it does not interrupt current playback. */
object ExtensionStartupPref {
    private const val KEY = "wait_for_audio_extensions"
    var waitForExtensions by mutableStateOf(com.music.spotui.di.Graph.app
        .getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).getBoolean(KEY, false))
        private set

    fun set(context: Context, enabled: Boolean) {
        context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
        waitForExtensions = enabled
    }
}
