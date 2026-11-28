package com.videhub.utils

import android.content.Context
import android.util.Log
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.videhub.service.MediaSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PrefetchManager {
    private const val TAG = "PrefetchManager"
    private const val MAX_PREFETCHED_URLS = 200

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val prefetchChannel = Channel<String>(capacity = 32)
    private val prefetchedUrls = ConcurrentHashMap.newKeySet<String>()
    private val isProcessing = AtomicBoolean(false)

    fun prefetch(context: Context, videoUrl: String) {
        if (videoUrl.isBlank()) return
        if (prefetchedUrls.size >= MAX_PREFETCHED_URLS) {
            prefetchedUrls.clear()
        }
        if (!prefetchedUrls.add(videoUrl)) return

        val appContext = context.applicationContext
        val sent = prefetchChannel.trySend(videoUrl)
        if (sent.isFailure) {
            prefetchedUrls.remove(videoUrl)
            return
        }

        if (isProcessing.compareAndSet(false, true)) {
            scope.launch {
                try {
                    for (url in prefetchChannel) {
                        processPrefetch(appContext, url)
                    }
                } finally {
                    isProcessing.set(false)
                }
            }
        }
    }

    private suspend fun processPrefetch(appContext: Context, videoUrl: String) {
        try {
            val streamInfo = com.videhub.extractor.ExtractorHelper.getStreamInfo(videoUrl, true)
            val audioUrl = streamInfo.audioStreams?.maxByOrNull { it.averageBitrate }?.content ?: return

            prefetchUrl(appContext, audioUrl)

            val videoStreamUrl = streamInfo.videoOnlyStreams?.maxByOrNull {
                it.getResolution()?.replace("p", "")?.toIntOrNull() ?: 0
            }?.content

            if (!videoStreamUrl.isNullOrBlank()) {
                prefetchUrl(appContext, videoStreamUrl)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Prefetch failed for $videoUrl: ${e.message}")
            prefetchedUrls.remove(videoUrl)
        }
    }

    private suspend fun prefetchUrl(appContext: Context, url: String) {
        if (url.isBlank()) return
        try {
            if (MediaSessionManager.simpleCache == null || MediaSessionManager.dataSourceFactory == null) {
                withContext(Dispatchers.Main) {
                    MediaSessionManager.getOrCreatePlayer(appContext)
                }
            }
            val cache = MediaSessionManager.simpleCache ?: return
            val dsf = MediaSessionManager.dataSourceFactory ?: return
            withContext(Dispatchers.IO) {
                val dataSpec = DataSpec.Builder().setUri(url).setLength(512 * 1024).build()
                val cacheWriter = CacheWriter(
                    CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(dsf).createDataSource(),
                    dataSpec,
                    null,
                    null
                )
                cacheWriter.cache()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Prefetch media cache failed: ${e.message}")
        }
    }
}
