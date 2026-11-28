package com.videhub.service

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

class PlaybackService : MediaSessionService() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var playerListener: Player.Listener? = null

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoHub:PlaybackWakeLock")

        val session = MediaSessionManager.getOrCreateSession(this)
        val player = session.player

        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    if (wakeLock?.isHeld == false) {
                        try {
                            wakeLock?.acquire(24 * 60 * 60 * 1000L)
                        } catch (e: Exception) {
                            android.util.Log.e("PlaybackService", "Error acquiring WakeLock", e)
                        }
                    }
                } else {
                    if (wakeLock?.isHeld == true) {
                        try {
                            wakeLock?.release()
                        } catch (e: Exception) {
                            android.util.Log.e("PlaybackService", "Error releasing WakeLock", e)
                        }
                    }
                }
            }
        }
        playerListener = listener
        player.addListener(listener)

        if (player.isPlaying && wakeLock?.isHeld == false) {
            try {
                wakeLock?.acquire(24 * 60 * 60 * 1000L)
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "Initial WakeLock acquire failed: ${e.message}")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return MediaSessionManager.getOrCreateSession(this)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val session = MediaSessionManager.peekSession()
        val player = session?.player

        // Save current playback state so that whenever user returns, everything is remembered
        MediaSessionManager.saveCurrentPlaybackSnapshot(applicationContext)

        // Only stop if playback is truly ended or empty (no media item loaded)
        if (player == null || (player.playbackState == Player.STATE_IDLE && player.mediaItemCount == 0) || player.playbackState == Player.STATE_ENDED) {
            val exoPlayer = player as? androidx.media3.exoplayer.ExoPlayer
            try {
                player?.stop()
                player?.clearMediaItems()
                exoPlayer?.setWakeMode(androidx.media3.common.C.WAKE_MODE_NONE)
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "Player cleanup in onTaskRemoved failed: ${e.message}")
            }
            if (wakeLock?.isHeld == true) {
                try {
                    wakeLock?.release()
                } catch (e: Exception) {
                    android.util.Log.w("PlaybackService", "WakeLock release in onTaskRemoved failed: ${e.message}")
                }
            }
            MediaSessionManager.release()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val session = MediaSessionManager.peekSession()
        val player = session?.player
        val listener = playerListener
        if (player != null && listener != null) {
            try {
                player.removeListener(listener)
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "Failed to remove player listener: ${e.message}")
            }
        }
        playerListener = null

        if (wakeLock?.isHeld == true) {
            try {
                wakeLock?.release()
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "WakeLock release in onDestroy failed: ${e.message}")
            }
        }
        wakeLock = null

        if (player != null) {
            val exoPlayer = player as? androidx.media3.exoplayer.ExoPlayer
            try {
                player.stop()
                exoPlayer?.setWakeMode(androidx.media3.common.C.WAKE_MODE_NONE)
            } catch (e: Exception) {
                android.util.Log.w("PlaybackService", "Player stop in onDestroy failed: ${e.message}")
            }
        }
        MediaSessionManager.release()
        super.onDestroy()
    }
}

