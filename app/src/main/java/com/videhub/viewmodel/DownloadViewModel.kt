package com.videhub.viewmodel

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.videhub.extractor.ExtractorHelper
import com.videhub.service.DownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo

class DownloadViewModel : ViewModel() {

    companion object {
        val activeDownloadUrls = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        fun removeActiveDownload(url: String) {
            activeDownloadUrls.remove(url)
        }
    }

    fun cancelDownload(context: Context, notificationId: Int, videoId: String = "") {
        if (videoId.isNotBlank()) {
            com.videhub.utils.DownloadProgressTracker.markCancelledByUser(videoId)
            androidx.work.WorkManager.getInstance(context).cancelUniqueWork(
                com.videhub.service.DownloadWorker.getUniqueWorkName(videoId)
            )
        }
        com.videhub.service.DownloadService.cancelDownload(context, notificationId)
        com.videhub.utils.DownloadProgressTracker.removeDownload(notificationId)
    }

    fun prepareAndStartDownload(
        context: Context,
        videoUrl: String,
        title: String,
        thumbnailUrl: String,
        streamInfo: StreamInfo?,
        resolution: String?,
        bitrate: Int?,
        formatName: String?,
        isAudioOnly: Boolean
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val db = com.videhub.data.AppDatabase.getDatabase(context)
                val isAlreadyDownloaded = db.downloadedVideoDao().isVideoDownloaded(videoUrl)

                if (isAlreadyDownloaded) {
                    showToast(context, "Already downloaded")
                    return@launch
                }

                val downloadKey = videoUrl
                if (!activeDownloadUrls.add(downloadKey)) {
                    showToast(context, "Already downloading")
                    return@launch
                }

                try {
                    val fresh = ExtractorHelper.getStreamInfo(videoUrl) ?: streamInfo

                    val qual = if (!isAudioOnly) {
                        resolution ?: "Video"
                    } else {
                        if (bitrate != null && bitrate > 0) "${bitrate}kbps" else "Audio"
                    }

                    com.videhub.service.DownloadWorker.enqueueDownload(
                        context = context,
                        videoId = videoUrl,
                        title = title,
                        thumbnailUrl = thumbnailUrl,
                        channelName = streamInfo?.uploaderName ?: fresh?.uploaderName ?: "",
                        isAudioOnly = isAudioOnly,
                        quality = qual,
                        replace = true
                    )
                } finally {
                    activeDownloadUrls.remove(downloadKey)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(
                    context,
                    com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(
                        throwable = e,
                        fallback = "Could not prepare download. Please try again."
                    )
                )
            }
        }
    }
    
    private fun startService(context: Context, intent: Intent) {
        try {
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            android.util.Log.w("DownloadViewModel", "startForegroundService failed: ${e.message}", e)
        }
    }
    
    private suspend fun showToast(context: Context, message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}

