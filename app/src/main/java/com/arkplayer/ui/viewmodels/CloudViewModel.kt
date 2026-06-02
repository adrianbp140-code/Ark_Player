package com.arkplayer.ui.viewmodels

import android.app.Activity
import androidx.lifecycle.ViewModel
import com.arkplayer.auth.OneDriveAuthManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow




class CloudViewModel : ViewModel() {

    private val _isOneDriveConnected = MutableStateFlow(false)
    val isOneDriveConnected = _isOneDriveConnected.asStateFlow()

    private var authManager: OneDriveAuthManager? = null

    fun initAuthManager(context: android.content.Context) {
        if (authManager == null) {
            val app = context.applicationContext as com.arkplayer.ArkPlayerApplication
            authManager = app.oneDriveAuthManager
            _isOneDriveConnected.value = authManager?.isConnected() ?: false
        }
    }

    fun handleAuthResponse(data: android.content.Intent, onResult: (Boolean, String?) -> Unit) {
        authManager?.handleAuthResponse(data) { success, token ->
            if (success) _isOneDriveConnected.value = true
            onResult(success, token)
        }
    }

    fun logoutOneDrive() {
        authManager?.logout()
        _isOneDriveConnected.value = false
    }

    fun getAuthIntent(): android.content.Intent? {
        return authManager?.getAuthIntent()
    }


    fun setOneDriveConnected(connected: Boolean) {
        _isOneDriveConnected.value = connected
    }
}

