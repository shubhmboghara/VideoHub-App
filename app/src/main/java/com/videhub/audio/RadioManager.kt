package com.videhub.audio

import android.util.Log
import com.videhub.PlayQueueItem
import com.videhub.QueueManager
import com.videhub.extractor.ExtractorHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap

object RadioManager {
    private const val TAG = "RadioManager"
    private const val MAX_PLAYED_URLS = 500

    private val _isRadioActive = MutableStateFlow(false)
    val isRadioActive = _isRadioActive.asStateFlow()

    private val _radioSeedTitle = MutableStateFlow<String?>(null)
    val radioSeedTitle = _radioSeedTitle.asStateFlow()

    private var radioJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val playedUrls = ConcurrentHashMap.newKeySet<String>()

    private fun recordPlayedUrl(url: String?) {
        if (url.isNullOrBlank()) return
        if (playedUrls.size >= MAX_PLAYED_URLS) {
            playedUrls.clear()
        }
        playedUrls.add(url)
    }

    /**
     * Starts an infinite radio mix based on a seed video / track.
     */
    fun startRadio(
        videoUrl: String,
        title: String,
        artist: String,
        thumbnailUrl: String,
        isAudioOnly: Boolean = true
    ) {
        radioJob?.cancel()
        _isRadioActive.value = true
        _radioSeedTitle.value = title
        playedUrls.clear()
        recordPlayedUrl(videoUrl)

        radioJob = scope.launch {
            try {
                // Fetch related videos from the stream
                val streamInfo = try {
                    ExtractorHelper.getStreamInfo(videoUrl, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "StreamInfo lookup for radio failed: ${e.message}")
                    null
                }

                val related = streamInfo?.relatedItems
                    ?.filterIsInstance<StreamInfoItem>()
                    ?: emptyList()

                val searchMix = try {
                    val query = if (artist.isNotBlank() && artist != "Unknown Artist") {
                        "$artist mix"
                    } else {
                        "$title audio mix"
                    }
                    ExtractorHelper.getMoreSearchItems(query)
                        .filterIsInstance<StreamInfoItem>()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Search mix lookup for radio failed: ${e.message}")
                    emptyList()
                }

                val combined = (related + searchMix)
                    .filter { !it.url.isNullOrBlank() }
                    .distinctBy { it.url }
                    .filter { it.url !in playedUrls }
                    .shuffled()

                withContext(Dispatchers.Main) {
                    if (!_isRadioActive.value) return@withContext
                    combined.take(15).forEach { item ->
                        val itemUrl = item.url ?: return@forEach
                        val thumb = item.thumbnails?.firstOrNull()?.url ?: ""
                        val qItem = PlayQueueItem(
                            url = itemUrl,
                            title = item.name ?: "Unknown",
                            uploaderName = item.uploaderName ?: "",
                            thumbnailUrl = thumb,
                            duration = item.duration
                        )
                        QueueManager.enqueue(qItem)
                        recordPlayedUrl(itemUrl)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error starting radio", e)
            }
        }
    }

    /**
     * Checks if queue is getting low and auto-fetches more matching tracks if radio is active.
     */
    fun checkAndRefillRadio(currentTrackUrl: String, title: String, artist: String) {
        if (!_isRadioActive.value) return
        val currentQueue = QueueManager.queue.value
        if (currentQueue.size > 3) return // Still plenty of tracks

        radioJob?.cancel()
        radioJob = scope.launch {
            try {
                val query = if (artist.isNotBlank() && artist != "Unknown Artist") {
                    "$artist tracks songs"
                } else {
                    "$title music"
                }

                val items = ExtractorHelper.getMoreSearchItems(query)
                    .filterIsInstance<StreamInfoItem>()
                    .filter { !it.url.isNullOrBlank() && it.url !in playedUrls }
                    .shuffled()

                withContext(Dispatchers.Main) {
                    if (!_isRadioActive.value) return@withContext
                    items.take(10).forEach { item ->
                        val itemUrl = item.url ?: return@forEach
                        val thumb = item.thumbnails?.firstOrNull()?.url ?: ""
                        val qItem = PlayQueueItem(
                            url = itemUrl,
                            title = item.name ?: "Unknown",
                            uploaderName = item.uploaderName ?: "",
                            thumbnailUrl = thumb,
                            duration = item.duration
                        )
                        QueueManager.enqueue(qItem)
                        recordPlayedUrl(itemUrl)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error refilling radio", e)
            }
        }
    }

    fun stopRadio() {
        radioJob?.cancel()
        _isRadioActive.value = false
        _radioSeedTitle.value = null
        playedUrls.clear()
    }
}
