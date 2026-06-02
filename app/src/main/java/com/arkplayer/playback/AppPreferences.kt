package com.arkplayer.playback

import android.content.Context
import android.content.SharedPreferences





object AppPreferences {
    private const val PREFS_NAME = "arkplayer_prefs"
    private const val KEY_EXCLUSIVE_MODE = "exclusive_mode_enabled"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isExclusiveModeEnabled: Boolean = true

    fun load(context: Context) {
        isExclusiveModeEnabled = prefs(context).getBoolean(KEY_EXCLUSIVE_MODE, true)
    }

    fun setExclusiveMode(context: Context, enabled: Boolean) {
        isExclusiveModeEnabled = enabled
        prefs(context).edit().putBoolean(KEY_EXCLUSIVE_MODE, enabled).apply()
    }
}
