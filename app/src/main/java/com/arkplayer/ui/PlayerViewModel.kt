package com.arkplayer.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.arkplayer.auth.toTidalImageUrl
import com.arkplayer.playback.AppPreferences
import com.arkplayer.playback.SpectrumPcmTap
import com.arkplayer.playback.PlaybackService
import com.arkplayer.usb.UsbDacDetector
import com.arkplayer.usb.UsbDacInfo
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

enum class BadgeKind {
    None,
    Lossless16,
    HiRes24,
    HiRes32,
    UltraHiRes,
    Dsd,
    Atmos
}

data class PlayerBadgeInfo(
    val text: String = "",
    val kind: BadgeKind = BadgeKind.None,
    val isPulsing: Boolean = false
)

data class AudioFormatInfo(
    val mediaId: String = "",
    val codec: String = "",
    val bitDepth: String = "---",
    val sampleRate: String = "---",
    val channels: String = "",
    val bitrate: String = "",
    val isTidal: Boolean = false,
    val badge: PlayerBadgeInfo = PlayerBadgeInfo()
)

enum class SpectrumVisualizationMode(val preferenceValue: String) {
    Cover("cover"),
    Horizontal("horizontal"),
    HorizontalOutline("horizontal_outline");

    fun next(): SpectrumVisualizationMode =
        when (this) {
            Cover -> Horizontal
            Horizontal -> HorizontalOutline
            HorizontalOutline -> Cover
        }

    companion object {
        fun fromPreference(value: String?): SpectrumVisualizationMode =
            entries.firstOrNull { it.preferenceValue == value } ?: Cover
    }
}

class PlayerViewModel : ViewModel() {

    private companion object {
        const val ONEDRIVE_METADATA_HEAD_BYTES = 1L * 1024L * 1024L
        const val ONEDRIVE_METADATA_TAIL_BYTES = 2L * 1024L * 1024L
        const val ONEDRIVE_DSD_ID3_MAX_BYTES = 2L * 1024L * 1024L
    }

    private var appContext: Context? = null

    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val controller: MediaController?
        get() = try {
            if (controllerFuture?.isDone == true) controllerFuture?.get() else null
        } catch (e: Exception) {
            null
        }

    private var tidalAuthManager: com.arkplayer.auth.TidalAuthManager? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration = _duration.asStateFlow()

    private val _mediaMetadata = MutableStateFlow(MediaMetadata.EMPTY)
    val mediaMetadata = _mediaMetadata.asStateFlow()

    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode = _repeatMode.asStateFlow()

    private val _shuffleModeEnabled = MutableStateFlow(false)
    val shuffleModeEnabled = _shuffleModeEnabled.asStateFlow()

    private val _audioFormatInfo = MutableStateFlow(AudioFormatInfo())
    val audioFormatInfo = _audioFormatInfo.asStateFlow()

    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError = _playbackError.asStateFlow()

    fun clearPlaybackError() {
        _playbackError.value = null
    }

    private val _currentPlaylist =
        MutableStateFlow<List<androidx.media3.common.MediaItem>>(emptyList())
    val currentPlaylist = _currentPlaylist.asStateFlow()

    private val _currentMediaIndex = MutableStateFlow(0)
    val currentMediaIndex = _currentMediaIndex.asStateFlow()

    private val _audioOutput = MutableStateFlow("Speaker")
    val audioOutput = _audioOutput.asStateFlow()

    private val _usbDacInfo = MutableStateFlow(UsbDacInfo())
    val usbDacInfo = _usbDacInfo.asStateFlow()

    private val _isReplayGainEnabled = MutableStateFlow(false)
    val isReplayGainEnabled = _isReplayGainEnabled.asStateFlow()

    private val _exclusiveModeEnabled = MutableStateFlow(false)
    val exclusiveModeEnabled = _exclusiveModeEnabled.asStateFlow()

    private val _spectrumVisualizationMode =
        MutableStateFlow(SpectrumVisualizationMode.Cover)
    val spectrumVisualizationMode = _spectrumVisualizationMode.asStateFlow()

    private var metadataJob: kotlinx.coroutines.Job? = null
    private var onDemandJob: kotlinx.coroutines.Job? = null

    private var lastMediaId: String? = null
    private var rendererSynced = false
    private var pendingSyncInfo: Bundle? = null
    private var lastAutoSkipTime = 0L

    private var tidalToken: String? = null
    private var tidalTrackList = listOf<com.arkplayer.auth.TidalTrack>()
    private val pendingTidalTracks =
        mutableMapOf<Int, com.arkplayer.auth.TidalTrack>()

    private var oneDriveAuthManager: com.arkplayer.auth.OneDriveAuthManager? = null
    private var oneDriveTrackList = listOf<com.arkplayer.auth.OneDriveDriveItem>()
    private val pendingOneDriveItems =
        mutableMapOf<Int, com.arkplayer.auth.OneDriveDriveItem>()
    private val retriedOneDriveMediaIds = mutableSetOf<String>()

    fun connectToService(context: Context) {
        val app = context.applicationContext as com.arkplayer.ArkPlayerApplication

        appContext = app
        tidalAuthManager = app.tidalAuthManager
        oneDriveAuthManager = app.oneDriveAuthManager

        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )

        controllerFuture = MediaController.Builder(context, sessionToken)
            .setListener(object : MediaController.Listener {
                override fun onCustomCommand(
                    controller: MediaController,
                    command: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    if (command.customAction == "SYNC_TECH_INFO") {
                        val mediaId = args.getString("media_id")
                        val currentMediaId = controller.currentMediaItem?.mediaId

                        if (mediaId == currentMediaId) {
                            applySyncInfo(args)
                            pendingSyncInfo = null
                        } else {
                            pendingSyncInfo = args
                        }
                    }

                    return Futures.immediateFuture(
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    )
                }
            })
            .buildAsync()

