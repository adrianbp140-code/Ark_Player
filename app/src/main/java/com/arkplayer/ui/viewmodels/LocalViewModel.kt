package com.arkplayer.ui.viewmodels

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class LocalFileItem(
    val name: String,
    val uri: Uri,
    val isDirectory: Boolean,
    val size: Long = 0,
    val mimeType: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val coverArt: ByteArray? = null
)

data class LocalAlbum(
    val name: String,
    val artist: String?,
    val coverArt: ByteArray? = null
)

enum class LocalTab { PASTAS, ALBUNS, ARTISTAS }

data class LocalArtist(
    val name: String,
    val coverArt: ByteArray? = null
)

class LocalViewModel : ViewModel() {
    private val _currentTab = MutableStateFlow(LocalTab.ARTISTAS)
    val currentTab: StateFlow<LocalTab> = _currentTab.asStateFlow()

    private val _currentFolderUri = MutableStateFlow<Uri?>(null)
    val currentFolderUri: StateFlow<Uri?> = _currentFolderUri.asStateFlow()

    private val _items = MutableStateFlow<List<LocalFileItem>>(emptyList())
    val items: StateFlow<List<LocalFileItem>> = _items.asStateFlow()

    private val _albums = MutableStateFlow<List<LocalAlbum>>(emptyList())
    val albums: StateFlow<List<LocalAlbum>> = _albums.asStateFlow()

    private val _artists = MutableStateFlow<List<LocalArtist>>(emptyList())
    val artists: StateFlow<List<LocalArtist>> = _artists.asStateFlow()

    private val _allAudioFiles = MutableStateFlow<List<LocalFileItem>>(emptyList())
    val allAudioFiles: StateFlow<List<LocalFileItem>> = _allAudioFiles.asStateFlow()

    private val _selectedAlbum = MutableStateFlow<LocalAlbum?>(null)
    val selectedAlbum: StateFlow<LocalAlbum?> = _selectedAlbum.asStateFlow()

    private val _selectedArtist = MutableStateFlow<LocalArtist?>(null)
    val selectedArtist: StateFlow<LocalArtist?> = _selectedArtist.asStateFlow()

    private val _selectedAlbumInArtist = MutableStateFlow<LocalAlbum?>(null)
    val selectedAlbumInArtist: StateFlow<LocalAlbum?> = _selectedAlbumInArtist.asStateFlow()

    private val _history = mutableListOf<Uri>()
    private var baseFolderUri: Uri? = null

    fun setTab(tab: LocalTab) {
        _currentTab.value = tab
        _selectedAlbum.value = null
        _selectedArtist.value = null
        _selectedAlbumInArtist.value = null
    }

    fun selectAlbum(album: LocalAlbum?) {
        _selectedAlbum.value = album
    }

    fun selectArtist(artist: LocalArtist?) {
        _selectedArtist.value = artist
        _selectedAlbumInArtist.value = null
    }

    fun selectAlbumInArtist(album: LocalAlbum?) {
        _selectedAlbumInArtist.value = album
    }

    fun navigateToArtistByName(artistName: String) {
        val artist = _artists.value.firstOrNull { it.name.equals(artistName, ignoreCase = true) }
            ?: LocalArtist(name = artistName)
        _currentTab.value = LocalTab.ARTISTAS
        _selectedArtist.value = artist
        _selectedAlbum.value = null
        _selectedAlbumInArtist.value = null
    }

