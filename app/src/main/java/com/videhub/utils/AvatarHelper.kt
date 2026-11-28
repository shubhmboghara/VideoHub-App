package com.videhub.utils

import com.videhub.extractor.ExtractorHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.schabi.newpipe.extractor.Image
import java.util.concurrent.ConcurrentHashMap

object AvatarHelper {

    private const val MAX_CACHE_SIZE = 500
    private val avatarCache = ConcurrentHashMap<String, String>()
    private val failedAvatarKeys = ConcurrentHashMap<String, Boolean>()
    private val inFlightRequests = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val resolveSemaphore = Semaphore(4)

    private fun putCachedAvatar(key: String, url: String) {
        if (avatarCache.size >= MAX_CACHE_SIZE) {
            avatarCache.clear()
        }
        avatarCache[key] = url
        failedAvatarKeys.remove(key)
    }

    private fun markAvatarFailed(key: String) {
        if (failedAvatarKeys.size >= MAX_CACHE_SIZE) {
            failedAvatarKeys.clear()
        }
        failedAvatarKeys[key] = true
    }

    /**
     * Checks if the given image URL is a video thumbnail rather than a channel avatar (DP).
     * YouTube video thumbnails typically match ytimg.com/vi/ or standard default thumbnail filenames.
     */
    fun isVideoThumbnail(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        return lower.contains("/vi/") ||
               lower.contains("hqdefault") ||
               lower.contains("mqdefault") ||
               lower.contains("sddefault") ||
               lower.contains("maxresdefault") ||
               lower.contains("hq720") ||
               lower.contains("default.jpg") ||
               lower.contains("vi_webp")
    }

    /**
     * Normalizes an avatar URL (fixing protocol-relative "//..." URLs) and rejects video thumbnails.
     */
    fun normalizeAvatarUrl(url: String?): String? {
        val trimmed = url?.trim() ?: return null
        if (trimmed.isBlank() || trimmed.equals("none", ignoreCase = true)) return null
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        return normalized.takeIf { !isVideoThumbnail(it) }
    }

    /**
     * Extracts the best valid channel avatar URL from a list of Image objects,
     * ignoring any items that point to video thumbnails.
     */
    fun getBestAvatarUrl(images: List<Image>?): String? {
        if (images.isNullOrEmpty()) return null
        val valid = images.mapNotNull { img ->
            val normalized = normalizeAvatarUrl(img.url) ?: return@mapNotNull null
            img.height to normalized
        }
        return valid.maxByOrNull { it.first }?.second ?: valid.firstOrNull()?.second
    }

    private fun normalizeChannelKey(channelIdOrUrl: String): String {
        val trimmed = channelIdOrUrl.trim()
        return when {
            trimmed.startsWith("http") -> trimmed
            trimmed.startsWith("@") -> "https://www.youtube.com/$trimmed"
            else -> "https://www.youtube.com/channel/$trimmed"
        }
    }

    /**
     * Stores a known valid channel avatar URL in the in-memory cache.
     */
    fun cacheAvatar(channelIdOrUrl: String?, avatarUrl: String?) {
        if (channelIdOrUrl.isNullOrBlank()) return
        val normalizedAvatar = normalizeAvatarUrl(avatarUrl) ?: return
        val key = normalizeChannelKey(channelIdOrUrl)
        putCachedAvatar(key, normalizedAvatar)
    }

    /**
     * Synchronously returns a previously resolved channel avatar URL from in-memory cache, if present.
     */
    fun peekCachedAvatar(channelIdOrUrl: String?): String? {
        if (channelIdOrUrl.isNullOrBlank()) return null
        val key = normalizeChannelKey(channelIdOrUrl)
        return avatarCache[key]?.takeIf { it.isNotBlank() && !isVideoThumbnail(it) }
    }

    /**
     * Returns true if resolution for this channel previously completed with no avatar available.
     */
    fun isKnownUnavailable(channelIdOrUrl: String?): Boolean {
        if (channelIdOrUrl.isNullOrBlank()) return false
        val key = normalizeChannelKey(channelIdOrUrl)
        return failedAvatarKeys.containsKey(key) && !avatarCache.containsKey(key)
    }

    /**
     * Resolves and caches the channel avatar with in-flight deduplication and concurrency limiting.
     */
    suspend fun resolveRealChannelAvatarCached(channelIdOrUrl: String): String? {
        if (channelIdOrUrl.isBlank()) return null
        val key = normalizeChannelKey(channelIdOrUrl)

        avatarCache[key]?.let { cached ->
            if (cached.isNotBlank() && !isVideoThumbnail(cached)) return cached
        }
        if (failedAvatarKeys.containsKey(key)) return null

        val existing = inFlightRequests[key]
        if (existing != null) {
            return existing.await()
        }

        val deferred = CompletableDeferred<String?>()
        val raced = inFlightRequests.putIfAbsent(key, deferred)
        if (raced != null) {
            return raced.await()
        }

        return try {
            val resolved = resolveSemaphore.withPermit {
                val info = ExtractorHelper.getChannelInfo(key)
                getBestAvatarUrl(info.avatars)?.takeIf { it.isNotBlank() && !isVideoThumbnail(it) }
            }
            if (resolved != null) {
                putCachedAvatar(key, resolved)
            } else {
                markAvatarFailed(key)
            }
            deferred.complete(resolved)
            resolved
        } catch (e: kotlinx.coroutines.CancellationException) {
            deferred.cancel(e)
            throw e
        } catch (_: Exception) {
            markAvatarFailed(key)
            deferred.complete(null)
            null
        } finally {
            inFlightRequests.remove(key, deferred)
        }
    }

    /**
     * Resolves the actual channel avatar directly from YouTube via ChannelInfo,
     * guaranteeing that the DP is a true channel avatar and not a video thumbnail.
     */
    suspend fun resolveRealChannelAvatar(channelIdOrUrl: String): String? {
        return resolveRealChannelAvatarCached(channelIdOrUrl)
    }
}