        controllerFuture?.addListener(
            {
                setupPlayerListener()
                startPositionUpdater()
                updateAudioOutput(context)

                val prefs = context.getSharedPreferences(
                    "arkplayer_prefs",
                    Context.MODE_PRIVATE
                )

                val replayGainEnabled =
                    prefs.getBoolean("replay_gain_enabled", false)

                _isReplayGainEnabled.value = replayGainEnabled
                _spectrumVisualizationMode.value =
                    SpectrumVisualizationMode.fromPreference(
                        prefs.getString("spectrum_visualization_mode", null)
                    )
                SpectrumPcmTap.setEnabled(_spectrumVisualizationMode.value != SpectrumVisualizationMode.Cover)
                syncReplayGainWithService(replayGainEnabled)

                AppPreferences.load(context)


                _exclusiveModeEnabled.value = false
            },
            MoreExecutors.directExecutor()
        )
    }

    private fun syncReplayGainWithService(enabled: Boolean) {
        controller?.let {
            val bundle = Bundle().apply {
                putBoolean("enabled", enabled)
            }

            it.sendCustomCommand(
                SessionCommand("ACTION_REPLAY_GAIN", Bundle.EMPTY),
                bundle
            )
        }
    }

    fun toggleReplayGain(context: Context) {
        val newValue = !_isReplayGainEnabled.value

        _isReplayGainEnabled.value = newValue

        val prefs = context.getSharedPreferences(
            "arkplayer_prefs",
            Context.MODE_PRIVATE
        )

        prefs.edit()
            .putBoolean("replay_gain_enabled", newValue)
            .apply()

        syncReplayGainWithService(newValue)
    }





    fun getCurrentPositionUs(): Long {
        val c = controller ?: return 0L
        return c.currentPosition * 1000L
    }

    fun cycleSpectrumVisualizationMode(context: Context) {
        val nextMode = _spectrumVisualizationMode.value.next()
        _spectrumVisualizationMode.value = nextMode
        SpectrumPcmTap.setEnabled(nextMode != SpectrumVisualizationMode.Cover)

        context.getSharedPreferences("arkplayer_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("spectrum_visualization_mode", nextMode.preferenceValue)
            .apply()
    }

    fun setExclusiveMode(context: Context, enabled: Boolean) {

        _exclusiveModeEnabled.value = false
        AppPreferences.setExclusiveMode(context, false)
    }

    fun toggleExclusiveMode(context: Context) {
        setExclusiveMode(context, false)
    }

    fun updateAudioOutput(context: Context) {
        val audioManager =
            context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

        val devices =
            audioManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)

        var output = "Speaker"
        var foundUsb = false

        for (device in devices) {
            when (device.type) {
                android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
                android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY,
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> {
                    foundUsb = true
                    break
                }

                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                    output = "Bluetooth"
                }
            }
        }

        if (foundUsb) {
            val dacInfo = UsbDacDetector.detect(context)
            _usbDacInfo.value = dacInfo
            output =
                if (dacInfo.displayName.isNotBlank()) dacInfo.displayName else "USB DAC"
        } else {
            _usbDacInfo.value = UsbDacInfo(isConnected = false)
        }

        _audioOutput.value = output
    }

    private fun setupPlayerListener() {
        controller?.addListener(object : Player.Listener {

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val currentItem = controller?.currentMediaItem
                val currentMetadata = currentItem?.mediaMetadata

                val finalArtwork =
                    mediaMetadata.artworkData ?: currentMetadata?.artworkData

                val finalTitle =
                    mediaMetadata.title ?: currentMetadata?.title

                val finalArtist =
                    mediaMetadata.artist ?: currentMetadata?.artist

                val finalAlbum =
                    mediaMetadata.albumTitle ?: currentMetadata?.albumTitle

                val mergedExtras =
                    mediaMetadata.extras ?: currentMetadata?.extras

                val finalMetadata = mediaMetadata.buildUpon()
                    .setTitle(finalTitle)
                    .setArtist(finalArtist)
                    .setAlbumTitle(finalAlbum)
                    .apply {
                        if (finalArtwork != null) {
                            setArtworkData(
                                finalArtwork,
                                MediaMetadata.PICTURE_TYPE_FRONT_COVER
                            )
                        }
                        if (mergedExtras != null) {
                            setExtras(mergedExtras)
                        }
                    }
                    .build()

                _mediaMetadata.value = finalMetadata

                val extras = finalMetadata.extras ?: return

                val metaDuration = extras.getLong("duration_ms", 0L)
                if (metaDuration > 0L) {
                    _duration.value = metaDuration
                }

                val isTidal = extras.getBoolean("isTidal", false)
                val isPending = extras.getBoolean("isPending", false)
                val isExtracted = extras.getBoolean("isExtracted", false)

                if (isTidal && !isPending && !rendererSynced) {
                    updateAudioFormatBadge(
                        mediaId = currentItem?.mediaId,
                        codec = extras.getString("codec") ?: "FLAC",
                        bitDepth = extras.getString("bitDepth") ?: "---",
                        sampleRate = extras.getString("sampleRate") ?: "---",
                        channels = extras.getString("channels"),
                        mime = currentItem?.localConfiguration?.mimeType,
                        ext = extras.getString("source_ext"),
                        channelCount = extras.getInt("channels_count", 0),
                        bitrate = extras.getString("bitrate") ?: "Variable",
                        isTidal = true
                    )
                } else if (isExtracted && !rendererSynced) {
                    val extractedChannels = extras.getInt("channels", 0)

                    updateAudioFormatBadge(
                        mediaId = currentItem?.mediaId,
                        codec = extras.getString("codec") ?: "UNKNOWN",
                        bitDepth = extras.getString("bitDepth"),
                        sampleRate = extras.getString("sampleRate"),
                        channels = null,
                        mime = currentItem?.localConfiguration?.mimeType,
                        ext = extras.getString("source_ext"),
                        channelCount = extractedChannels,
                        bitrate = extras.getString("bitrate") ?: "",
                        isTidal = false
                    )
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    val playerDuration = controller?.duration ?: 0L
                    val currentItem = controller?.currentMediaItem
                    val extras = currentItem?.mediaMetadata?.extras
                    val forcedDuration = extras?.getLong("duration_ms", 0L) ?: 0L

                    if (
                        playerDuration > 0L &&
                        playerDuration != androidx.media3.common.C.TIME_UNSET
                    ) {
                        _duration.value = playerDuration
                    } else if (forcedDuration > 0L) {
                        _duration.value = forcedDuration
                    }
                }
            }

            override fun onTimelineChanged(
                timeline: androidx.media3.common.Timeline,
                reason: Int
            ) {
                updatePlaylist()

                controller?.let { player ->
                    val playerDuration = player.duration

                    if (
                        playerDuration > 0L &&
                        playerDuration != androidx.media3.common.C.TIME_UNSET
                    ) {
                        _duration.value = playerDuration
                    }
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _repeatMode.value = repeatMode
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _shuffleModeEnabled.value = shuffleModeEnabled
            }

            override fun onMediaItemTransition(
                mediaItem: androidx.media3.common.MediaItem?,
                reason: Int
            ) {
                SpectrumPcmTap.invalidateOffset()

                val newIndex = controller?.currentMediaItemIndex ?: 0

                _currentMediaIndex.value = newIndex
                updatePlaylist()

                val currentItem = mediaItem ?: return
                val currentId = currentItem.mediaId
                val transitionMediaId = currentId

                val extras = currentItem.mediaMetadata.extras

                val ext =
                    extras?.getString("source_ext")
                        ?: currentItem.localConfiguration?.uri
                            ?.toString()
                            ?.substringBefore("?")
                            ?.substringAfterLast('.', "")
                            ?.lowercase()

                rendererSynced = false
                pendingSyncInfo = null

                _audioFormatInfo.value = AudioFormatInfo()

                updateAudioFormatBadge(
                    mediaId = currentId,
                    codec = extras?.getString("codec")
                        ?: guessCodecFromExtension(ext.orEmpty()),
                    bitDepth = extras?.getString("bitDepth"),
                    sampleRate = extras?.getString("sampleRate"),
                    channels = null,
                    mime = currentItem.localConfiguration?.mimeType,
                    ext = ext,
                    channelCount = extras?.getInt("channels", 0) ?: 0,
                    bitrate = extras?.getString("bitrate") ?: "",
                    isTidal = extras?.getBoolean("isTidal", false) == true
                )

                if (currentId != lastMediaId) {
                    lastMediaId = currentId

                    onMediaMetadataChanged(currentItem.mediaMetadata)

                    _currentPosition.value = controller?.currentPosition ?: 0L

                    val immediateDuration = controller?.duration ?: 0L

                    if (
                        immediateDuration > 0 &&
                        immediateDuration != androidx.media3.common.C.TIME_UNSET
                    ) {
                        _duration.value = immediateDuration
                    } else {
                        val extrasDuration =
                            currentItem.mediaMetadata.extras
                                ?.getLong("android.media.metadata.duration", 0L)
                                ?: currentItem.mediaMetadata.extras
                                    ?.getLong("duration_ms", 0L)
                                ?: 0L

                        _duration.value =
                            if (extrasDuration > 0) extrasDuration else 0L
                    }
                }

                val isOneDrive = currentId.startsWith("onedrive_")
                val isLocal = currentId.startsWith("local_")

                onDemandJob?.cancel()

                onDemandJob = viewModelScope.launch(Dispatchers.IO) {
                    if (isOneDrive) {
                        val oneDriveAuth = oneDriveAuthManager
                            ?: (appContext as? com.arkplayer.ArkPlayerApplication)?.oneDriveAuthManager

                        if (oneDriveAuth != null) {
                            resolveCurrentOneDriveIfPending(
                                index = newIndex,
                                authManager = oneDriveAuth,
                                transitionMediaId = transitionMediaId
                            )

                            preResolveNextOneDriveItem(
                                currentIndex = newIndex,
                                authManager = oneDriveAuth,
                                transitionMediaId = transitionMediaId
                            )
                        }

                        val latestItem =
                            withContext(Dispatchers.Main) {
                                controller?.currentMediaItem
                            } ?: currentItem

                        extractOneDriveMetadata(
                            index = newIndex,
                            item = latestItem,
                            transitionMediaId = transitionMediaId
                        )
                        return@launch
                    } else if (isLocal) {
                        extractLocalFileMetadata(
                            index = newIndex,
                            item = currentItem,
                            transitionMediaId = transitionMediaId
                        )
                    }

                    val authManager = tidalAuthManager ?: return@launch
                    val token = authManager.getValidAccessToken() ?: return@launch

                    tidalToken = token

                    resolveCurrentTrackIfPending(
                        index = newIndex,
                        authManager = authManager,
                        token = token,
                        transitionMediaId = transitionMediaId
                    )

                    preResolveNextTrack(
                        currentIndex = newIndex,
                        authManager = authManager,
                        token = token,
                        transitionMediaId = transitionMediaId
                    )
                }
            }

            override fun onPlayerError(
                error: androidx.media3.common.PlaybackException
            ) {
                Log.e("PlayerViewModel", "ExoPlayer error: ${error.message}", error)

                if (tryRecoverOneDriveError()) {
                    return
                }

                val now = System.currentTimeMillis()

                if (now - lastAutoSkipTime < 1500L) {
                    _playbackError.value = "Erro ao reproduzir a faixa."
                    return
                }

                lastAutoSkipTime = now
                _playbackError.value = "Erro ao reproduzir a faixa, pulando..."

                viewModelScope.launch {
                    delay(250)

                    controller?.let { player ->
                        if (player.hasNextMediaItem()) {
                            player.seekToNextMediaItem()
                            player.play()
                        }
                    }
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                _currentMediaIndex.value = controller?.currentMediaItemIndex ?: 0
                updatePlaylist()

                val player = controller ?: return
                val extras = player.mediaMetadata.extras

                var dynamicBitrate = -1

                var selectedFormat: androidx.media3.common.Format? = null

                for (group in tracks.groups) {
                    if (
                        group.type == androidx.media3.common.C.TRACK_TYPE_AUDIO &&
                        group.isSelected
                    ) {
                        try {
                            selectedFormat = group.getTrackFormat(0)
                            dynamicBitrate = selectedFormat.bitrate
                        } catch (_: Exception) {
                        }
                        break
                    }
                }

                if (extras != null && extras.getBoolean("isTidal", false)) {
                    val isAtmos = extras.getBoolean("isAtmos", false)

                    val fallbackBitrate =
                        extras.getString("bitrate") ?: "Variable"

                    val finalBitrate =
                        if (dynamicBitrate > 0) {
                            "${dynamicBitrate / 1000} kbps"
                        } else if (isAtmos) {
                            ""
                        } else {
                            fallbackBitrate
                        }

                    updateAudioFormatBadge(
                        mediaId = player.currentMediaItem?.mediaId,
                        codec = extras.getString("codec") ?: "FLAC",
                        bitDepth = extras.getString("bitDepth") ?: "---",
                        sampleRate = extras.getString("sampleRate") ?: "---",
                        channels = extras.getString("channels"),
                        mime = selectedFormat?.sampleMimeType,
                        ext = extras.getString("source_ext"),
                        channelCount = extras.getInt("channels", 0),
                        bitrate = finalBitrate,
                        isTidal = true
                    )

                    return
                }

                if (rendererSynced) {
                    if (dynamicBitrate > 0) {
                        val current = _audioFormatInfo.value
                        _audioFormatInfo.value =
                            current.copy(bitrate = "${dynamicBitrate / 1000} kbps")
                    }
                    return
                }

                val format = selectedFormat ?: return

                val codecRaw =
                    listOfNotNull(
                        format.sampleMimeType,
                        format.codecs
                    ).joinToString(" ")

                val channelCount = format.channelCount

                val formattedCodec =
                    getFriendlyCodecName(codecRaw, channelCount)

                val isAtmos = formattedCodec == "Dolby Atmos"

                val sampleRateRaw =
                    if (isAtmos) {
                        ""
                    } else if (format.sampleRate > 0) {
                        "${format.sampleRate / 1000.0} kHz"
                    } else {
                        ""
                    }

                val channelsRaw =
                    if (isAtmos) {
                        ""
                    } else {
                        formatChannels(channelCount)
                    }

                val bitDepthRaw =
                    if (isAtmos) {
                        ""
                    } else {
                        when (format.pcmEncoding) {
                            androidx.media3.common.C.ENCODING_PCM_8BIT -> "8 bit"

                            androidx.media3.common.C.ENCODING_PCM_16BIT,
                            androidx.media3.common.C.ENCODING_PCM_16BIT_BIG_ENDIAN -> "16 bit"

                            androidx.media3.common.C.ENCODING_PCM_24BIT -> "24 bit"

                            androidx.media3.common.C.ENCODING_PCM_32BIT -> "32 bit"

                            androidx.media3.common.C.ENCODING_PCM_FLOAT -> {
                                val current = _audioFormatInfo.value.bitDepth
                                if (
                                    current.contains("16") ||
                                    current.contains("24") ||
                                    current.contains("1 bit")
                                ) {
                                    current
                                } else {
                                    ""
                                }
                            }

                            else -> ""
                        }
                    }

                val bitrateRaw =
                    if (format.bitrate > 0) {
                        "${format.bitrate / 1000} kbps"
                    } else {
                        "Variável"
                    }

                val current = _audioFormatInfo.value

                if (
                    current.codec.isEmpty() ||
                    current.codec == "UNKNOWN" ||
                    current.badge.text.isBlank() ||
                    isWeakCodec(current.codec) ||
                    isStrongCodec(formattedCodec)
                ) {
                    updateAudioFormatBadge(
                        mediaId = player.currentMediaItem?.mediaId,
                        codec = formattedCodec,
                        bitDepth = bitDepthRaw,
                        sampleRate = sampleRateRaw,
                        channels = channelsRaw,
                        mime = format.sampleMimeType,
                        ext = player.currentMediaItem
                            ?.mediaMetadata
                            ?.extras
                            ?.getString("source_ext"),
                        channelCount = channelCount,
                        bitrate = bitrateRaw,
                        isTidal = false
                    )
                }
            }
        })
    }

    private fun startPositionUpdater() {
        viewModelScope.launch {
            var updateCounter = 0

            while (true) {
                _currentPosition.value = controller?.currentPosition ?: 0L

                updateCounter++

                if (updateCounter >= 10) {
                    appContext?.let { updateAudioOutput(it) }
                    updateCounter = 0
                }

                delay(16)
            }
        }
    }

    private fun tryRecoverOneDriveError(): Boolean {
        val player = controller ?: return false
        val failedItem = player.currentMediaItem ?: return false
        val mediaId = failedItem.mediaId

        if (!mediaId.startsWith("onedrive_")) return false
        if (!retriedOneDriveMediaIds.add(mediaId)) return false

        val failedIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        val failedPosition = player.currentPosition.coerceAtLeast(0L)

        _playbackError.value = "Reconectando ao OneDrive..."

        onDemandJob?.cancel()
        onDemandJob = viewModelScope.launch(Dispatchers.IO) {
            val authManager = oneDriveAuthManager
                ?: (appContext as? com.arkplayer.ArkPlayerApplication)?.oneDriveAuthManager

            if (authManager == null) {
                skipOneDriveAfterRecoveryFailure()
                return@launch
            }

            val originalItem = oneDriveTrackList.getOrNull(failedIndex)
            val refreshedItem =
                if (originalItem != null) {
                    buildOneDriveMediaItem(authManager, originalItem)
                } else {
                    val itemId =
                        failedItem.mediaMetadata.extras?.getString("onedrive_item_id")
                            ?: mediaId.removePrefix("onedrive_")

                    val freshUrl = authManager.getFreshDownloadUrl(itemId)
                        ?: run {
                            skipOneDriveAfterRecoveryFailure()
                            return@launch
                        }

                    failedItem.buildUpon()
                        .setUri(freshUrl)
                        .build()
                }

            withContext(Dispatchers.Main) {
                val current = controller ?: return@withContext
                if (current.currentMediaItem?.mediaId != mediaId) {
                    return@withContext
                }

                current.replaceMediaItem(failedIndex, refreshedItem)
                current.seekTo(failedIndex, failedPosition)
                current.prepare()
                current.play()
            }
        }

        return true
    }

    private suspend fun skipOneDriveAfterRecoveryFailure() {
        withContext(Dispatchers.Main) {
            _playbackError.value = "Erro ao reproduzir a faixa, pulando..."

            controller?.let { player ->
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.play()
                }
            }
        }
    }

    fun playMediaList(
        mediaItems: List<com.arkplayer.ui.viewmodels.LocalFileItem>,
        startIndex: Int = 0
    ) {
        onDemandJob?.cancel()
        pendingTidalTracks.clear()
        pendingOneDriveItems.clear()
        oneDriveTrackList = emptyList()
        retriedOneDriveMediaIds.clear()

        val itemsToPlay = mediaItems.map { item ->
            val ext = item.name.substringAfterLast('.', "").lowercase()
            val initialCodec = guessCodecFromExtension(ext)

            val metadataBuilder = MediaMetadata.Builder()
                .setTitle(item.name.substringBeforeLast("."))

            item.artist
                ?.takeIf { it.isNotBlank() }
                ?.let { metadataBuilder.setArtist(it) }

            item.album
                ?.takeIf { it.isNotBlank() }
                ?.let { metadataBuilder.setAlbumTitle(it) }

            if (item.coverArt != null) {
                metadataBuilder.setArtworkData(
                    item.coverArt,
                    MediaMetadata.PICTURE_TYPE_FRONT_COVER
                )
            }

            val extras = Bundle().apply {
                putBoolean("isLocal", true)
                putString("source_ext", ext)
                putString("codec", initialCodec)

                if (initialCodec == "DSD") {
                    putString("bitDepth", "1 bit")
                }
            }

            androidx.media3.common.MediaItem.Builder()
                .setUri(item.uri)
                .setMediaId("local_${item.uri.hashCode()}")
                .setMediaMetadata(
                    metadataBuilder
                        .setExtras(extras)
                        .build()
                )
                .build()
        }

        controller?.setMediaItems(
            itemsToPlay,
            startIndex,
            androidx.media3.common.C.TIME_UNSET
        )

        controller?.prepare()
        controller?.play()
    }

    fun playOneDriveList(
        mediaItems: List<com.arkplayer.auth.OneDriveDriveItem>,
        startIndex: Int = 0
    ) {
        onDemandJob?.cancel()
        pendingTidalTracks.clear()
        pendingOneDriveItems.clear()
        retriedOneDriveMediaIds.clear()

        if (mediaItems.isEmpty()) return

        val safeStartIndex = startIndex.coerceIn(mediaItems.indices)
        oneDriveTrackList = mediaItems

        onDemandJob = viewModelScope.launch(Dispatchers.IO) {
            val authManager = oneDriveAuthManager
                ?: (appContext as? com.arkplayer.ArkPlayerApplication)?.oneDriveAuthManager

            val clickedItem =
                if (authManager != null) {
                    buildOneDriveMediaItem(authManager, mediaItems[safeStartIndex])
                } else {
                    buildOneDriveMediaItem(mediaItems[safeStartIndex], mediaItems[safeStartIndex].downloadUrl, false)
                }

            val queue = mediaItems.mapIndexed { index, item ->
                if (index == safeStartIndex) {
                    clickedItem
                } else {
                    pendingOneDriveItems[index] = item
                    buildOneDriveMediaItem(item, item.downloadUrl, true)
                }
            }

            withContext(Dispatchers.Main) {
                controller?.setMediaItems(
                    queue,
                    safeStartIndex,
                    androidx.media3.common.C.TIME_UNSET
                )

                controller?.prepare()
                controller?.play()
            }

            if (authManager != null) {
                preResolveNextOneDriveItem(
                    currentIndex = safeStartIndex,
                    authManager = authManager,
                    transitionMediaId = "onedrive_${mediaItems[safeStartIndex].id}"
                )
            }
        }
    }

    private suspend fun buildOneDriveMediaItem(
        authManager: com.arkplayer.auth.OneDriveAuthManager,
        item: com.arkplayer.auth.OneDriveDriveItem
    ): androidx.media3.common.MediaItem {
        val freshUrl = authManager.getFreshDownloadUrl(item.id) ?: item.downloadUrl
        return buildOneDriveMediaItem(item, freshUrl, false)
    }

    private fun buildOneDriveMediaItem(
        item: com.arkplayer.auth.OneDriveDriveItem,
        downloadUrl: String?,
        isPending: Boolean
    ): androidx.media3.common.MediaItem {
        val ext = item.name.substringAfterLast('.', "").lowercase()
        val initialCodec = guessCodecFromExtension(ext)

        val hasArtist = !item.audio?.artist.isNullOrBlank()
        val hasAlbum = !item.audio?.album.isNullOrBlank()
        val titleFromAudio = item.audio?.title
        val hasRealTitle = !titleFromAudio.isNullOrBlank()
        val needsDeepExtract = !hasArtist || !hasAlbum || !hasRealTitle

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(if (hasRealTitle) titleFromAudio else item.name)

        item.audio?.artist
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setArtist(it) }

        item.audio?.album
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setAlbumTitle(it) }

        val durationMs = item.audio?.duration ?: 0L
        val thumbnail =
            item.thumbnails?.firstOrNull()?.large?.url
                ?: item.thumbnails?.firstOrNull()?.medium?.url

        val extras = Bundle().apply {
            putBoolean("isOneDrive", true)
            putBoolean("isPendingOneDrive", isPending)
            putString("onedrive_item_id", item.id)
            putString("onedrive_file_name", item.name)
            putString("source_ext", ext)
            putString("codec", initialCodec)

            if (initialCodec == "DSD") {
                putString("bitDepth", "1 bit")
            }

            if (needsDeepExtract) {
                putBoolean("needsMetadataExtraction", true)
            }

            if (durationMs > 0) {
                putLong("duration_ms", durationMs)
            }

            if (thumbnail != null) {
                putString("onedrive_artwork", thumbnail)
            }
        }

        return androidx.media3.common.MediaItem.Builder()
            .setUri(downloadUrl ?: item.downloadUrl ?: "about:blank")
            .setMediaId("onedrive_${item.id}")
            .setMediaMetadata(
                metadataBuilder
                    .apply {
                        if (thumbnail != null) {
                            setArtworkUri(android.net.Uri.parse(thumbnail))
                        }
                    }
                    .setExtras(extras)
                    .build()
            )
            .build()
    }

    fun playTidalList(
        context: Context,
        mediaItems: List<com.arkplayer.auth.TidalTrack>,
        startIndex: Int = 0
    ) {
        onDemandJob?.cancel()

        onDemandJob = viewModelScope.launch(Dispatchers.IO) {
            val app =
                context.applicationContext as com.arkplayer.ArkPlayerApplication

            val authManager = app.tidalAuthManager
            val token = authManager.getValidAccessToken() ?: return@launch

            tidalAuthManager = authManager
            tidalToken = token
            tidalTrackList = mediaItems

            pendingTidalTracks.clear()
            pendingOneDriveItems.clear()
            oneDriveTrackList = emptyList()
            retriedOneDriveMediaIds.clear()

            val clickedItem =
                buildTidalMediaItem(authManager, token, mediaItems[startIndex])

            val queue = mediaItems.mapIndexed { index, track ->
                if (index == startIndex) {
                    clickedItem ?: buildFallbackTidalItem(track)
                } else {
                    pendingTidalTracks[index] = track
                    buildFallbackTidalItem(track)
                }
            }

            withContext(Dispatchers.Main) {
                controller?.setMediaItems(
                    queue,
                    startIndex,
                    androidx.media3.common.C.TIME_UNSET
                )

                controller?.prepare()
                controller?.play()
            }

            preResolveNextTrack(
                currentIndex = startIndex,
                authManager = authManager,
                token = token,
                transitionMediaId = "tidal_${mediaItems[startIndex].id}"
            )
        }
    }

    private suspend fun resolveCurrentTrackIfPending(
        index: Int,
        authManager: com.arkplayer.auth.TidalAuthManager,
        token: String,
        transitionMediaId: String
    ) {
        val track = pendingTidalTracks[index] ?: return
        val resolved = buildTidalMediaItem(authManager, token, track)

        pendingTidalTracks.remove(index)

        withContext(Dispatchers.Main) {
            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                return@withContext
            }

            controller?.replaceMediaItem(index, resolved)
        }
    }

    private suspend fun preResolveNextTrack(
        currentIndex: Int,
        authManager: com.arkplayer.auth.TidalAuthManager,
        token: String,
        transitionMediaId: String
    ) {
        val nextIndex = currentIndex + 1

        if (nextIndex >= tidalTrackList.size) return

        val nextTrack = pendingTidalTracks[nextIndex] ?: return
        val resolvedNext = buildTidalMediaItem(authManager, token, nextTrack)

        pendingTidalTracks.remove(nextIndex)

        withContext(Dispatchers.Main) {

            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                return@withContext
            }

            controller?.replaceMediaItem(nextIndex, resolvedNext)
        }
    }

    private suspend fun resolveCurrentOneDriveIfPending(
        index: Int,
        authManager: com.arkplayer.auth.OneDriveAuthManager,
        transitionMediaId: String
    ) {
        val item = pendingOneDriveItems[index] ?: return
        val resolved = buildOneDriveMediaItem(authManager, item)

        pendingOneDriveItems.remove(index)

        withContext(Dispatchers.Main) {
            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                return@withContext
            }

            controller?.replaceMediaItem(index, resolved)
        }
    }

    private suspend fun preResolveNextOneDriveItem(
        currentIndex: Int,
        authManager: com.arkplayer.auth.OneDriveAuthManager,
        transitionMediaId: String
    ) {
        val nextIndex = currentIndex + 1
        if (nextIndex >= oneDriveTrackList.size) return

        val item = pendingOneDriveItems[nextIndex] ?: return
        val resolvedNext = buildOneDriveMediaItem(authManager, item)

        pendingOneDriveItems.remove(nextIndex)

        withContext(Dispatchers.Main) {
            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                return@withContext
            }

            controller?.replaceMediaItem(nextIndex, resolvedNext)
        }
    }

    private suspend fun buildTidalMediaItem(
        authManager: com.arkplayer.auth.TidalAuthManager,
        token: String,
        track: com.arkplayer.auth.TidalTrack
    ): androidx.media3.common.MediaItem {
        val isAtmos =
            track.audioModes?.contains("DOLBY_ATMOS") == true

        val hasMaxTag =
            track.mediaMetadata?.tags?.any {
                it == "HIRES_LOSSLESS" || it == "MQA"
            } == true

        val isMaxTrack =
            track.audioQuality == "HI_RES" ||
                track.audioQuality == "HI_RES_LOSSLESS" ||
                hasMaxTag

        val isLosslessTrack =
            track.audioQuality == "LOSSLESS" && !isMaxTrack

        val trackId = track.id

        var streamUrl = "https://api.tidal.com/v1/tracks/$trackId/stream"
        var mimeType: String? = null

        val technicalBundle = Bundle()

        val qualityFallbacks =
            when {
                isAtmos -> listOf(
                    "LOW" to "DOLBY_ATMOS",
                    "LOSSLESS" to null,
                    "HIGH" to null
                )

                isMaxTrack -> listOf(
                    "HI_RES_LOSSLESS" to null,
                    "HI_RES" to null,
                    "LOSSLESS" to null,
                    "HIGH" to null
                )

                isLosslessTrack -> listOf(
                    "LOSSLESS" to null,
                    "HIGH" to null
                )

                else -> listOf(
                    "HIGH" to null,
                    "LOW" to null
                )
            }

        try {
            var resolved = false

            for ((quality, immersiveAudio) in qualityFallbacks) {
                if (resolved) break

                val response =
                    authManager.repository.getPlaybackInfo(
                        token,
                        trackId,
                        quality,
                        immersiveAudio
                    )

                if (!response.isSuccessful) continue

                val info = response.body()

                when {
                    info?.url != null -> {
                        streamUrl = info.url
                        resolved = true
                    }

                    info?.manifest != null -> {
                        if (info.manifestMimeType == "application/dash+xml") {
                            mimeType = androidx.media3.common.MimeTypes.APPLICATION_MPD

                            val decoded = authManager.decodeManifest(info.manifest)
                            val firstUrl = decoded?.urls?.firstOrNull()

                            if (firstUrl != null) {
                                streamUrl =
                                    if (firstUrl.trim().startsWith("<")) {
                                        "data:application/dash+xml;base64,${
                                            info.manifest.replace("\n", "")
                                        }"
                                    } else {
                                        firstUrl
                                    }

                                resolved = true
                            }
                        } else {
                            authManager.decodeManifest(info.manifest)
                                ?.urls
                                ?.firstOrNull()
                                ?.let {
                                    streamUrl = it
                                    resolved = true
                                }
                        }
                    }
                }

                if (resolved) {
                    technicalBundle.apply {
                        if (isAtmos) {
                            putString("codec", "Dolby AC-4 IMS")
                            putString("bitDepth", "")
                            putString("sampleRate", "48.0 kHz")
                            putString("bitrate", "")
                        } else {
                            val decoded =
                                authManager.decodeManifest(info?.manifest)

                            val manifestSR =
                                decoded?.sampleRate?.let {
                                    "${it / 1000.0} kHz"
                                }

                            val isMax =
                                info?.audioQuality == "HI_RES" ||
                                    info?.audioQuality == "HI_RES_LOSSLESS" ||
                                    (info?.audioQuality == null && isMaxTrack)

                            val isLossless =
                                info?.audioQuality == "LOSSLESS" ||
                                    (info?.audioQuality == null && isLosslessTrack)

                            putString(
                                "codec",
                                if (isMax) {
                                    "FLAC"
                                } else if (isLossless) {
                                    "FLAC"
                                } else {
                                    "AAC"
                                }
                            )

                            putString(
                                "bitDepth",
                                if (isMax) {
                                    "24 bit"
                                } else if (isLossless) {
                                    "16 bit"
                                } else {
                                    ""
                                }
                            )

                            putString(
                                "sampleRate",
                                manifestSR ?: if (isMax) "Hi-Res" else "---"
                            )

                            putString(
                                "bitrate",
                                if (isMax) {
                                    "Variable (Max)"
                                } else if (isLossless) {
                                    "1411 kbps"
                                } else {
                                    "320 kbps"
                                }
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("PlayerViewModel", "Erro ao buscar PlaybackInfo: ${e.message}", e)
        }

        val durationMs = track.duration?.toLong()?.times(1000) ?: 0L

        val metadataBuilder =
            buildTidalMetadata(
                track = track,
                technicalBundle = technicalBundle,
                durationMs = durationMs,
                isAtmos = isAtmos,
                isMaxTrack = isMaxTrack,
                isLosslessTrack = isLosslessTrack
            )

        return androidx.media3.common.MediaItem.Builder()
            .setMediaId("tidal_$trackId")
            .setUri(streamUrl)
            .apply {
                if (mimeType != null) {
                    setMimeType(mimeType)
                }
            }
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun buildFallbackTidalItem(
        track: com.arkplayer.auth.TidalTrack
    ): androidx.media3.common.MediaItem {
        val durationMs = track.duration?.toLong()?.times(1000) ?: 0L

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)

        track.artists
            ?.joinToString(", ") { it.name }
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setArtist(it) }

        track.album
            ?.title
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setAlbumTitle(it) }

        metadataBuilder.setExtras(
            Bundle().apply {
                putBoolean("isTidal", true)
                putBoolean("isPending", true)
                putLong("android.media.metadata.duration", durationMs)
                putLong("duration_ms", durationMs)
            }
        )

        track.album?.cover?.let {
            metadataBuilder.setArtworkUri(
                android.net.Uri.parse(it.toTidalImageUrl(640))
            )
        }

        return androidx.media3.common.MediaItem.Builder()
            .setMediaId("tidal_${track.id}")
            .setUri("https://api.tidal.com/v1/tracks/${track.id}/stream")
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    private fun buildTidalMetadata(
        track: com.arkplayer.auth.TidalTrack,
        technicalBundle: Bundle,
        durationMs: Long,
        isAtmos: Boolean,
        isMaxTrack: Boolean,
        isLosslessTrack: Boolean
    ): MediaMetadata.Builder {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)

        track.artists
            ?.joinToString(", ") { it.name }
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setArtist(it) }

        track.album
            ?.title
            ?.takeIf { it.isNotBlank() }
            ?.let { metadataBuilder.setAlbumTitle(it) }

        return metadataBuilder
            .setExtras(
                Bundle().apply {
                    putAll(technicalBundle)
                    putBoolean("isTidal", true)

                    if (isAtmos) putBoolean("isAtmos", true)
                    if (isMaxTrack) putBoolean("isMax", true)
                    if (isLosslessTrack) putBoolean("isLossless", true)

                    putLong("android.media.metadata.duration", durationMs)
                    putLong("duration_ms", durationMs)

                    track.artists?.firstOrNull()?.let {
                        putLong("artist_id", it.id)
                        putString("artist_picture", it.picture)
                    }
                }
            )
            .apply {
                track.album?.cover?.let {
                    setArtworkUri(
                        android.net.Uri.parse(it.toTidalImageUrl(640))
                    )
                }
            }
    }

    fun togglePlayPause() {
        controller?.let {
            if (it.isPlaying) it.pause() else it.play()
        }
    }

    fun seekTo(position: Long) {
        controller?.seekTo(position)
    }

    fun skipNext() {
        controller?.seekToNextMediaItem()
    }

    fun skipPrevious() {
        controller?.seekToPreviousMediaItem()
    }

    fun toggleRepeatMode() {
        controller?.let {
            it.repeatMode =
                when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
        }
    }

    fun toggleShuffleMode() {
        controller?.let {
            it.shuffleModeEnabled = !it.shuffleModeEnabled
        }
    }

    fun seekToMediaItem(index: Int) {
        val pendingOneDriveItem = pendingOneDriveItems[index]
        val oneDriveAuth = oneDriveAuthManager
            ?: (appContext as? com.arkplayer.ArkPlayerApplication)?.oneDriveAuthManager

        if (pendingOneDriveItem != null && oneDriveAuth != null) {
            onDemandJob?.cancel()

            onDemandJob = viewModelScope.launch(Dispatchers.IO) {
                val resolvedItem = buildOneDriveMediaItem(oneDriveAuth, pendingOneDriveItem)
                pendingOneDriveItems.remove(index)

                withContext(Dispatchers.Main) {
                    controller?.replaceMediaItem(index, resolvedItem)
                    controller?.seekToDefaultPosition(index)
                    controller?.play()
                }

                preResolveNextOneDriveItem(
                    currentIndex = index,
                    authManager = oneDriveAuth,
                    transitionMediaId = resolvedItem.mediaId
                )
            }
            return
        }

        val pendingTrack = pendingTidalTracks[index]
        val authManager = tidalAuthManager
        val token = tidalToken

        if (pendingTrack != null && authManager != null && token != null) {
            onDemandJob?.cancel()

            onDemandJob = viewModelScope.launch(Dispatchers.IO) {
                val resolvedItem =
                    buildTidalMediaItem(authManager, token, pendingTrack)

                pendingTidalTracks.remove(index)

                withContext(Dispatchers.Main) {
                    controller?.replaceMediaItem(index, resolvedItem)
                    controller?.seekToDefaultPosition(index)
                    controller?.play()
                }

                preResolveNextTrack(
                    currentIndex = index,
                    authManager = authManager,
                    token = token,
                    transitionMediaId = resolvedItem.mediaId
                )
            }
        } else {
            controller?.let { player ->
                player.seekToDefaultPosition(index)
                player.play()
            }
        }
    }

    override fun onCleared() {
        controllerFuture?.let {
            MediaController.releaseFuture(it)
        }

        super.onCleared()
    }
private fun extractOneDriveMetadata(
        index: Int,
        item: androidx.media3.common.MediaItem,
        transitionMediaId: String
    ) {
        val url = item.localConfiguration?.uri?.toString() ?: return
        val currentMetadata = item.mediaMetadata
        val extras = currentMetadata.extras

        if (extras?.getBoolean("isExtracted", false) == true) return


        val mediaId = item.mediaId
        if (mediaId.startsWith("tidal_") || url.contains("tidal.com")) return


        if (currentMetadata.artworkData != null || currentMetadata.artworkUri != null) return

        val lowerUrl = url.lowercase()
        val sourceExt =
            extras?.getString("source_ext")
                ?.trim()
                ?.trimStart('.')
                ?.lowercase()
                .orEmpty()
        val fileName =
            extras?.getString("onedrive_file_name")
                ?.takeIf { it.isNotBlank() }
                ?: currentMetadata.title?.toString()
                ?: url.substringAfterLast("/").substringBefore("?")
        val lowerFileName = fileName.lowercase()

        val isDsdFormat =
            sourceExt == "dsf" ||
                sourceExt == "dff" ||
                sourceExt == "dsd" ||
                lowerFileName.endsWith(".dsf") ||
                lowerFileName.endsWith(".dff") ||
                lowerFileName.endsWith(".dsd") ||
                lowerUrl.contains(".dsf") ||
                lowerUrl.contains(".dff") ||
                lowerUrl.contains(".dsd")

        val isMkaFormat =
            sourceExt == "mka" ||
                lowerFileName.endsWith(".mka") ||
                lowerUrl.contains(".mka")

        val isHeavyFormat =
            lowerUrl.contains(".flac") ||
                lowerUrl.contains(".aif") ||
                lowerUrl.contains(".aiff") ||
                lowerUrl.contains(".mka") ||
                lowerUrl.contains(".wv") ||
                lowerUrl.contains(".wavpack")

        if (isDsdFormat) {
            extractOneDriveDsdMetadata(
                index = index,
                item = item,
                url = url,
                currentMetadata = currentMetadata,
                extras = extras,
                sourceExt = sourceExt,
                fileName = fileName,
                transitionMediaId = transitionMediaId
            )
            return
        }

        if (isMkaFormat) {
            extractOneDriveMkaMetadata(
                index = index,
                item = item,
                url = url,
                currentMetadata = currentMetadata,
                extras = extras,
                fileName = fileName,
                transitionMediaId = transitionMediaId
            )
            return
        }

        if (isHeavyFormat) {

            if (!rendererSynced) {
                val ext =
                    url.substringAfterLast(".")
                        .substringBefore("?")
                        .lowercase()

                val codec = guessCodecFromExtension(ext)

                updateAudioFormatBadge(
                    mediaId = transitionMediaId,
                    codec = codec,
                    bitDepth = null,
                    sampleRate = "Carregando...",
                    channels = null,
                    mime = item.localConfiguration?.mimeType,
                    ext = ext,
                    channelCount = extras?.getInt("channels", 0) ?: 0,
                    bitrate = "",
                    isTidal = false
                )
            }

        }

        metadataJob?.cancel()

        metadataJob = viewModelScope.launch(Dispatchers.IO) {
            delay(300)

            val tempFile = File.createTempFile("onedrive_meta", ".tmp")

            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                var totalSize = -1L

                val request = Request.Builder()
                    .url(url)
                    .addHeader("Range", "bytes=0-${ONEDRIVE_METADATA_HEAD_BYTES - 1}")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use

                    val rangeHeader = response.header("Content-Range")
                    totalSize =
                        rangeHeader?.substringAfter("/")?.toLongOrNull() ?: -1L

                    val body = response.body ?: return@use

                    FileOutputStream(tempFile).use {
                        body.byteStream().copyTo(it)
                    }
                }


                val fileNameLower = fileName.lowercase()
                val isAiff = fileNameLower.endsWith(".aiff") || fileNameLower.endsWith(".aif")
                val isAiffOrWav = isAiff || fileNameLower.endsWith(".wav")
                val isAlac = fileNameLower.endsWith(".m4a") || fileNameLower.endsWith(".alac")

                var tailData: ByteArray? = null
                if (totalSize > ONEDRIVE_METADATA_HEAD_BYTES && (isAiffOrWav || isAlac)) {
                    try {
                        val tailReq = Request.Builder()
                            .url(url)
                            .addHeader("Range", "bytes=-$ONEDRIVE_METADATA_TAIL_BYTES")
                            .build()
                        client.newCall(tailReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                tailData = resp.body?.bytes()
                            }
                        }
                    } catch (_: Exception) {}
                }

                if (tempFile.length() <= 0) return@launch

                val mmr = android.media.MediaMetadataRetriever()

                var title: String? = null
                var artist: String? = null
                var album: String? = null
                var durationStr: String? = null
                var bitrateDirect: String? = null
                var mimeType: String? = null
                var bitsPerSample: String? = null
                var sampleRate: String? = null
                var mmrChannels: String? = null
                var replayGainValue = 0.0f
                var artworkData: ByteArray? = null

                try {
                    mmr.setDataSource(tempFile.absolutePath)

                    title =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_TITLE
                        )

                    artist =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST
                        )

                    album =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM
                        )

                    durationStr =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                        )

                    bitrateDirect =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE
                        )

                    mimeType =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE
                        )

                    bitsPerSample = mmr.extractMetadata(39)
                    sampleRate = mmr.extractMetadata(38)
                    mmrChannels = mmr.extractMetadata(33)
                    artworkData = mmr.embeddedPicture


                    if (artworkData == null && tailData != null) {
                        val tailFile = File.createTempFile("onedrive_tail", ".tmp")
                        try {
                            tailFile.writeBytes(tailData!!)
                            val mmrTail = android.media.MediaMetadataRetriever()
                            try {
                                mmrTail.setDataSource(tailFile.absolutePath)
                                artworkData = mmrTail.embeddedPicture


                                if (artworkData == null && isAiffOrWav) {
                                    val context = appContext
                                    if (context != null) {
                                        val dsdExtractor = com.arkplayer.extractor.DsdMetadataExtractor(context)
                                        val meta = dsdExtractor.parseId3Bytes(tailData!!, android.net.Uri.parse(url), fileName)
                                        if (meta?.artwork != null) {
                                            artworkData = meta.artwork
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                try { mmrTail.release() } catch (_: Exception) {}
                            }
                        } finally {
                            tailFile.delete()
                        }
                    }
                } catch (e: Exception) {
                    Log.w(
                        "PlayerViewModel",
                        "MMR falhou no scanner OneDrive: ${e.message}"
                    )
                } finally {
                    try {
                        mmr.release()
                    } catch (_: Exception) {
                    }
                }

                if (isAiff) {
                    try {
                        val aiffMetadata =
                            com.arkplayer.extractor.AiffMetadataExtractor.parse(
                                tempFile.readBytes(),
                                tailData,
                                fileName
                            )

                        if (aiffMetadata != null) {
                            if (!aiffMetadata.title.isNullOrBlank()) {
                                title = aiffMetadata.title
                            }

                            if (!aiffMetadata.artist.isNullOrBlank()) {
                                artist = aiffMetadata.artist
                            }

                            if (!aiffMetadata.album.isNullOrBlank()) {
                                album = aiffMetadata.album
                            }

                            if (artworkData == null && aiffMetadata.artwork != null) {
                                artworkData = aiffMetadata.artwork
                            }

                            if (durationStr.isNullOrBlank() && aiffMetadata.durationMs > 0L) {
                                durationStr = aiffMetadata.durationMs.toString()
                            }

                            if (bitsPerSample.isNullOrBlank() && aiffMetadata.bitDepth > 0) {
                                bitsPerSample = aiffMetadata.bitDepth.toString()
                            }

                            if (sampleRate.isNullOrBlank() && aiffMetadata.sampleRate > 0) {
                                sampleRate = aiffMetadata.sampleRate.toString()
                            }

                            if (mmrChannels.isNullOrBlank() && aiffMetadata.channels > 0) {
                                mmrChannels = aiffMetadata.channels.toString()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(
                            "PlayerViewModel",
                            "AiffMetadataExtractor falhou no OneDrive: ${e.message}"
                        )
                    }
                }

                val extractedDuration =
                    durationStr?.toLongOrNull() ?: 0L

                var headerBitDepth: String? = null
                var headerSampleRate: String? = null
                var headerChannels: Int? = null

                if (
                    mimeType?.contains("flac", ignoreCase = true) == true ||
                    lowerUrl.endsWith(".flac")
                ) {
                    val result = parseFlacHeader(tempFile)

                    if (result != null) {
                        headerBitDepth = result[0] as? String
                        headerSampleRate = result[1] as? String
                        headerChannels = result[2] as? Int

                        val rg = result[3] as? Float
                        if (rg != null) replayGainValue = rg

                        if (title == null) title = result[4] as? String
                        if (artist == null) artist = result[5] as? String
                        if (album == null) album = result[6] as? String
                    }
                } else if (
                    mimeType?.contains("wav", ignoreCase = true) == true ||
                    lowerUrl.endsWith(".wav") ||
                    lowerUrl.endsWith(".wave")
                ) {
                    val result = parseWavHeader(tempFile)

                    if (result != null) {
                        headerBitDepth = result[0] as? String
                        headerSampleRate = result[1] as? String
                        headerChannels = result[2] as? Int

                        val rg = result[3] as? Float
                        if (rg != null) replayGainValue = rg
                    }
                }

                val detectedChannels =
                    headerChannels ?: (mmrChannels?.toIntOrNull() ?: 2)

                val finalBitDepth =
                    when {
                        !bitsPerSample.isNullOrBlank() -> "$bitsPerSample bit"
                        !headerBitDepth.isNullOrBlank() -> headerBitDepth
                        else -> ""
                    }

                val formattedSampleRate =
                    when {
                        !sampleRate.isNullOrBlank() ->
                            "${sampleRate.toDouble() / 1000.0} kHz"

                        !headerSampleRate.isNullOrBlank() ->
                            headerSampleRate

                        else -> ""
                    }

                val bitrateBps = bitrateDirect?.toLongOrNull() ?: 0L

                val calculatedBitrate =
                    if (totalSize > 0 && extractedDuration > 0) {
                        ((totalSize.toDouble() * 8.0) /
                            (extractedDuration.toDouble() / 1000.0)).toLong()
                    } else if (bitrateBps in 1..99_999_999) {
                        bitrateBps
                    } else {
                        0L
                    }

                val kbps = calculatedBitrate / 1000
                val finalBitrateText =
                    if (kbps > 0) "$kbps kbps" else ""

                withContext(Dispatchers.Main) {
                    if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                        return@withContext
                    }

                    val bundle = Bundle(currentMetadata.extras ?: Bundle())

                    bundle.putBoolean("needsMetadataExtraction", false)
                    bundle.putBoolean("isExtracted", true)
                    bundle.putFloat("replay_gain", replayGainValue)

                    if (!finalBitDepth.isNullOrBlank()) {
                        bundle.putString("bitDepth", finalBitDepth)
                    }

                    if (!formattedSampleRate.isNullOrBlank()) {
                        bundle.putString("sampleRate", formattedSampleRate)
                    }

                    bundle.putInt("channels", detectedChannels)

                    if (finalBitrateText.isNotEmpty()) {
                        bundle.putString("bitrate", finalBitrateText)
                    }

                    if (extractedDuration > 0) {
                        bundle.putLong("duration_ms", extractedDuration)
                        _duration.value = extractedDuration
                    }

                    val ext =
                        currentMetadata.extras?.getString("source_ext")
                            ?.takeIf { it.isNotBlank() }
                            ?: url.substringAfterLast(".")
                                .substringBefore("?")
                                .lowercase()

                    val fallbackCodec = guessCodecFromExtension(ext)

                    val codecFromMime =
                        when {
                            looksLikeAlacMp4(tempFile) -> "ALAC"
                            else ->
                                mimeType
                                    ?.replace("audio/", "")
                                    ?.uppercase()
                                    ?.let {
                                        if (it.contains("MP4A")) "M4A" else it
                                    }
                        }

                    val finalCodec =
                        normalizeCodec(
                            codecRaw = codecFromMime ?: fallbackCodec,
                            mimeRaw = mimeType,
                            extRaw = ext,
                            channels = detectedChannels
                        )

                    bundle.putString("codec", finalCodec)
                    bundle.putString("source_ext", ext)

                    updateAudioFormatBadge(
                        mediaId = transitionMediaId,
                        codec = finalCodec,
                        bitDepth = finalBitDepth,
                        sampleRate = formattedSampleRate,
                        channels = null,
                        mime = mimeType,
                        ext = ext,
                        channelCount = detectedChannels,
                        bitrate = finalBitrateText,
                        isTidal = false
                    )

                    val newMetadata =
                        currentMetadata.buildUpon()
                            .setTitle(title ?: currentMetadata.title)
                            .setArtist(artist ?: currentMetadata.artist)
                            .setAlbumTitle(album ?: currentMetadata.albumTitle)
                            .apply {
                                if (artworkData != null) {
                                    setArtworkData(
                                        artworkData,
                                        MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                    )
                                }
                            }
                            .setExtras(bundle)
                            .build()

                    controller?.replaceMediaItem(
                        index,
                        item.buildUpon()
                            .setMediaMetadata(newMetadata)
                            .build()
                    )

                    updatePlaylist()
                }
            } catch (e: Exception) {
                Log.e(
                    "PlayerViewModel",
                    "Erro ao extrair metadados OneDrive: ${e.message}",
                    e
                )
            } finally {
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

    private fun extractOneDriveMkaMetadata(
        index: Int,
        item: androidx.media3.common.MediaItem,
        url: String,
        currentMetadata: MediaMetadata,
        extras: Bundle?,
        fileName: String,
        transitionMediaId: String
    ) {
        metadataJob?.cancel()

        metadataJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2500)

            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .build()

                fun fetchRange(range: String): ByteArray? {
                    val request = Request.Builder()
                        .url(url)
                        .addHeader("Range", range)
                        .build()

                    return client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            null
                        } else {
                            response.body?.bytes()
                        }
                    }
                }

                val headData =
                    fetchRange("bytes=0-${ONEDRIVE_METADATA_HEAD_BYTES - 1}")

                var meta =
                    com.arkplayer.extractor.MatroskaMetadataExtractor
                        .parseBytes(headData, fileName)

                if (meta?.artwork == null) {
                    val expandedHeadData =
                        fetchRange(
                            "bytes=0-${ONEDRIVE_METADATA_HEAD_BYTES + ONEDRIVE_METADATA_TAIL_BYTES - 1}"
                        )

                    val expandedMeta =
                        com.arkplayer.extractor.MatroskaMetadataExtractor
                            .parseBytes(expandedHeadData, fileName)

                    meta =
                        com.arkplayer.extractor.MatroskaMetadataExtractor
                            .merge(meta, expandedMeta, fileName)
                }

                if (meta?.artwork == null) {
                    val tailData =
                        fetchRange("bytes=-$ONEDRIVE_METADATA_TAIL_BYTES")

                    val tailMeta =
                        com.arkplayer.extractor.MatroskaMetadataExtractor
                            .parseBytes(tailData, fileName)

                    meta =
                        com.arkplayer.extractor.MatroskaMetadataExtractor
                            .merge(meta, tailMeta, fileName)
                }

                val finalMeta = meta ?: return@launch

                if (!finalMeta.hasUsefulTextOrArtwork()) {
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                        return@withContext
                    }

                    val bundle = Bundle(extras ?: Bundle())

                    bundle.putBoolean("isExtracted", true)
                    bundle.putBoolean("needsMetadataExtraction", false)
                    bundle.putString("source_ext", "mka")

                    if (bundle.getString("codec").isNullOrBlank()) {
                        bundle.putString("codec", "MKA")
                    }

                    if (finalMeta.genre != null) {
                        bundle.putString("genre", finalMeta.genre)
                    }

                    if (finalMeta.releaseDate != null) {
                        bundle.putString("release_date", finalMeta.releaseDate)
                    }

                    if (finalMeta.durationMs > 0) {
                        bundle.putLong("duration_ms", finalMeta.durationMs)
                        _duration.value = finalMeta.durationMs
                    }

                    val context = appContext
                    var artworkUri: android.net.Uri? = null

                    if (context != null && finalMeta.artwork != null) {
                        val extractor =
                            com.arkplayer.extractor.MatroskaMetadataExtractor(context)

                        val cachedPath =
                            extractor.saveArtworkToCache(
                                finalMeta.artwork,
                                android.net.Uri.parse(url),
                                finalMeta.album
                            )

                        if (cachedPath != null) {
                            artworkUri = android.net.Uri.fromFile(File(cachedPath))
                        }
                    }

                    val newMetadata =
                        currentMetadata.buildUpon()
                            .setTitle(finalMeta.title ?: currentMetadata.title)
                            .setArtist(
                                finalMeta.artist
                                    ?: finalMeta.albumArtist
                                    ?: currentMetadata.artist
                            )
                            .setAlbumTitle(finalMeta.album ?: currentMetadata.albumTitle)
                            .apply {
                                if (finalMeta.artwork != null) {
                                    setArtworkData(
                                        finalMeta.artwork,
                                        MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                    )
                                }

                                if (artworkUri != null) {
                                    setArtworkUri(artworkUri)
                                }
                            }
                            .setExtras(bundle)
                            .build()

                    controller?.replaceMediaItem(
                        index,
                        item.buildUpon()
                            .setMediaMetadata(newMetadata)
                            .build()
                    )

                    updatePlaylist()
                }
            } catch (e: Exception) {
                Log.e(
                    "PlayerViewModel",
                    "Erro na extracao MKA OneDrive: ${e.message}",
                    e
                )
            }
        }
    }

    private fun extractOneDriveDsdMetadata(
        index: Int,
        item: androidx.media3.common.MediaItem,
        url: String,
        currentMetadata: MediaMetadata,
        extras: Bundle?,
        sourceExt: String,
        fileName: String,
        transitionMediaId: String
    ) {
        metadataJob?.cancel()

        metadataJob = viewModelScope.launch(Dispatchers.IO) {
            delay(2500)

            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val lowerUrl = url.lowercase()
                val normalizedExt =
                    sourceExt.trim()
                        .trimStart('.')
                        .lowercase()
                val lowerFileName = fileName.lowercase()

                val isDsf =
                    normalizedExt == "dsf" ||
                        normalizedExt == "dsd" ||
                        lowerFileName.endsWith(".dsf") ||
                        lowerFileName.endsWith(".dsd") ||
                        lowerUrl.contains(".dsf") ||
                        lowerUrl.contains(".dsd")

                val isDff =
                    normalizedExt == "dff" ||
                        lowerFileName.endsWith(".dff") ||
                        lowerUrl.contains(".dff")

                var title: String? = null
                var artist: String? = null
                var album: String? = null
                var artworkBytes: ByteArray? = null
                var sourceSampleRate = 0
                var durationMs = 0L

                if (isDsf) {
                    val headerReq = Request.Builder()
                        .url(url)
                        .addHeader("Range", "bytes=0-95")
                        .build()

                    val headerResp = client.newCall(headerReq).execute()

                    if (headerResp.code != 206) {
                        headerResp.close()
                        return@launch
                    }

                    var totalFileSize = -1L

                    headerResp.header("Content-Range")?.let { range ->
                        totalFileSize =
                            range.substringAfter("/").toLongOrNull() ?: -1L
                    }

                    val headerBytes =
                        headerResp.body?.bytes() ?: run {
                            headerResp.close()
                            return@launch
                        }

                    headerResp.close()

                    val metadataOffset =
                        com.arkplayer.extractor.DsdMetadataExtractor
                            .readDsfMetadataOffset(headerBytes)

                    sourceSampleRate =
                        com.arkplayer.extractor.DsdMetadataExtractor
                            .readDsfSampleRate(headerBytes)

                    val sampleCount =
                        com.arkplayer.extractor.DsdMetadataExtractor
                            .readDsfSampleCount(headerBytes)

                    if (sourceSampleRate > 0 && sampleCount > 0) {
                        durationMs = sampleCount * 1000L / sourceSampleRate
                    }

                    if (metadataOffset > 0 && totalFileSize > metadataOffset) {
                        val id3MaxSize =
                            kotlin.math.min(
                                totalFileSize - metadataOffset,
                                ONEDRIVE_DSD_ID3_MAX_BYTES
                            )

                        val id3Req = Request.Builder()
                            .url(url)
                            .addHeader(
                                "Range",
                                "bytes=$metadataOffset-${metadataOffset + id3MaxSize - 1}"
                            )
                            .build()

                        val id3Resp = client.newCall(id3Req).execute()

                        if (id3Resp.code == 206) {
                            val id3Data = id3Resp.body?.bytes()
                            id3Resp.close()

                            if (id3Data != null && id3Data.isNotEmpty()) {
                                val context = appContext ?: return@launch
                                val dsdExtractor = com.arkplayer.extractor.DsdMetadataExtractor(context)

                                val meta =
                                    dsdExtractor.parseId3Bytes(
                                        id3Data,
                                        android.net.Uri.parse(url),
                                        fileName
                                    )

                                if (meta != null) {
                                    title = meta.title
                                    artist = meta.artist ?: meta.albumArtist
                                    album = meta.album
                                    artworkBytes = meta.artwork
                                }
                            }
                        } else {
                            id3Resp.close()
                        }
                    }

                    if (
                        title == null &&
                        artist == null &&
                        album == null &&
                        artworkBytes == null
                    ) {
                        val tailReq = Request.Builder()
                            .url(url)
                            .addHeader("Range", "bytes=-$ONEDRIVE_METADATA_TAIL_BYTES")
                            .build()

                        val tailResp = client.newCall(tailReq).execute()

                        if (tailResp.code == 206) {
                            val tailData = tailResp.body?.bytes()
                            tailResp.close()

                            if (tailData != null) {
                                val context = appContext ?: return@launch
                                val dsdExtractor =
                                    com.arkplayer.extractor.DsdMetadataExtractor(context)

                                val meta =
                                    dsdExtractor.parseId3Bytes(
                                        tailData,
                                        android.net.Uri.parse(url),
                                        fileName
                                    )

                                if (meta != null) {
                                    title = meta.title
                                    artist = meta.artist ?: meta.albumArtist
                                    album = meta.album
                                    artworkBytes = meta.artwork
                                }
                            }
                        } else {
                            tailResp.close()
                        }
                    }
                } else if (isDff) {
                    val tailSize = ONEDRIVE_METADATA_TAIL_BYTES

                    val tailReq = Request.Builder()
                        .url(url)
                        .addHeader("Range", "bytes=-$tailSize")
                        .build()

                    val tailResp = client.newCall(tailReq).execute()

                    if (tailResp.code == 206) {
                        val tailData = tailResp.body?.bytes()
                        tailResp.close()

                        if (tailData != null) {
                            val context = appContext ?: return@launch
                            val dsdExtractor =
                                com.arkplayer.extractor.DsdMetadataExtractor(context)

                            val meta =
                                dsdExtractor.parseId3Bytes(
                                    tailData,
                                    android.net.Uri.parse(url),
                                    fileName
                                )

                            if (meta != null) {
                                title = meta.title
                                artist = meta.artist ?: meta.albumArtist
                                album = meta.album
                                artworkBytes = meta.artwork
                            }
                        }
                    } else {
                        tailResp.close()
                    }
                }

                withContext(Dispatchers.Main) {
                    if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                        return@withContext
                    }

                    val bundle = Bundle(extras ?: Bundle())

                    bundle.putBoolean("isExtracted", true)
                    bundle.putBoolean("needsMetadataExtraction", false)
                    bundle.putString("codec", "DSD")
                    bundle.putString("bitDepth", "1 bit")
                    bundle.putString("source_ext", if (isDff) "dff" else "dsf")
                    bundle.putInt("channels", 2)

                    if (sourceSampleRate > 0) {
                        bundle.putString(
                            "sampleRate",
                            "${sourceSampleRate / 1000.0} kHz"
                        )
                    }

                    if (durationMs > 0) {
                        bundle.putLong("duration_ms", durationMs)
                        _duration.value = durationMs
                    }

                    var artworkUri: android.net.Uri? = null

                    if (artworkBytes != null) {
                        val context = appContext

                        if (context != null) {
                            val dsdExtractor =
                                com.arkplayer.extractor.DsdMetadataExtractor(context)

                            val cachedPath =
                                dsdExtractor.saveArtworkToCache(
                                    artworkBytes,
                                    android.net.Uri.parse(url),
                                    album
                                )

                            if (cachedPath != null) {
                                artworkUri =
                                    android.net.Uri.fromFile(File(cachedPath))
                            }
                        }
                    }

                    val sampleRateText =
                        if (sourceSampleRate > 0) {
                            "${sourceSampleRate / 1000.0} kHz"
                        } else {
                            ""
                        }

                    updateAudioFormatBadge(
                        mediaId = transitionMediaId,
                        codec = "DSD",
                        bitDepth = "1 bit",
                        sampleRate = sampleRateText,
                        channels = "2 Ch",
                        mime = item.localConfiguration?.mimeType,
                        ext = if (isDff) "dff" else "dsf",
                        channelCount = 2,
                        bitrate = "",
                        isTidal = false
                    )

                    val newMetadata =
                        currentMetadata.buildUpon()
                            .setTitle(title ?: currentMetadata.title)
                            .setArtist(artist ?: currentMetadata.artist)
                            .setAlbumTitle(album ?: currentMetadata.albumTitle)
                            .apply {
                                if (artworkBytes != null) {
                                    setArtworkData(
                                        artworkBytes,
                                        MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                    )
                                }

                                if (artworkUri != null) {
                                    setArtworkUri(artworkUri)
                                }
                            }
                            .setExtras(bundle)
                            .build()

                    controller?.replaceMediaItem(
                        index,
                        item.buildUpon()
                            .setMediaMetadata(newMetadata)
                            .build()
                    )

                    updatePlaylist()
                }
            } catch (e: Exception) {
                Log.e(
                    "PlayerViewModel",
                    "Erro na extração DSD OneDrive: ${e.message}",
                    e
                )
            }
        }
    }

    private fun extractLocalFileMetadata(
        index: Int,
        item: androidx.media3.common.MediaItem,
        transitionMediaId: String
    ) {
        val uriStr = item.localConfiguration?.uri?.toString() ?: return
        val currentMetadata = item.mediaMetadata
        val extras = currentMetadata.extras ?: Bundle()

        if (extras.getBoolean("isExtracted", false)) return

        metadataJob?.cancel()

        metadataJob = viewModelScope.launch(Dispatchers.IO) {
            delay(300)

            try {
                val context = appContext ?: return@launch
                val uri = android.net.Uri.parse(uriStr)

                val fileName =
                    uri.lastPathSegment ?: uriStr.substringAfterLast('/')

                val lowerName = fileName.lowercase()
                val lowerUri = uriStr.lowercase()

                val isDsd =
                    lowerName.endsWith(".dsf") ||
                        lowerName.endsWith(".dff") ||
                        lowerName.endsWith(".dsd") ||
                        lowerUri.endsWith(".dsf") ||
                        lowerUri.endsWith(".dff") ||
                        lowerUri.endsWith(".dsd")

                val sourceExt =
                    extras.getString("source_ext")
                        ?.trim()
                        ?.trimStart('.')
                        ?.lowercase()
                        .orEmpty()

                val isMka =
                    sourceExt == "mka" ||
                        lowerName.endsWith(".mka") ||
                        lowerUri.substringBefore("?").endsWith(".mka")

                if (isDsd) {
                    val dsdExtractor =
                        com.arkplayer.extractor.DsdMetadataExtractor(context)

                    val meta = dsdExtractor.read(uri, fileName)

                    if (meta != null) {
                        withContext(Dispatchers.Main) {
                            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                                return@withContext
                            }

                            val bundle = Bundle(extras)

                            bundle.putBoolean("isExtracted", true)
                            bundle.putString("codec", "DSD")
                            bundle.putString("bitDepth", "1 bit")
                            bundle.putString(
                                "source_ext",
                                if (lowerName.endsWith(".dff")) "dff" else "dsf"
                            )
                            bundle.putInt("channels", 2)

                            if (meta.sourceSampleRate > 0) {
                                bundle.putString(
                                    "sampleRate",
                                    "${meta.sourceSampleRate / 1000.0} kHz"
                                )
                            }

                            if (meta.durationMs > 0) {
                                bundle.putLong("duration_ms", meta.durationMs)
                                _duration.value = meta.durationMs
                            }

                            val artworkUri =
                                if (meta.artwork != null) {
                                    val path =
                                        dsdExtractor.saveArtworkToCache(
                                            meta.artwork,
                                            uri,
                                            meta.album
                                        )

                                    if (path != null) {
                                        android.net.Uri.fromFile(File(path))
                                    } else {
                                        null
                                    }
                                } else {
                                    null
                                }

                            val sampleRateText =
                                if (meta.sourceSampleRate > 0) {
                                    "${meta.sourceSampleRate / 1000.0} kHz"
                                } else {
                                    ""
                                }

                            updateAudioFormatBadge(
                                mediaId = transitionMediaId,
                                codec = "DSD",
                                bitDepth = "1 bit",
                                sampleRate = sampleRateText,
                                channels = "2 Ch",
                                mime = item.localConfiguration?.mimeType,
                                ext = bundle.getString("source_ext"),
                                channelCount = 2,
                                bitrate = "",
                                isTidal = false
                            )

                            val newMetadata =
                                currentMetadata.buildUpon()
                                    .setTitle(meta.title ?: currentMetadata.title)
                                    .setArtist(meta.artist ?: currentMetadata.artist)
                                    .setAlbumTitle(
                                        meta.album ?: currentMetadata.albumTitle
                                    )
                                    .apply {
                                        if (meta.artwork != null) {
                                            setArtworkData(
                                                meta.artwork,
                                                MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                            )
                                        }

                                        if (artworkUri != null) {
                                            setArtworkUri(artworkUri)
                                        }
                                    }
                                    .setExtras(bundle)
                                    .build()

                            controller?.replaceMediaItem(
                                index,
                                item.buildUpon()
                                    .setMediaMetadata(newMetadata)
                                    .build()
                            )

                            updatePlaylist()
                        }

                        return@launch
                    }
                }

                if (isMka) {
                    val mkaExtractor =
                        com.arkplayer.extractor.MatroskaMetadataExtractor(context)

                    val meta = mkaExtractor.read(uri, fileName)

                    if (meta != null && meta.hasUsefulTextOrArtwork()) {
                        withContext(Dispatchers.Main) {
                            if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                                return@withContext
                            }

                            val bundle = Bundle(extras)

                            bundle.putBoolean("isExtracted", true)
                            bundle.putBoolean("needsMetadataExtraction", false)
                            bundle.putString("source_ext", "mka")

                            if (bundle.getString("codec").isNullOrBlank()) {
                                bundle.putString("codec", "MKA")
                            }

                            if (meta.genre != null) {
                                bundle.putString("genre", meta.genre)
                            }

                            if (meta.releaseDate != null) {
                                bundle.putString("release_date", meta.releaseDate)
                            }

                            if (meta.durationMs > 0) {
                                bundle.putLong("duration_ms", meta.durationMs)
                                _duration.value = meta.durationMs
                            }

                            val artworkUri =
                                if (meta.artwork != null) {
                                    val path =
                                        mkaExtractor.saveArtworkToCache(
                                            meta.artwork,
                                            uri,
                                            meta.album
                                        )

                                    if (path != null) {
                                        android.net.Uri.fromFile(File(path))
                                    } else {
                                        null
                                    }
                                } else {
                                    null
                                }

                            val newMetadata =
                                currentMetadata.buildUpon()
                                    .setTitle(meta.title ?: currentMetadata.title)
                                    .setArtist(
                                        meta.artist
                                            ?: meta.albumArtist
                                            ?: currentMetadata.artist
                                    )
                                    .setAlbumTitle(
                                        meta.album ?: currentMetadata.albumTitle
                                    )
                                    .apply {
                                        if (meta.artwork != null) {
                                            setArtworkData(
                                                meta.artwork,
                                                MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                            )
                                        }

                                        if (artworkUri != null) {
                                            setArtworkUri(artworkUri)
                                        }
                                    }
                                    .setExtras(bundle)
                                    .build()

                            controller?.replaceMediaItem(
                                index,
                                item.buildUpon()
                                    .setMediaMetadata(newMetadata)
                                    .build()
                            )

                            updatePlaylist()
                        }

                        return@launch
                    }
                }

                var totalSize = -1L

                try {
                    context.contentResolver
                        .openFileDescriptor(uri, "r")
                        ?.use { pfd ->
                            totalSize = pfd.statSize
                        }
                } catch (_: Exception) {
                    if (uriStr.startsWith("file://") || uriStr.startsWith("/")) {
                        totalSize = File(uri.path ?: uriStr).length()
                    }
                }

                if (totalSize <= 0L) return@launch

                val mmr = android.media.MediaMetadataRetriever()

                var title: String? =
                    currentMetadata.title?.toString()

                var artist: String? =
                    currentMetadata.artist?.toString()

                var album: String? =
                    currentMetadata.albumTitle?.toString()

                var durationStr: String? = null
                var bitrateDirect: String? = null
                var mimeType: String? = null
                var bitsPerSample: String? = null
                var sampleRate: String? = null
                var mmrChannels: String? = null
                var replayGainValue = 0.0f

                try {
                    mmr.setDataSource(context, uri)

                    title =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_TITLE
                        ) ?: title

                    artist =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST
                        ) ?: artist

                    album =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM
                        ) ?: album

                    durationStr =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                        )

                    bitrateDirect =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE
                        )

                    mimeType =
                        mmr.extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE
                        )

                    bitsPerSample = mmr.extractMetadata(39)
                    sampleRate = mmr.extractMetadata(38)
                    mmrChannels = mmr.extractMetadata(33)

                    val artworkData = mmr.embeddedPicture

                    if (artworkData != null) {
                        extras.putByteArray("extracted_artwork", artworkData)
                    }
                } catch (e: Exception) {
                    Log.w(
                        "PlayerViewModel",
                        "MMR falhou no arquivo local: ${e.message}"
                    )
                } finally {
                    try {
                        mmr.release()
                    } catch (_: Exception) {
                    }
                }

                val extractedDuration =
                    durationStr?.toLongOrNull() ?: 0L

                var headerBitDepth: String? = null
                var headerSampleRate: String? = null
                var headerChannels: Int? = null

                if (
                    mimeType?.contains("flac", ignoreCase = true) == true ||
                    lowerUri.endsWith(".flac")
                ) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val tempFile =
                            File.createTempFile("local_meta", ".flac", context.cacheDir)

                        try {
                            val buffer = ByteArray(65536)
                            val read = input.read(buffer)

                            if (read > 0) {
                                FileOutputStream(tempFile).use {
                                    it.write(buffer, 0, read)
                                }

                                val result = parseFlacHeader(tempFile)

                                if (result != null) {
                                    headerBitDepth = result[0] as? String
                                    headerSampleRate = result[1] as? String
                                    headerChannels = result[2] as? Int

                                    val rg = result[3] as? Float
                                    if (rg != null) replayGainValue = rg
                                }
                            }
                        } finally {
                            tempFile.delete()
                        }
                    }
                } else if (
                    mimeType?.contains("wav", ignoreCase = true) == true ||
                    lowerUri.endsWith(".wav") ||
                    lowerUri.endsWith(".wave")
                ) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val tempFile =
                            File.createTempFile("local_meta", ".wav", context.cacheDir)

                        try {
                            val buffer = ByteArray(65536)
                            val read = input.read(buffer)

                            if (read > 0) {
                                FileOutputStream(tempFile).use {
                                    it.write(buffer, 0, read)
                                }

                                val result = parseWavHeader(tempFile)

                                if (result != null) {
                                    headerBitDepth = result[0] as? String
                                    headerSampleRate = result[1] as? String
                                    headerChannels = result[2] as? Int

                                    val rg = result[3] as? Float
                                    if (rg != null) replayGainValue = rg
                                }
                            }
                        } finally {
                            tempFile.delete()
                        }
                    }
                }

                val detectedChannels =
                    headerChannels ?: (mmrChannels?.toIntOrNull() ?: 2)

                val finalBitDepth =
                    when {
                        !bitsPerSample.isNullOrBlank() -> "$bitsPerSample bit"
                        !headerBitDepth.isNullOrBlank() -> headerBitDepth
                        else -> ""
                    }

                val formattedSampleRate =
                    when {
                        !sampleRate.isNullOrBlank() ->
                            "${sampleRate.toDouble() / 1000.0} kHz"

                        !headerSampleRate.isNullOrBlank() ->
                            headerSampleRate

                        else -> ""
                    }

                val bitrateBps = bitrateDirect?.toLongOrNull() ?: 0L

                val calculatedBitrate =
                    if (totalSize > 0 && extractedDuration > 0) {
                        ((totalSize.toDouble() * 8.0) /
                            (extractedDuration.toDouble() / 1000.0)).toLong()
                    } else if (bitrateBps in 1..99_999_999) {
                        bitrateBps
                    } else {
                        0L
                    }

                val kbps = calculatedBitrate / 1000
                val finalBitrateText =
                    if (kbps > 0) "$kbps kbps" else ""

                val ext =
                    uriStr.substringBefore("?")
                        .substringAfterLast(".", "")
                        .lowercase()

                val isMp4Container =
                    ext == "m4a" ||
                        ext == "mp4" ||
                        mimeType?.contains("mp4", ignoreCase = true) == true

                val isLocalAlac =
                    isMp4Container && looksLikeAlacMp4(context, uri)

                withContext(Dispatchers.Main) {
                    if (controller?.currentMediaItem?.mediaId != transitionMediaId) {
                        return@withContext
                    }

                    val bundle = Bundle(extras)

                    bundle.putBoolean("isExtracted", true)
                    bundle.putFloat("replay_gain", replayGainValue)

                    if (!finalBitDepth.isNullOrBlank()) {
                        bundle.putString("bitDepth", finalBitDepth)
                    }

                    if (!formattedSampleRate.isNullOrBlank()) {
                        bundle.putString("sampleRate", formattedSampleRate)
                    }

                    bundle.putInt("channels", detectedChannels)

                    if (finalBitrateText.isNotEmpty()) {
                        bundle.putString("bitrate", finalBitrateText)
                    }

                    if (extractedDuration > 0) {
                        bundle.putLong("duration_ms", extractedDuration)
                        _duration.value = extractedDuration
                    }

                    val rawCodec =
                        if (isLocalAlac) {
                            "ALAC"
                        } else {
                            mimeType
                                ?.replace("audio/", "")
                                ?.uppercase()
                                ?: guessCodecFromExtension(ext)
                        }

                    val finalCodec =
                        normalizeCodec(
                            codecRaw = rawCodec,
                            mimeRaw = mimeType,
                            extRaw = ext,
                            channels = detectedChannels
                        )

                    bundle.putString("codec", finalCodec)
                    bundle.putString("source_ext", ext)

                    updateAudioFormatBadge(
                        mediaId = transitionMediaId,
                        codec = finalCodec,
                        bitDepth = finalBitDepth,
                        sampleRate = formattedSampleRate,
                        channels = null,
                        mime = mimeType,
                        ext = ext,
                        channelCount = detectedChannels,
                        bitrate = finalBitrateText,
                        isTidal = false
                    )

                    val artworkData = bundle.getByteArray("extracted_artwork")

                    val newMetadata =
                        currentMetadata.buildUpon()
                            .setTitle(title ?: currentMetadata.title)
                            .setArtist(artist ?: currentMetadata.artist)
                            .setAlbumTitle(album ?: currentMetadata.albumTitle)
                            .apply {
                                if (artworkData != null) {
                                    setArtworkData(
                                        artworkData,
                                        MediaMetadata.PICTURE_TYPE_FRONT_COVER
                                    )
                                }
                            }
                            .setExtras(bundle)
                            .build()

                    controller?.replaceMediaItem(
                        index,
                        item.buildUpon()
                            .setMediaMetadata(newMetadata)
                            .build()
                    )

                    updatePlaylist()
                }
            } catch (e: Exception) {
                Log.e(
                    "PlayerViewModel",
                    "Erro na análise de sinal local: ${e.message}",
                    e
                )
            }
        }
    }

    private fun applySyncInfo(args: Bundle) {
        val actualSR = args.getInt("actual_sr", 0)
        val actualBits = args.getInt("actual_bits", 0)
        val actualBitrate = args.getInt("actual_bitrate", 0)
        val actualCodec = args.getString("actual_codec", "PCM") ?: "PCM"
        val actualChannels = args.getInt("actual_channels", 2)

        if (actualSR <= 0 || actualChannels <= 0) return

        rendererSynced = true

        val current = _audioFormatInfo.value

        val displaySR =
            if (actualSR == 44101) 44100 else actualSR

        val newSR = "${displaySR / 1000.0} kHz"

        val formattedCodec =
            getFriendlyCodecName(actualCodec, actualChannels)

        val safeFormattedCodec =
            if (shouldKeepCurrentCodec(current.codec, formattedCodec)) {
                current.codec
            } else {
                formattedCodec
            }

        val isAtmosActual =
            safeFormattedCodec == "Dolby Atmos"

        val isDsdActual =
            safeFormattedCodec == "DSD" ||
                current.codec == "DSD" ||
                current.badge.kind == BadgeKind.Dsd

        val isLosslessActual =
            actualCodec.contains("flac", ignoreCase = true) ||
                actualCodec.contains("wav", ignoreCase = true) ||
                actualCodec.contains("aiff", ignoreCase = true) ||
                actualCodec.contains("aif", ignoreCase = true) ||
                actualCodec.contains("alac", ignoreCase = true) ||
                actualCodec.contains("pcm", ignoreCase = true) ||
                formattedCodec in setOf("FLAC", "WAV", "AIFF", "ALAC", "WAVPACK")

        val fallbackBits =
            when {
                isDsdActual -> "1 bit"
                isAtmosActual -> ""

                isLosslessActual -> {
                    when (actualBits) {
                        24 -> "24 bit"
                        16 -> "16 bit"
                        32 -> "32 bit"
                        else -> if (actualBits > 0) "$actualBits bit" else ""
                    }
                }

                else -> ""
            }

        val newBits =
            if (current.bitDepth.isNotBlank() && current.bitDepth.contains("bit")) {
                if (
                    actualBits == 32 &&
                    (
                        current.bitDepth.contains("16") ||
                            current.bitDepth.contains("24") ||
                            current.bitDepth.contains("1 bit")
                        )
                ) {
                    current.bitDepth
                } else if (actualBits == 32 && isLosslessActual) {
                    if (
                        current.bitDepth == "---" ||
                        current.bitDepth.isBlank()
                    ) {
                        ""
                    } else {
                        current.bitDepth
                    }
                } else {
                    fallbackBits
                }
            } else {
                if (actualBits == 32 && isLosslessActual) {
                    ""
                } else {
                    fallbackBits
                }
            }

        val newBitrate =
            if (actualBitrate > 0) {
                "${actualBitrate / 1000} kbps"
            } else {
                current.bitrate
            }

        val finalSR =
            if (isAtmosActual) "" else newSR

        val finalBits =
            if (isAtmosActual) "" else newBits

        val finalChannels =
            if (isAtmosActual) "" else formatChannels(actualChannels)

        val ext =
            controller?.currentMediaItem
                ?.mediaMetadata
                ?.extras
                ?.getString("source_ext")

        val finalCodec =
            if (isDsdActual) {
                "DSD"
            } else {
                safeFormattedCodec
            }

        updateAudioFormatBadge(
            mediaId = controller?.currentMediaItem?.mediaId,
            codec = finalCodec,
            bitDepth = finalBits,
            sampleRate = finalSR,
            channels = finalChannels,
            mime = actualCodec,
            ext = ext,
            channelCount = actualChannels,
            bitrate = newBitrate,
            isTidal = current.isTidal
        )
    }

    private fun getFriendlyCodecName(codec: String, channels: Int): String {
        val lower = codec.lowercase()

        val isAtmos =
            lower.contains("eac3-joc") ||
                lower.contains("e-ac-3-joc") ||
                lower.contains("eac3_joc") ||
                (lower.contains("eac3") && lower.contains("joc")) ||
                lower.contains("true-hd") ||
                lower.contains("truehd") ||
                lower.contains("mlp") ||
                lower.contains("ac-4") ||
                lower.contains("ac4") ||
                lower.contains("atmos") ||
                (lower.contains("eac3") && channels >= 6)

        if (isAtmos) return "Dolby Atmos"

        val isDsd =
            lower == "dsd" ||
                lower == "dsf" ||
                lower == "dff" ||
                lower.contains("dsf") ||
                lower.contains("dff") ||
                lower.contains("dsd")

        if (isDsd) return "DSD"

        return when {
            lower.contains("flac") -> "FLAC"

            lower.contains("wavpack") ||
                lower == "wv" -> "WAVPACK"

            lower.contains("wav") ||
                lower.contains("wave") -> "WAV"

            lower.contains("alac") ||
                lower.contains("apple") -> "ALAC"

            lower.contains("aiff") ||
                lower.contains("aif") -> "AIFF"

            lower.contains("opus") -> "OPUS"

            lower.contains("mp3") ||
                lower.contains("mpeg") -> "MP3"

            lower.contains("aac") ||
                lower.contains("mp4a.40") ||
                lower.contains("mp4a-latm") -> "AAC"

            lower == "m4a" ||
                lower == "mp4" ||
                lower == "audio/mp4" -> ""

            lower == "video/matroska" ||
                lower == "audio/matroska" ||
                lower.contains("matroska") ||
                lower.contains("mka") -> "MKA"

            else ->
                codec.uppercase()
                    .replace("AUDIO/", "")
                    .replace("X-", "")
                    .replace("MATROSKA", "MKA")
                    .replace("MIMETYPE", "")
                    .trim()
        }
    }

    private fun guessCodecFromExtension(ext: String): String {
        return when (ext.lowercase()) {
            "dsf", "dff", "dsd" -> "DSD"
            "flac" -> "FLAC"
            "alac" -> "ALAC"
            "aac" -> "AAC"
            "m4a", "mp4" -> ""
            "aiff", "aif" -> "AIFF"
            "wav", "wave" -> "WAV"
            "wv", "wavpack" -> "WAVPACK"
            "mka" -> "MKA"
            "mp3" -> "MP3"
            "opus" -> "OPUS"
            else -> ext.uppercase()
        }
    }

    private fun isAtmosCodec(raw: String): Boolean {
        val lower = raw.lowercase()

        return lower.contains("eac3-joc") ||
            lower.contains("e-ac-3-joc") ||
            lower.contains("eac3_joc") ||
            (lower.contains("eac3") && lower.contains("joc")) ||
            lower.contains("truehd") ||
            lower.contains("true-hd") ||
            lower.contains("mlp") ||
            lower.contains("ac-4") ||
            lower.contains("ac4") ||
            lower.contains("dolby atmos") ||
            lower.contains("atmos")
    }

    private fun isAtmosCompatible(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("eac3") ||
            lower.contains("ac-3") ||
            lower.contains("ac3") ||
            lower.contains("ac-4") ||
            lower.contains("ac4") ||
            lower.contains("truehd") ||
            lower.contains("true-hd") ||
            lower.contains("mlp") ||
            lower.contains("atmos")
    }

    private fun cleanCodecCandidate(value: String?): String {
        val cleaned = value
            ?.trim()
            ?.replace("audio/", "", ignoreCase = true)
            ?.replace("video/", "", ignoreCase = true)
            ?.replace("x-", "", ignoreCase = true)
            ?.uppercase()
            .orEmpty()

        return when {
            cleaned.isBlank() -> ""
            cleaned == "0" -> ""
            cleaned == "UNKNOWN" -> ""
            cleaned == "NULL" -> ""
            cleaned == "AUDIO/RAW" -> ""
            cleaned == "RAW" -> ""
            cleaned == "PCM" -> ""
            cleaned == "MP4" -> ""
            cleaned == "M4A" -> ""
            cleaned == "MP4A" -> ""
            cleaned == "MATROSKA" -> "MKA"
            else -> cleaned
        }
    }

    private fun isWeakCodec(codec: String?): Boolean {
        val c = cleanCodecCandidate(codec).lowercase()

        return c.isBlank() ||
            c == "0" ||
            c == "unknown" ||
            c == "raw" ||
            c == "pcm" ||
            c == "audio/raw" ||
            c.startsWith("pcm_") ||
            c.startsWith("pcm-") ||
            c.contains("f32") ||
            c.contains("s16") ||
            c.contains("s24") ||
            c.contains("s32") ||
            c.contains("float") ||
            c == "aac" ||
            c == "mp4a" ||
            c == "m4a" ||
            c == "mp4" ||
            c == "mka" ||
            c == "matroska" ||
            c == "video/matroska" ||
            c == "audio/matroska"
    }

    private fun isStrongCodec(codec: String?): Boolean {
        val c = cleanCodecCandidate(codec).uppercase()
        return c == "FLAC" || c == "DSD" || c == "ALAC" || c == "WAVPACK" ||
                c == "AIFF" || c == "DOLBY ATMOS" || c == "ATMOS" || c == "MQA" ||
                isAtmosCodec(codec.orEmpty())
    }

    private fun shouldKeepCurrentCodec(current: String?, incoming: String?): Boolean {
        val currentValue = current.orEmpty()
        val incomingValue = incoming.orEmpty()

        if (isAtmosCodec(currentValue) && !isAtmosCodec(incomingValue)) {
            return true
        }

        if (
            isStrongCodec(current) &&
            (
                isWeakCodec(incoming) ||
                    incomingValue.isBlank() ||
                    incomingValue == "0" ||
                    incomingValue.equals("UNKNOWN", ignoreCase = true)
                )
        ) {
            return true
        }

        return false
    }

    private fun normalizeCodec(
        codecRaw: String?,
        mimeRaw: String?,
        extRaw: String?,
        channels: Int = 2
    ): String {
        val joined = listOfNotNull(codecRaw, mimeRaw, extRaw)
            .joinToString(" ")
            .lowercase()

        val cleanedCodec = cleanCodecCandidate(codecRaw)

        return when {
            isAtmosCodec(joined) -> "Dolby Atmos"

            joined.contains("alac") ||
                joined.contains("apple lossless") ||
                extRaw.equals("alac", true) -> "ALAC"

            joined.contains("dsf") ||
                joined.contains("dff") ||
                joined.contains("dsd") -> "DSD"

            joined.contains("flac") -> "FLAC"

            joined.contains("aiff") ||
                joined.contains(".aif") ||
                extRaw.equals("aif", true) ||
                extRaw.equals("aiff", true) -> "AIFF"

            joined.contains("wavpack") ||
                extRaw.equals("wv", true) ||
                extRaw.equals("wavpack", true) -> "WAVPACK"

            joined.contains("wav") ||
                joined.contains("wave") -> "WAV"

            joined.contains("mka") ||
                joined.contains("matroska") ->
                if (channels >= 6 || isAtmosCodec(joined)) "Dolby Atmos" else "MKA"

            joined.contains("opus") -> "OPUS"

            joined.contains("mp3") ||
                joined.contains("mpeg") -> "MP3"


            joined.contains("aac") ||
                joined.contains("mp4a.40") ||
                joined.contains("mp4a-latm") -> "AAC"

            cleanedCodec == "MP4" ||
                cleanedCodec == "M4A" ||
                cleanedCodec == "MP4A" -> ""

            else -> cleanedCodec
        }
    }

    private fun formatChannels(channelCount: Int): String {
        return when (channelCount) {
            1 -> "Mono"
            2 -> "2 Ch"
            6 -> "5.1 Ch"
            8 -> "7.1 Ch"
            else -> if (channelCount > 0) "$channelCount Ch" else ""
        }
    }

    private fun normalizeChannels(
        channelCount: Int,
        fallback: String = ""
    ): String {
        return when {
            fallback.isNotBlank() -> fallback
            channelCount == 1 -> "Mono"
            channelCount == 2 -> "2 Ch"
            channelCount == 6 -> "5.1 Ch"
            channelCount == 8 -> "7.1 Ch"
            channelCount > 0 -> "$channelCount Ch"
            else -> ""
        }
    }

    private fun buildBadgeInfo(
        codecRaw: String?,
        bitDepthRaw: String?,
        sampleRateRaw: String?,
        mimeRaw: String?,
        extRaw: String?,
        channelCount: Int = 0,
        isTidal: Boolean = false
    ): PlayerBadgeInfo {
        val codec =
            normalizeCodec(
                codecRaw = codecRaw,
                mimeRaw = mimeRaw,
                extRaw = extRaw,
                channels = channelCount
            )

        if (codec == "Dolby Atmos") {
            return PlayerBadgeInfo(
                text = "Dolby Atmos",
                kind = BadgeKind.Atmos,
                isPulsing = true
            )
        }

        val bitDepth =
            when {
                codec == "DSD" -> "1 bit"
                else -> normalizeBadgeBitDepth(bitDepthRaw)
            }

        val sampleRate = normalizeBadgeSampleRate(sampleRateRaw)
        val isDsdBadge = codec == "DSD" || bitDepth == "1 bit"
        val badgeSampleRate =
            if (isDsdBadge) {
                formatDsdBadgeSampleRate(sampleRate)
            } else {
                sampleRate
            }

        val srValue =
            sampleRate
                .replace("kHz", "")
                .replace("KHz", "")
                .trim()
                .toDoubleOrNull() ?: 0.0

        val text =
            if (isTidal) {
                when {
                    bitDepth.contains("24") || bitDepth.contains("32") || srValue > 48.0 -> "Max"
                    else -> "Lossless"
                }
            } else {
                ""
            }

        val kind =
            when {
                bitDepth == "1 bit" -> BadgeKind.Dsd

                bitDepth.contains("24") && srValue >= 352.0 ->
                    BadgeKind.UltraHiRes

                bitDepth.contains("32") && srValue >= 352.0 ->
                    BadgeKind.UltraHiRes

                bitDepth.contains("24") -> BadgeKind.HiRes24

                bitDepth.contains("32") -> BadgeKind.HiRes32

                bitDepth.contains("16") -> BadgeKind.Lossless16

                else -> BadgeKind.None
            }

        if (text.isBlank()) {
            return PlayerBadgeInfo()
        }

        return PlayerBadgeInfo(
            text = text,
            kind = kind,
            isPulsing = kind != BadgeKind.None
        )
    }

    private fun formatDsdBadgeSampleRate(sampleRate: String): String {
        val sampleRateKHz =
            Regex("""\d+(?:\.\d+)?""")
                .find(sampleRate)
                ?.value
                ?.toDoubleOrNull()
                ?: return ""

        if (sampleRateKHz <= 0.0) {
            return ""
        }

        return String.format(
            java.util.Locale.US,
            "%.1f MHz",
            sampleRateKHz / 1000.0
        )
    }

    private fun normalizeBadgeSampleRate(value: String?): String {
        val cleaned =
            value
                ?.trim()
                ?.replace("KHz", "kHz")
                ?.replace("khz", "kHz")
                ?.takeIf { it.isNotBlank() && it != "---" }
                ?: return ""

        val lower = cleaned.lowercase()

        if (!lower.contains("khz") && !lower.contains("hz")) {
            return ""
        }

        val numericValue =
            Regex("""\d+(?:\.\d+)?""")
                .find(cleaned)
                ?.value
                ?.toDoubleOrNull()
                ?: return ""

        return if (lower.contains("khz")) {
            cleaned
        } else {
            "${numericValue / 1000.0} kHz"
        }
    }

    private fun normalizeBadgeBitDepth(value: String?): String {
        val cleaned =
            value
                ?.trim()
                ?.takeIf { it.isNotBlank() && it != "---" }
                ?: return ""

        return if (cleaned.contains("bit", ignoreCase = true)) {
            cleaned
        } else {
            ""
        }
    }

    private fun updateAudioFormatBadge(
        mediaId: String?,
        codec: String?,
        bitDepth: String?,
        sampleRate: String?,
        channels: String?,
        mime: String?,
        ext: String?,
        channelCount: Int = 0,
        bitrate: String = "",
        isTidal: Boolean = false
    ) {
        val current = _audioFormatInfo.value
        val isNewSong = mediaId != null && mediaId != current.mediaId

        val incomingNormalized =
            normalizeCodec(
                codecRaw = codec,
                mimeRaw = mime,
                extRaw = ext,
                channels = channelCount
            )

        val currentIsAtmos = if (isNewSong) false else (
            current.badge.kind == BadgeKind.Atmos ||
            current.badge.text == "Dolby Atmos" ||
            isAtmosCodec(current.codec)
        )

        val normalizedCodec =
            when {
                currentIsAtmos && !isAtmosCodec(incomingNormalized) ->
                    "Dolby Atmos"

                shouldKeepCurrentCodec(current.codec, incomingNormalized) ->
                    current.codec

                incomingNormalized.isBlank() ||
                    incomingNormalized == "0" ||
                    incomingNormalized == "UNKNOWN" ->
                    current.codec

                else ->
                    incomingNormalized
            }

        val incomingBitDepth = normalizeBadgeBitDepth(bitDepth)
        val currentBitDepth = if (isNewSong) "" else normalizeBadgeBitDepth(current.bitDepth)
        val incomingSampleRate = normalizeBadgeSampleRate(sampleRate)
        val currentSampleRate = if (isNewSong) "" else normalizeBadgeSampleRate(current.sampleRate)

        val finalBitDepth =
            when {
                normalizedCodec == "DSD" -> "1 bit"
                incomingBitDepth.isNotBlank() -> incomingBitDepth
                currentBitDepth.isNotBlank() -> currentBitDepth
                else -> ""
            }

        val finalSampleRate =
            incomingSampleRate.ifBlank { currentSampleRate }

        val finalChannels =
            channels?.takeIf { it.isNotBlank() }
                ?: normalizeChannels(channelCount)
                    .takeIf { it.isNotBlank() }
                ?: if (isNewSong) "" else current.channels

        val badge =
            buildBadgeInfo(
                codecRaw = normalizedCodec,
                bitDepthRaw = finalBitDepth,
                sampleRateRaw = finalSampleRate,
                mimeRaw = mime,
                extRaw = ext,
                channelCount = channelCount,
                isTidal = isTidal
            )

        val finalBadge =
            if (currentIsAtmos && badge.kind != BadgeKind.Atmos && isAtmosCompatible(normalizedCodec)) {
                current.badge
            } else if (badge.text.isBlank() && current.badge.text.isNotBlank() && !isNewSong) {
                current.badge
            } else if (badge == current.badge) {
                current.badge
            } else {
                badge
            }

        _audioFormatInfo.value =
            AudioFormatInfo(
                mediaId = mediaId ?: current.mediaId,
                codec = normalizedCodec,
                bitDepth = finalBitDepth,
                sampleRate = finalSampleRate,
                channels = finalChannels,
                bitrate = bitrate.ifBlank { if (isNewSong) "" else current.bitrate },
                isTidal = isTidal,
                badge = finalBadge
            )
    }

    private fun looksLikeAlacMp4(file: File): Boolean {
        return try {
            if (!file.exists() || file.length() <= 0L) {
                false
            } else {
                file.inputStream().use { input ->
                    val maxBytes =
                        kotlin.math.min(file.length(), 1024L * 1024L).toInt()
                    val buffer = ByteArray(maxBytes)
                    val bytesRead = input.read(buffer)

                    if (bytesRead <= 0) {
                        false
                    } else {
                        val headerText =
                            String(buffer, 0, bytesRead, Charsets.ISO_8859_1)
                        headerText.contains("alac", ignoreCase = true)
                    }
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun looksLikeAlacMp4(context: Context, uri: android.net.Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(1024 * 1024)
                val bytesRead = input.read(buffer)

                if (bytesRead <= 0) {
                    false
                } else {
                    val headerText =
                        String(buffer, 0, bytesRead, Charsets.ISO_8859_1)
                    headerText.contains("alac", ignoreCase = true)
                }
            } ?: false
        } catch (_: Exception) {
            val path = uri.path

            if (
                (uri.scheme == "file" || uri.scheme.isNullOrBlank()) &&
                !path.isNullOrBlank()
            ) {
                looksLikeAlacMp4(File(path))
            } else {
                false
            }
        }
    }

    private fun parseFlacHeader(file: File): List<Any?>? {
        return try {
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                val bytesRead = input.read(buffer)

                if (bytesRead <= 0) return null

                var flacOffset = -1

                for (i in 0 until bytesRead - 4) {
                    if (
                        buffer[i] == 'f'.code.toByte() &&
                        buffer[i + 1] == 'L'.code.toByte() &&
                        buffer[i + 2] == 'a'.code.toByte() &&
                        buffer[i + 3] == 'C'.code.toByte()
                    ) {
                        flacOffset = i
                        break
                    }
                }

                if (flacOffset == -1 || flacOffset + 42 > bytesRead) {
                    return null
                }

                val streamStart = flacOffset

                val b18 = buffer[streamStart + 18].toInt() and 0xFF
                val b19 = buffer[streamStart + 19].toInt() and 0xFF
                val b20 = buffer[streamStart + 20].toInt() and 0xFF
                val b21 = buffer[streamStart + 21].toInt() and 0xFF

                val sr =
                    (b18 shl 12) or
                        (b19 shl 4) or
                        ((b20 and 0xF0) shr 4)

                val ch =
                    ((b20 and 0x0E) shr 1) + 1

                val bps =
                    (((b20 and 0x01) shl 4) or
                        ((b21 and 0xF0) shr 4)) + 1

                var replayGain: Float? = null

                val vorbisString =
                    String(buffer, 0, bytesRead, Charsets.UTF_8)

                if (
                    vorbisString.contains(
                        "REPLAYGAIN_TRACK_GAIN",
                        ignoreCase = true
                    )
                ) {
                    val gainPart =
                        vorbisString
                            .substringAfter("REPLAYGAIN_TRACK_GAIN=")
                            .substringBefore(" dB")
                            .substringBefore("\n")
                            .trim()

                    replayGain = gainPart.toFloatOrNull()
                }

                fun extractTag(key: String): String? {
                    val upper = vorbisString.uppercase()
                    val idx = upper.indexOf(key)

                    if (idx == -1) return null

                    val start = idx + key.length
                    var end = start

                    while (end < vorbisString.length) {
                        val c = vorbisString[end]

                        if (c.code < 32) break

                        end++
                    }

                    val value =
                        vorbisString.substring(start, end).trim()

                    return if (value.isNotEmpty()) value else null
                }

                val parsedTitle =
                    extractTag("TITLE=")
                        ?: extractTag("TRACKTITLE=")
                        ?: extractTag("NAME=")

                val parsedArtist =
                    extractTag("ARTIST=")
                        ?: extractTag("ALBUMARTIST=")
                        ?: extractTag("PERFORMER=")

                val parsedAlbum =
                    extractTag("ALBUM=")

                if (sr > 0 && bps > 0) {
                    listOf(
                        "$bps bit",
                        "${sr / 1000.0} kHz",
                        ch,
                        replayGain,
                        parsedTitle,
                        parsedArtist,
                        parsedAlbum
                    )
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseWavHeader(file: File): List<Any?>? {
        return try {
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                val bytesRead = input.read(buffer)

                if (bytesRead < 44) return null

                val ch =
                    (buffer[22].toInt() and 0xFF) or
                        ((buffer[23].toInt() and 0xFF) shl 8)

                val sr =
                    (buffer[24].toInt() and 0xFF) or
                        ((buffer[25].toInt() and 0xFF) shl 8) or
                        ((buffer[26].toInt() and 0xFF) shl 16) or
                        ((buffer[27].toInt() and 0xFF) shl 24)

                val bps =
                    (buffer[34].toInt() and 0xFF) or
                        ((buffer[35].toInt() and 0xFF) shl 8)

                var replayGain: Float? = null

                val ascii =
                    String(buffer, 0, bytesRead, Charsets.US_ASCII)

                if (
                    ascii.contains(
                        "REPLAYGAIN_TRACK_GAIN",
                        ignoreCase = true
                    )
                ) {
                    val gainPart =
                        ascii
                            .substringAfter("REPLAYGAIN_TRACK_GAIN=")
                            .substringBefore(" dB")
                            .substringBefore("\n")
                            .trim()

                    replayGain = gainPart.toFloatOrNull()
                }

                if (sr > 0 && bps > 0) {
                    listOf(
                        "$bps bit",
                        "${sr / 1000.0} kHz",
                        ch,
                        replayGain
                    )
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun updatePlaylist() {
        val currentItems =
            mutableListOf<androidx.media3.common.MediaItem>()

        val count = controller?.mediaItemCount ?: 0

        for (i in 0 until count) {
            controller?.getMediaItemAt(i)?.let {
                currentItems.add(it)
            }
        }

        _currentPlaylist.value = currentItems
    }
}
