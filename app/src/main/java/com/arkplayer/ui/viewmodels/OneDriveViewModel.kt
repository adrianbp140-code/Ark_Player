package com.arkplayer.ui.viewmodels

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.arkplayer.auth.OneDriveAuthManager
import com.arkplayer.auth.OneDriveDriveItem
import com.arkplayer.auth.OneDriveAudio
import com.arkplayer.auth.OneDriveThumbnailSet
import com.arkplayer.auth.OneDriveThumbnail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers

enum class OneDriveTab {
    PASTAS
}

data class OneDriveAlbum(
    val name: String,
    val artist: String?,
    val coverUrl: String?,
    val lastModified: String?,
    val items: List<OneDriveDriveItem>
)

data class OneDriveArtist(
    val name: String,
    val items: List<OneDriveDriveItem>
)

class OneDriveViewModel : ViewModel() {
    private companion object {
        const val ONEDRIVE_DSD_METADATA_BYTES = 2L * 1024L * 1024L
    }

    private var authManager: OneDriveAuthManager? = null

    private val _currentTab = MutableStateFlow(OneDriveTab.PASTAS)
    val currentTab = _currentTab.asStateFlow()

    private val _items = MutableStateFlow<List<OneDriveDriveItem>>(emptyList())
    val items = _items.asStateFlow()

    private val _albums = MutableStateFlow<List<OneDriveAlbum>>(emptyList())
    val albums = _albums.asStateFlow()

    private val _artists = MutableStateFlow<List<OneDriveArtist>>(emptyList())
    val artists = _artists.asStateFlow()

    private val _currentPath = MutableStateFlow<List<Pair<String, String?>>>(listOf("OneDrive" to null))
    val currentPath = _currentPath.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private val allowedExtensions = listOf("flac", "wav", "aac", "mp4", "mp3", "eac3", "ac4", "dsd", "dsf", "dff", "mlp", "alac", "aiff", "aif", "wv", "mka", "ogg", "opus", "m4a")

    private var appContext: Context? = null

    fun init(context: Context) {
        if (authManager == null) {
            val app = context.applicationContext as com.arkplayer.ArkPlayerApplication
            authManager = app.oneDriveAuthManager
            appContext = context.applicationContext
            loadItems()
        }
    }

    fun setTab(tab: OneDriveTab) {
        _currentTab.value = tab
    }


    fun loadItems(folderId: String? = null) {
        _isLoading.value = true
        _errorMessage.value = null
        authManager?.fetchDriveItems(folderId) { driveItems, errorCode ->
            viewModelScope.launch(Dispatchers.Main) {
                if (driveItems == null) {
                    val msg = when(errorCode) {
                        401 -> "Sessão expirada (401). Faça login novamente no menu lateral."
                        403 -> "Acesso negado (403). Verifique as permissões da sua conta."
                        404 -> "Pasta não encontrada (404)."
                        else -> "Erro de rede ou API ($errorCode). Verifique sua conexão."
                    }
                    _errorMessage.value = msg
                    _items.value = emptyList()
                    _isLoading.value = false
                    return@launch
                }

                val rawList = driveItems


                val filteredList = rawList.filter { item ->
                    val isFolder = item.folder != null
                    if (isFolder) {
                        true
                    } else {

                        val name = item.name.lowercase()
                        allowedExtensions.any { ext -> name.endsWith(".$ext") }
                    }
                }

                _items.value = filteredList
                _isLoading.value = false



            }
        }
    }











