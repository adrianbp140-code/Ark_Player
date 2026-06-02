package com.arkplayer.ui.viewmodels

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.arkplayer.auth.TidalAuthManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

sealed class TidalAuthState {
    object Idle : TidalAuthState()
    data class ShowingCode(val userCode: String? = null, val verificationUrl: String? = null, val expiresIn: Int? = null) : TidalAuthState()
    object Polling : TidalAuthState()
    object Success : TidalAuthState()
    data class Error(val message: String? = null) : TidalAuthState()
}

sealed class TidalNavScreen {
    object Home : TidalNavScreen()
    data class Artist(val id: Long, val name: String, val pictureUrl: String? = null) : TidalNavScreen()
    data class Album(val id: Long, val name: String) : TidalNavScreen()
    data class Playlist(val id: String, val name: String, val isOwner: Boolean = false) : TidalNavScreen()
}

class TidalViewModel : ViewModel() {
    private var authManager: TidalAuthManager? = null

    private val _authState = MutableStateFlow<TidalAuthState>(TidalAuthState.Idle)
    val authState = _authState.asStateFlow()

    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn = _isLoggedIn.asStateFlow()

    private val _user = MutableStateFlow<com.arkplayer.auth.TidalUser?>(null)
    val user = _user.asStateFlow()

    private val _playlists = MutableStateFlow<List<com.arkplayer.auth.TidalV2Playlist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    private val _isLoadingData = MutableStateFlow(false)
    val isLoadingData = _isLoadingData.asStateFlow()

    private val _favoriteAlbums = MutableStateFlow<List<com.arkplayer.auth.TidalAlbum>>(emptyList())
    val favoriteAlbums = _favoriteAlbums.asStateFlow()


    private val _folderStack = MutableStateFlow(listOf("root"))
    val folderStack = _folderStack.asStateFlow()

    private val _collectionItems = MutableStateFlow<List<com.arkplayer.auth.TidalFolderItem>>(emptyList())
    val collectionItems = _collectionItems.asStateFlow()

    private val _currentFolderName = MutableStateFlow("Playlists")
    val currentFolderName = _currentFolderName.asStateFlow()

    val currentFolderItems = combine(
        _collectionItems,
        _playlists,
        _folderStack
    ) { collection, playlists, stack ->
        val merged = collection.toMutableList()
        if (stack.size == 1) {
            val existingIds = collection.mapNotNull { it.playlist?.uuid }.toSet()
            playlists.forEach { playlist ->
                if (playlist.uuid !in existingIds) {
                    merged.add(com.arkplayer.auth.TidalFolderItem("PLAYLIST", com.google.gson.Gson().toJsonTree(playlist)))
                }
            }
        }
        merged
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())


    private val _navigationStack = MutableStateFlow<List<TidalNavScreen>>(listOf(TidalNavScreen.Home))
    val navigationStack = _navigationStack.asStateFlow()


    private val _artistAlbums = MutableStateFlow<List<com.arkplayer.auth.TidalAlbum>>(emptyList())
    val artistAlbums = _artistAlbums.asStateFlow()

    private val _artistEPs = MutableStateFlow<List<com.arkplayer.auth.TidalAlbum>>(emptyList())
    val artistEPs = _artistEPs.asStateFlow()

    private val _artistCompilations = MutableStateFlow<List<com.arkplayer.auth.TidalAlbum>>(emptyList())
    val artistCompilations = _artistCompilations.asStateFlow()

    private val _artistPlaylists = MutableStateFlow<List<com.arkplayer.auth.TidalPlaylist>>(emptyList())
    val artistPlaylists = _artistPlaylists.asStateFlow()


    private val _albumTracks = MutableStateFlow<List<com.arkplayer.auth.TidalTrack>>(emptyList())
    val albumTracks = _albumTracks.asStateFlow()

    private val _playlistTracks = MutableStateFlow<List<com.arkplayer.auth.TidalTrack>>(emptyList())
    val playlistTracks = _playlistTracks.asStateFlow()

    private var pollingJob: Job? = null