    fun setBaseFolder(uri: Uri, context: Context) {
        baseFolderUri = uri
        _currentFolderUri.value = uri
        _history.clear()
        _history.add(uri)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BASE_FOLDER_URI, uri.toString())
            .apply()
        _currentTab.value = LocalTab.ARTISTAS
        viewModelScope.launch(Dispatchers.IO) {
            loadFiles(uri, context)
            scanMetadataRecursive(uri, context)
        }
    }

    fun restoreBaseFolderIfNeeded(context: Context) {
        if (_currentFolderUri.value != null) return
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BASE_FOLDER_URI, null)
            ?: return
        val uri = saved.toUri()
        val hasPermission = context.contentResolver.persistedUriPermissions
            .any { it.uri == uri && it.isReadPermission }
        if (hasPermission) {
            setBaseFolder(uri, context)
        }
    }

    fun reloadCurrentFolder(context: Context) {
        val currentUri = _currentFolderUri.value ?: return
        val baseUri = baseFolderUri ?: return
        viewModelScope.launch(Dispatchers.IO) {
            loadFiles(currentUri, context)
            scanMetadataRecursive(baseUri, context)
        }
    }

    companion object {
        private const val PREFS_NAME = "ark_player_prefs"
        private const val KEY_BASE_FOLDER_URI = "base_folder_uri"
    }

    private fun loadFiles(uri: Uri, context: Context) {
        val root = DocumentFile.fromTreeUri(context, uri) ?: return
        val fileList = mutableListOf<LocalFileItem>()

        root.listFiles().forEach { file ->
            if (file.isDirectory) {
                fileList.add(LocalFileItem(name = file.name ?: "Desconhecido", uri = file.uri, isDirectory = true))
            } else if (isAudioFile(file.type, file.name)) {
                val fileName = file.name ?: "Desconhecido"
                val isComplexFile = fileName.lowercase().let {
                    it.endsWith(".dsf") || it.endsWith(".dff")
                }
                var title: String? = null
                var artist: String? = null
                var album: String? = null
                var cover: ByteArray? = null

                if (isComplexFile) {

                    try {
                        val dsdExtractor = com.arkplayer.extractor.DsdMetadataExtractor(context)
                        val meta = dsdExtractor.read(file.uri, fileName)
                        if (meta != null) {
                            title = meta.title
                            artist = meta.artist
                            album = meta.album
                            cover = meta.artwork
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("LocalViewModel", "Custom extractor erro: $fileName", e)
                    }
                } else {
                    val mmr = MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(context, file.uri)
                        title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        cover = mmr.embeddedPicture
                    } catch (e: Exception) {

                    } finally {
                        mmr.release()
                    }
                }

                fileList.add(
                    LocalFileItem(
                        name = title ?: file.name?.substringBeforeLast(".") ?: "Desconhecido",
                        uri = file.uri,
                        isDirectory = false,
                        size = file.length(),
                        mimeType = file.type,
                        artist = artist ?: "Artista Desconhecido",
                        album = album ?: "Álbum Desconhecido",
                        coverArt = cover
                    )
                )
            }
        }
        _items.value = fileList.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }

    private fun scanMetadataRecursive(rootUri: Uri, context: Context) {
        val root = DocumentFile.fromTreeUri(context, rootUri) ?: return
        val albumMap = mutableMapOf<String, LocalAlbum>()
        val artistMap = mutableMapOf<String, LocalArtist>()
        val allAudio = mutableListOf<LocalFileItem>()

        fun walk(dir: DocumentFile) {
            dir.listFiles().forEach { file ->
                if (file.isDirectory) {
                    walk(file)
                } else if (isAudioFile(file.type, file.name)) {
                    val fileName = file.name ?: "Sem Nome"
                    val isComplexFile = fileName.lowercase().let {
                        it.endsWith(".dsf") || it.endsWith(".dff")
                    }
                    var titleName: String? = null
                    var albumName: String? = "Álbum Desconhecido"
                    var artistName: String? = "Artista Desconhecido"
                    var cover: ByteArray? = null

                    if (isComplexFile) {

                        try {
                            val dsdExtractor = com.arkplayer.extractor.DsdMetadataExtractor(context)
                            val meta = dsdExtractor.read(file.uri, fileName)
                            if (meta != null) {
                                titleName = meta.title
                                albumName = meta.album ?: "Álbum Desconhecido"
                                artistName = meta.artist ?: "Artista Desconhecido"
                                cover = meta.artwork
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("LocalViewModel", "Custom scan extractor erro: $fileName", e)
                        }
                    } else {
                        val mmr = MediaMetadataRetriever()
                        try {
                            mmr.setDataSource(context, file.uri)
                            titleName = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                            albumName = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "Álbum Desconhecido"
                            artistName = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Artista Desconhecido"
                            cover = mmr.embeddedPicture
                        } catch (e: Exception) {
                        } finally {
                            mmr.release()
                        }
                    }

                    val audioItem = LocalFileItem(
                        name = titleName ?: file.name?.substringBeforeLast(".") ?: "Sem Nome",
                        uri = file.uri,
                        isDirectory = false,
                        artist = artistName!!,
                        album = albumName!!,
                        mimeType = file.type,
                        coverArt = cover
                    )
                    allAudio.add(audioItem)

                    if (!albumMap.containsKey(albumName)) {
                        albumMap[albumName!!] = LocalAlbum(albumName!!, artistName, cover)
                    }
                    if (!artistMap.containsKey(artistName)) {
                        artistMap[artistName!!] = LocalArtist(artistName!!, cover)
                    }
                }
            }
        }

        walk(root)
        _albums.value = albumMap.values.toList().sortedBy { it.name }
        _artists.value = artistMap.values.toList().sortedBy { it.name }
        _allAudioFiles.value = allAudio
    }

    fun openFolder(item: LocalFileItem, context: Context) {
        if (item.isDirectory) {
            _history.add(item.uri)
            _currentFolderUri.value = item.uri
            viewModelScope.launch(Dispatchers.IO) {
                loadFiles(item.uri, context)
            }
        }
    }

    fun goBack(context: Context): Boolean {
        if (_selectedAlbum.value != null) {
            _selectedAlbum.value = null
            return true
        }
        if (_selectedArtist.value != null) {
            _selectedArtist.value = null
            return true
        }
        if (_history.size > 1) {
            _history.removeAt(_history.size - 1)
            val previousUri = _history.last()
            _currentFolderUri.value = previousUri
            viewModelScope.launch(Dispatchers.IO) {
                loadFiles(previousUri, context)
            }
            return true
        }
        return false
    }

    private fun isAudioFile(mimeType: String?, fileName: String? = null): Boolean {
        if (mimeType?.startsWith("audio/") == true) return true
        val extensions = listOf(".mp3", ".flac", ".wav", ".aac", ".mp4", ".m4a", ".eac3", ".ac4", ".ogg", ".opus", ".dsd", ".dsf", ".dff", ".mlp", ".alac", ".aiff", ".aif", ".wv", ".mka")
        return fileName?.let { name ->
            extensions.any { ext -> name.endsWith(ext, ignoreCase = true) }
        } ?: false
    }

    private fun cleanFileNameForDisplay(raw: String?): String {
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
        return titleText.ifEmpty { raw.substringBeforeLast(".").trim() }
    }
}
