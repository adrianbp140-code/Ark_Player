package com.arkplayer.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.arkplayer.ui.MainActivity
import com.arkplayer.usb.UsbDacDetector
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture





@UnstableApi
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var player: ArkLowLatencyPlayer

    private var lastTechInfoCache = Bundle()
    private val handler = Handler(Looper.getMainLooper())
    private var audioDeviceCallback: android.media.AudioDeviceCallback? = null

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (
                events.contains(Player.EVENT_TRACKS_CHANGED) ||
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
            ) {
                syncTechnicalInfo()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        AppPreferences.load(this)

        initializePlayer()
        setupUsbMonitoring()
        setupAudioDeviceCallback()
    }

    private fun initializePlayer() {
        player = ArkLowLatencyPlayer(this)
        player.exoPlayer.addListener(playerListener)

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSession.Builder(this, player.exoPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(object : MediaSession.Callback {
                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    return when (customCommand.customAction) {
                        "ACTION_RESTART_PLAYER" -> {
                            restartPlayerSoft()
                            Futures.immediateFuture(
                                SessionResult(SessionResult.RESULT_SUCCESS)
                            )
                        }

                        "ACTION_REPLAY_GAIN" -> {
                            val enabled = args.getBoolean("enabled", false)


                            Futures.immediateFuture(
                                SessionResult(SessionResult.RESULT_SUCCESS)
                            )
                        }

                        else -> Futures.immediateFuture(
                            SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
                        )
                    }
                }
            })
            .build()
    }

    private fun setupUsbMonitoring() {
        UsbDacDetector.startListening(this, object : com.arkplayer.usb.UsbDacListener {
            override fun onDacConnected(info: com.arkplayer.usb.UsbDacInfo) {

                if (info.hasVolumeButtons) {
                }
            }

            override fun onDacDisconnected() {
            }

            override fun onPermissionGranted(device: android.hardware.usb.UsbDevice) {
            }

            override fun onPermissionDenied(device: android.hardware.usb.UsbDevice) {
                Log.w(
                    "PlaybackService",
                    "Permissão USB negada: ${device.productName ?: device.deviceName}"
                )
            }
        })
    }

    private fun setupAudioDeviceCallback() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        audioDeviceCallback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
                val isOutputDisconnected = removedDevices.any {
                    it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                }

                if (isOutputDisconnected) {
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val safetyVol = (maxVol * 0.05).toInt().coerceAtLeast(1)

                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, safetyVol, 0)

                }
            }
        }

        audioManager.registerAudioDeviceCallback(audioDeviceCallback, handler)
    }





    private fun restartPlayerSoft() {
        handler.post {
            val exo = player.exoPlayer

            val mediaItems = mutableListOf<androidx.media3.common.MediaItem>()
            for (i in 0 until exo.mediaItemCount) {
                mediaItems.add(exo.getMediaItemAt(i))
            }

            if (mediaItems.isEmpty()) return@post

            val currentIndex = exo.currentMediaItemIndex.coerceAtLeast(0)
            val position = exo.currentPosition.coerceAtLeast(0L)
            val shouldPlay = exo.playWhenReady

            try {
                exo.stop()
                exo.clearMediaItems()
                exo.setMediaItems(mediaItems, currentIndex, position)
                exo.prepare()
                exo.playWhenReady = shouldPlay

            } catch (e: Exception) {
                Log.e("PlaybackService", "Falha no restart leve: ${e.message}", e)
            }
        }
    }





    private fun syncTechnicalInfo() {
        val exo = player.exoPlayer
        val format = exo.audioFormat ?: return
        val mediaId = exo.currentMediaItem?.mediaId ?: return

        val actualBits = when (format.pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT -> 32
            C.ENCODING_PCM_FLOAT -> 32
            else -> 0
        }

        val args = Bundle().apply {
            putString("media_id", mediaId)
            putInt("actual_sr", format.sampleRate)
            putInt("actual_channels", format.channelCount)
            putInt("actual_bitrate", format.bitrate)
            putInt("actual_bits", actualBits)
            putString(
                "actual_codec",
                listOfNotNull(format.sampleMimeType, format.codecs)
                    .joinToString(" ")
                    .ifBlank { "PCM" }
            )
        }

        lastTechInfoCache = args

        mediaSession?.broadcastCustomCommand(
            SessionCommand("SYNC_TECH_INFO", Bundle.EMPTY),
            args
        )
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo
    ): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        UsbDacDetector.stopListening(this)

        audioDeviceCallback?.let {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.unregisterAudioDeviceCallback(it)
        }

        audioDeviceCallback = null

        if (::player.isInitialized) {
            player.exoPlayer.removeListener(playerListener)
        }

        mediaSession?.let {
            player.release()
            it.release()
            mediaSession = null
        }

        super.onDestroy()
    }
}