    fun init(context: Context) {
        if (authManager == null) {
            val app = context.applicationContext as com.arkplayer.ArkPlayerApplication
            authManager = app.tidalAuthManager

            viewModelScope.launch {
                val loggedIn = authManager?.isLoggedIn() ?: false
                _isLoggedIn.value = loggedIn

                if (loggedIn) {

                    val token = authManager?.getValidAccessToken()
                    if (token != null) {
                        _isLoggedIn.value = true
                        loadTidalData()
                    } else {
                        _isLoggedIn.value = false
                    }
                }
            }
        }
    }

    fun loadTidalData() {
        _isLoadingData.value = true

        val pending = java.util.concurrent.atomic.AtomicInteger(4)
        val decrement = {
            if (pending.decrementAndGet() <= 0) {
                _isLoadingData.value = false
            }
        }


        authManager?.fetchUserData { userData ->
            _user.value = userData
            decrement()
        }


        authManager?.fetchMyCollectionPlaylists { playlistList ->
            val currentList = _playlists.value.toMutableList()

            if (!playlistList.isNullOrEmpty()) {
                currentList.addAll(playlistList)
                _playlists.value = currentList.distinctBy { it.uuid }
            }


            authManager?.fetchMyPlaylistsV1 { v1List ->
                if (!v1List.isNullOrEmpty()) {
                    val updatedList = _playlists.value.toMutableList()
                    updatedList.addAll(v1List)
                    _playlists.value = updatedList.distinctBy { it.uuid }
                }
                decrement()
            }
        }


        authManager?.fetchFavoriteAlbums { albumList ->
            _favoriteAlbums.value = albumList ?: emptyList()
            decrement()
        }


        authManager?.fetchCollectionItems("root") { items ->
            _collectionItems.value = items ?: emptyList()


            items?.forEach { item ->
                val folder = item.folder
                val playlist = item.playlist
                if (item.type == "FOLDER" && folder != null) {
                    authManager?.fetchCollectionItems(folder.uuid) { folderItems ->
                        val deepPlaylists = folderItems?.mapNotNull { it.playlist }
                        if (!deepPlaylists.isNullOrEmpty()) {
                            val currentPlaylists = _playlists.value.toMutableList()
                            currentPlaylists.addAll(deepPlaylists)
                            _playlists.value = currentPlaylists.distinctBy { it.uuid }
                        }
                    }
                } else if (item.type == "PLAYLIST" && playlist != null) {
                    val currentPlaylists = _playlists.value.toMutableList()
                    currentPlaylists.add(playlist)
                    _playlists.value = currentPlaylists.distinctBy { it.uuid }
                }
            }
            decrement()
        }
    }

    fun loadCollection(folderId: String) {
        _isLoadingData.value = true
        authManager?.fetchCollectionItems(folderId) { items ->
            _collectionItems.value = items ?: emptyList()
            _isLoadingData.value = false
        }
    }

    fun enterFolder(folder: com.arkplayer.auth.TidalFolder) {
        val currentStack = _folderStack.value.toMutableList()
        currentStack.add(folder.uuid)
        _folderStack.value = currentStack
        _currentFolderName.value = folder.name
        loadCollection(folder.uuid)
    }