    private fun enrichDsdMetadata(items: List<OneDriveDriveItem>) {
        val dsdItems = items.filter { item ->
            item.folder == null &&
            item.audio == null &&
            item.name.lowercase().let { it.endsWith(".dsf") || it.endsWith(".dff") } &&
            item.downloadUrl != null
        }
        if (dsdItems.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            val client = okhttp3.OkHttpClient()
            val enriched = mutableMapOf<String, OneDriveDriveItem>()

            for (item in dsdItems) {
                launch(Dispatchers.IO) {
                    try {
                        val ext = item.name.substringAfterLast('.', "dsf").lowercase()
                        val isDsf = ext == "dsf"


                        val tempFile = java.io.File.createTempFile("od_meta_", ".$ext", appContext?.cacheDir ?: return@launch)
                        try {
                            if (isDsf) {
                                prepareDsfTempFile(client, item.downloadUrl!!, tempFile)
                            } else {

                                val dffBytes = downloadRange(client, item.downloadUrl!!, 0, ONEDRIVE_DSD_METADATA_BYTES - 1)
                                if (dffBytes != null) tempFile.writeBytes(dffBytes)
                            }

                            if (!tempFile.exists() || tempFile.length() == 0L) return@launch


                            val extractor = com.arkplayer.extractor.DsdMetadataExtractor(appContext!!)
                            val meta = extractor.read(android.net.Uri.fromFile(tempFile), item.name) ?: return@launch

                            val title = meta.title ?: cleanFileName(item.name)
                            val artist = meta.artist
                            val album = meta.album


                            var coverUri: String? = null
                            if (meta.artwork != null) {
                                coverUri = extractor.saveArtworkToCache(meta.artwork, android.net.Uri.parse(item.downloadUrl), album)
                            }

                            if (title != null || artist != null || album != null || coverUri != null) {
                                val enrichedItem = item.copy(
                                    audio = OneDriveAudio(
                                        album = album,
                                        artist = artist,
                                        title = title
                                    ),
                                    thumbnails = if (coverUri != null) {
                                        listOf(OneDriveThumbnailSet(
                                            medium = OneDriveThumbnail(url = coverUri)
                                        ))
                                    } else item.thumbnails
                                )
                                synchronized(enriched) {
                                    enriched[item.id] = enrichedItem
                                }


                                viewModelScope.launch(Dispatchers.Main) {
                                    val current = _items.value.toMutableList()
                                    val index = current.indexOfFirst { it.id == item.id }
                                    if (index != -1) {
                                        current[index] = enrichedItem
                                        _items.value = current
                                    }
                                }
                            }
                        } finally {
                            tempFile.delete()
                        }
                    } catch (e: Exception) {
                        Log.w("OneDrive", "DSD enrich falhou para ${item.name}: ${e.message}")
                    }
                }
            }

            if (enriched.isNotEmpty()) {

                val current = _items.value.toMutableList()
                for (i in current.indices) {
                    enriched[current[i].id]?.let { current[i] = it }
                }
                _items.value = current
            }
        }
    }




    private fun prepareDsfTempFile(client: okhttp3.OkHttpClient, url: String, tempFile: java.io.File) {

        val headerBytes = downloadRange(client, url, 0, 27) ?: return
        if (headerBytes.size < 28) return


        val metaOffset = java.nio.ByteBuffer.wrap(headerBytes, 20, 8)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .getLong()

        if (metaOffset <= 0) return


        val tagBytes = downloadRange(client, url, metaOffset, metaOffset + ONEDRIVE_DSD_METADATA_BYTES - 1) ?: return


        java.io.RandomAccessFile(tempFile, "rw").use { raf ->
            raf.setLength(metaOffset + tagBytes.size)
            raf.seek(0)
            raf.write(headerBytes)
            raf.seek(metaOffset)
            raf.write(tagBytes)
        }
    }

    private fun downloadRange(client: okhttp3.OkHttpClient, url: String, start: Long, end: Long): ByteArray? {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("Range", "bytes=$start-$end")
            .build()

        val response = client.newCall(request).execute()
        if (!response.isSuccessful && response.code != 206) {
            response.close()
            return null
        }

        val bytes = response.body?.bytes()
        response.close()
        return bytes
    }


    fun openFolder(folder: OneDriveDriveItem) {
        val newPath = _currentPath.value.toMutableList()
        newPath.add(folder.name to folder.id)
        _currentPath.value = newPath
        loadItems(folder.id)
    }

    fun goBack(): Boolean {
        if (_currentPath.value.size > 1) {
            val newPath = _currentPath.value.toMutableList()
            newPath.removeAt(newPath.size - 1)
            _currentPath.value = newPath
            loadItems(newPath.last().second)
            return true
        }
        return false
    }




    fun cleanFileName(raw: String?): String {
        if (raw == null) return "Desconhecido"
        var titleText: String = raw


        val extensions = listOf(".flac", ".mp3", ".m4a", ".mp4", ".wav", ".aac", ".ogg", ".opus", ".dsd", ".dsf", ".dff", ".mlp", ".alac", ".aiff", ".aif", ".wv", ".mka")
        for (ext in extensions) {
            if (titleText.lowercase().endsWith(ext)) {
                titleText = titleText.dropLast(ext.length).trim()
                break
            }
        }


        titleText = titleText.replace(Regex("""^\d{1,3}\s*[.\-)\]]\s*|^\d{1,3}\s+"""), "").trim()

        return titleText.ifEmpty { raw.trim() }
    }
}
