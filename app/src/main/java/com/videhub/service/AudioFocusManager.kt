package com.videhub.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.Player

class AudioFocusManager(private val context: Context, private val player: Player) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var resumeOnFocusGain = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        mainHandler.post {
            try {
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        player.volume = 1f
                        if (resumeOnFocusGain) {
                            player.play()
                        }
                        resumeOnFocusGain = false
                    }
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        resumeOnFocusGain = false
                        player.pause()
                        abandonAudioFocus()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                        resumeOnFocusGain = player.playWhenReady
                        player.pause()
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        player.volume = 0.2f
                    }
                }
            } catch (e: Exception) {
                Log.w("AudioFocusManager", "Player state error on audio focus change: ${e.message}")
            }
        }
    }

    private val audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setOnAudioFocusChangeListener(focusChangeListener)
        .build()

    fun requestAudioFocus(): Boolean {
        val manager = audioManager ?: return false
        val result = manager.requestAudioFocus(audioFocusRequest)
        Log.d("AudioFocusManager", "requestAudioFocus returned: $result (GRANTED = ${AudioManager.AUDIOFOCUS_REQUEST_GRANTED})")
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    fun abandonAudioFocus() {
        try {
            audioManager?.abandonAudioFocusRequest(audioFocusRequest)
        } catch (e: Exception) {
            Log.w("AudioFocusManager", "Failed to abandon audio focus: ${e.message}")
        }
    }
}