    fun navigateBack() {

        val currentFolders = _folderStack.value.toMutableList()
        if (currentFolders.size > 1) {
            currentFolders.removeAt(currentFolders.size - 1)
            _folderStack.value = currentFolders
            val newFolderId = currentFolders.last()
            _currentFolderName.value = if (newFolderId == "root") "Playlists" else _currentFolderName.value
            loadCollection(newFolderId)
            return
        }


        val stack = _navigationStack.value.toMutableList()
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            _navigationStack.value = stack
        }
    }

    fun navigateToArtist(id: Long, name: String, pictureUrl: String? = null) {
        val stack = _navigationStack.value.toMutableList()
        stack.add(TidalNavScreen.Artist(id, name, pictureUrl))
        _navigationStack.value = stack
        loadArtistDetails(id)
    }

    private fun loadArtistDetails(artistId: Long) {
        _isLoadingData.value = true
        val pending = java.util.concurrent.atomic.AtomicInteger(4)
        val dec = { if (pending.decrementAndGet() <= 0) _isLoadingData.value = false }

        authManager?.fetchArtistAlbums(artistId) { _artistAlbums.value = it ?: emptyList(); dec() }
        authManager?.fetchArtistAlbums(artistId, "EPS_AND_SINGLES") { _artistEPs.value = it ?: emptyList(); dec() }
        authManager?.fetchArtistAlbums(artistId, "COMPILATIONS") { _artistCompilations.value = it ?: emptyList(); dec() }
        authManager?.fetchArtistPlaylists(artistId) { _artistPlaylists.value = it ?: emptyList(); dec() }
    }

    fun navigateToAlbum(id: Long, name: String) {
        val stack = _navigationStack.value.toMutableList()
        stack.add(TidalNavScreen.Album(id, name))
        _navigationStack.value = stack


        _albumTracks.value = emptyList()
        _isLoadingData.value = true
        authManager?.fetchAlbumTracks(id) { tracks ->
            _albumTracks.value = tracks ?: emptyList()
            _isLoadingData.value = false
        }
    }

    fun navigateToPlaylist(id: String, name: String, isOwner: Boolean = false) {
        val stack = _navigationStack.value.toMutableList()
        stack.add(TidalNavScreen.Playlist(id, name, isOwner))
        _navigationStack.value = stack


        _playlistTracks.value = emptyList()
        _isLoadingData.value = true
        authManager?.fetchPlaylistTracks(id) { tracks ->
            _playlistTracks.value = tracks ?: emptyList()
            _isLoadingData.value = false
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackIndex: Int) {
        authManager?.removeTrackFromPlaylist(playlistId, trackIndex) { success ->
            if (success) {

                val currentTracks = _playlistTracks.value.toMutableList()
                if (trackIndex in currentTracks.indices) {
                    currentTracks.removeAt(trackIndex)
                    _playlistTracks.value = currentTracks
                }
            } else {
                Log.e("TidalDiag", "Falha ao remover faixa da playlist na API.")
            }
        }
    }

    fun generateDeviceCode() {
        viewModelScope.launch {
            val response = authManager?.getDeviceCodeSuspend()

            if (response != null && response.userCode != null) {
                val userCode = response.userCode
                val verificationUrl = response.verificationUriComplete ?: response.verificationUri ?: "auth.tidal.com"
                val expiresIn = response.expiresIn ?: 300
                val interval = response.interval ?: 5


                _authState.value = TidalAuthState.ShowingCode(
                    userCode = userCode,
                    verificationUrl = verificationUrl,
                    expiresIn = expiresIn
                )
                startPolling(response.deviceCode ?: "", interval)
            } else {
                Log.e("TidalViewModel", "Falha ao obter código do dispositivo")
                _authState.value = TidalAuthState.Error("Erro ao gerar código. Verifique sua conexão.")
            }
        }
    }

    private fun startPolling(deviceCode: String, initialInterval: Int) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            var currentInterval = initialInterval

            while (isActive) {
                delay(currentInterval * 1000L)

                val result = authManager?.checkAuthorizationSuspend(deviceCode)
                val tokenData = result?.first
                val error = result?.second

                when (error) {
                    null -> {
                        _isLoggedIn.value = true
                        _authState.value = TidalAuthState.Success
                        loadTidalData()
                        break
                    }
                    "pending" -> {

                    }
                    "slow_down" -> {

                        currentInterval += 5
                        Log.w("TidalViewModel", "API solicitou slow_down. Novo intervalo: $currentInterval s")
                    }
                    "expired" -> {
                        _authState.value = TidalAuthState.Error("O código expirou. Por favor, gere um novo.")
                        break
                    }
                    "network_error" -> {
                        Log.w("TidalViewModel", "Erro de rede no polling. Tentando novamente...")
                    }
                    else -> {
                        Log.e("TidalViewModel", "Erro crítico no polling: $error")
                        _authState.value = TidalAuthState.Error("Falha na autorização: $error")
                        break
                    }
                }
            }
        }
    }

    fun logout() {
        authManager?.logout()
        _isLoggedIn.value = false
        _authState.value = TidalAuthState.Idle
        pollingJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
    }
}
