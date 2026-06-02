package com.arkplayer

import android.app.Application
import android.util.Log

class ArkPlayerApplication : Application() {
    companion object {
        private const val TAG = "ArkPlayerApplication"
    }

    val oneDriveAuthManager: com.arkplayer.auth.OneDriveAuthManager by lazy {
        com.arkplayer.auth.OneDriveAuthManager(applicationContext)
    }

    val tidalAuthManager: com.arkplayer.auth.TidalAuthManager by lazy {
        com.arkplayer.auth.TidalAuthManager(applicationContext)
    }

    override fun onCreate() {
        super.onCreate()
    }
}
