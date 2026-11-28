package com.videhub.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import androidx.media3.common.Player
import com.google.common.util.concurrent.ListenableFuture
import com.videhub.data.AppDatabase
import com.videhub.data.entity.ChannelEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem

class MainViewModel(private val savedStateHandle: SavedStateHandle) : ViewModel() {
    // ── MediaController State ──
    var mediaController = androidx.compose.runtime.mutableStateOf<MediaController?>(null)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val playerListeners = mutableListOf<Player.Listener>()

    fun getOrCreateMediaController(context: android.content.Context, onReady: ((MediaController) -> Unit)? = null) {
        val existingController = mediaController.value
        if (controllerFuture != null && existingController != null) {
            onReady?.invoke(existingController)
            return
        }
        if (controllerFuture == null) {
            val appCtx = context.applicationContext
            val sessionToken = androidx.media3.session.SessionToken(
                appCtx,
                android.content.ComponentName(appCtx, com.videhub.service.PlaybackService::class.java)
            )
            val future = MediaController.Builder(appCtx, sessionToken).buildAsync()
            controllerFuture = future

            future.addListener({
                if (future.isCancelled) return@addListener
                try {
                    val controller = future.get()
                    mediaController.value = controller
                    playerListeners.forEach { controller.addListener(it) }
                    onReady?.invoke(controller)
                } catch (e: Exception) {
                    android.util.Log.e("MainViewModel", "Failed to connect MediaController: ${e.message}", e)
                    controllerFuture = null
                }
            }, androidx.core.content.ContextCompat.getMainExecutor(appCtx))
        }
    }

    fun addPlayerListener(listener: Player.Listener) {
        playerListeners.add(listener)
        mediaController.value?.addListener(listener)
    }

    fun removePlayerListener(listener: Player.Listener) {
        playerListeners.remove(listener)
        mediaController.value?.removeListener(listener)
    }

    override fun onCleared() {
        super.onCleared()
        // Explicitly remove all MediaController.Listener references to prevent ghost callbacks
        val currentController = mediaController.value
        if (currentController != null) {
            playerListeners.forEach { listener ->
                currentController.removeListener(listener)
            }
            playerListeners.clear()
            currentController.release()
        }
        
        controllerFuture?.let { future ->
            MediaController.releaseFuture(future)
        }
        controllerFuture = null
        mediaController.value = null
    }
    
    // Home screen cache per tab
    val homeVideosCacheMap = androidx.compose.runtime.mutableStateMapOf<Int, List<Any>>()
    var homeRecommendedPlaylistsCache: List<com.videhub.recommendation.RecommendedPlaylistInfo>? = null
    val homePagingSourceMap = mutableMapOf<Int, com.videhub.extractor.ListExtractorPagingSource?>()
    val homeScrollStateMap = mutableMapOf<Int, Pair<Int, Int>>()
    
    var homeSelectedTabCache: Int
        get() = savedStateHandle.get<Int>("home_tab") ?: 0
        set(value) { savedStateHandle.set("home_tab", value) }

    var homeScrollIndexCache: Int
        get() = savedStateHandle.get<Int>("home_scroll_index") ?: 0
        set(value) { savedStateHandle.set("home_scroll_index", value) }

    var homeScrollOffsetCache: Int
        get() = savedStateHandle.get<Int>("home_scroll_offset") ?: 0
        set(value) { savedStateHandle.set("home_scroll_offset", value) }

    // Explore screen cache
    var exploreQueryCache: String
        get() = savedStateHandle.get<String>("explore_query") ?: ""
        set(value) { savedStateHandle.set("explore_query", value) }
        
    var exploreVideosCache: List<Any>? = null
    var explorePagingSourceCache: com.videhub.extractor.ListExtractorPagingSource? = null
    
    var exploreScrollIndexCache: Int
        get() = savedStateHandle.get<Int>("explore_scroll_index") ?: 0
        set(value) { savedStateHandle.set("explore_scroll_index", value) }
        
    var exploreScrollOffsetCache: Int
        get() = savedStateHandle.get<Int>("explore_scroll_offset") ?: 0
        set(value) { savedStateHandle.set("explore_scroll_offset", value) }


    // Subscriptions screen cache
    var subscriptionsSelectedChannelCache: String?
        get() = savedStateHandle.get<String>("sub_channel")
        set(value) { savedStateHandle.set("sub_channel", value) }
        
    val subscriptionsVideosCacheMap = androidx.compose.runtime.mutableStateMapOf<String, List<Any>>()
    val subscriptionsPagingSourceMap = mutableMapOf<String, com.videhub.extractor.ListExtractorPagingSource?>()
    val subscriptionsScrollStateMap = mutableMapOf<String, Pair<Int, Int>>()
    
    // Subscriptions Channels cache & reactive StateFlow for instant zero-flash UI across all screens
    var subscribedChannelsCache: List<com.videhub.data.entity.ChannelEntity> = emptyList()
    var isInitialSubLoadingCache: Boolean = true

    private val _subscribedChannelsFlow = MutableStateFlow<List<ChannelEntity>>(emptyList())
    val subscribedChannelsFlow: StateFlow<List<ChannelEntity>> = _subscribedChannelsFlow.asStateFlow()

    private val _subscriptionsLoadedFlow = MutableStateFlow(false)
    val subscriptionsLoadedFlow: StateFlow<Boolean> = _subscriptionsLoadedFlow.asStateFlow()

    private var subscriptionsObserverJob: Job? = null

    fun ensureSubscriptionsLoaded(context: android.content.Context) {
        if (subscriptionsObserverJob != null) return
        val appCtx = context.applicationContext
        subscriptionsObserverJob = viewModelScope.launch {
            val db = AppDatabase.getDatabase(appCtx)
            db.channelDao().getAll().collect { list ->
                _subscribedChannelsFlow.value = list
                subscribedChannelsCache = list
                _subscriptionsLoadedFlow.value = true
                isInitialSubLoadingCache = false
            }
        }
    }

    private fun normalizeChannelKey(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var key = raw.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("www.")
            .removePrefix("m.")
            .trimEnd('/')
            .lowercase()
        if (key.startsWith("youtube.com/channel/")) {
            key = key.removePrefix("youtube.com/channel/")
        } else if (key.startsWith("youtube.com/@")) {
            key = key.removePrefix("youtube.com/")
        }
        return key
    }

    fun isChannelSubscribed(
        channelId: String?,
        channelName: String? = null,
        secondaryChannelId: String? = null
    ): Boolean {
        val list = _subscribedChannelsFlow.value.ifEmpty { subscribedChannelsCache }
        if (list.isEmpty()) return false
        val key1 = normalizeChannelKey(channelId)
        val key2 = normalizeChannelKey(secondaryChannelId)
        val trimmedName = channelName?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

        return list.any { ch ->
            val storedKey = normalizeChannelKey(ch.channelId)
            (key1.isNotEmpty() && (storedKey == key1 || ch.channelId == channelId)) ||
                (key2.isNotEmpty() && (storedKey == key2 || ch.channelId == secondaryChannelId)) ||
                (trimmedName != null && ch.name.trim().lowercase() == trimmedName)
        }
    }

    suspend fun toggleChannelSubscription(
        context: android.content.Context,
        channelId: String,
        channelName: String,
        avatarUrl: String?,
        currentlySubscribed: Boolean,
        secondaryChannelId: String? = null
    ): Boolean {
        val db = AppDatabase.getDatabase(context.applicationContext)
        return withContext(Dispatchers.IO) {
            if (currentlySubscribed) {
                val key1 = normalizeChannelKey(channelId)
                val key2 = normalizeChannelKey(secondaryChannelId)
                val trimmedName = channelName.trim().lowercase()
                val matches = db.channelDao().getAllOnce().filter { ch ->
                    val storedKey = normalizeChannelKey(ch.channelId)
                    (key1.isNotEmpty() && storedKey == key1) ||
                        (key2.isNotEmpty() && storedKey == key2) ||
                        (trimmedName.isNotBlank() && ch.name.trim().lowercase() == trimmedName)
                }
                if (matches.isEmpty()) {
                    db.channelDao().deleteById(channelId)
                } else {
                    matches.forEach { db.channelDao().deleteById(it.channelId) }
                }
                false
            } else {
                val candidateAvatar = avatarUrl?.takeIf { !com.videhub.utils.AvatarHelper.isVideoThumbnail(it) }
                val finalAvatar = candidateAvatar
                    ?: com.videhub.utils.AvatarHelper.resolveRealChannelAvatar(channelId)
                    ?: ""
                db.channelDao().insert(
                    ChannelEntity(
                        channelId = channelId,
                        name = channelName,
                        thumbnailUrl = finalAvatar
                    )
                )
                true
            }
        }
    }

    // Global state to check if we've already initialized
    var isAppInitialized = false

    // Channel screen cache
    var currentChannelId: String? = null
    var channelInfoCache: org.schabi.newpipe.extractor.channel.ChannelInfo? = null
    var channelAboutInfoCache: com.videhub.extractor.ChannelAboutInfo? = null
    var channelVideosCache: List<org.schabi.newpipe.extractor.stream.StreamInfoItem>? = null
    var channelPlaylistsCache: List<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>? = null
    var channelLiveStreamsCache: List<org.schabi.newpipe.extractor.stream.StreamInfoItem>? = null
    var channelPagingSourceCache: com.videhub.extractor.ListExtractorPagingSource? = null
    var channelScrollIndexCache: Int = 0
    var channelScrollOffsetCache: Int = 0

    // Player screen cache
    var currentPlayerUrl: String?
        get() = savedStateHandle.get<String>("current_player_url")
        set(value) { savedStateHandle.set("current_player_url", value) }

    var currentPlayerTitle: String?
        get() = savedStateHandle.get<String>("current_player_title")
        set(value) { savedStateHandle.set("current_player_title", value) }

    var currentPlayerThumbnailUrl: String?
        get() = savedStateHandle.get<String>("current_player_thumbnail")
        set(value) { savedStateHandle.set("current_player_thumbnail", value) }
        
    var playerStreamInfoCache: org.schabi.newpipe.extractor.stream.StreamInfo? = null
    var playerRelatedItemsCache: List<org.schabi.newpipe.extractor.InfoItem>? = null
    var playerScrollIndexCache: Int = 0
    var playerScrollOffsetCache: Int = 0
    // Library screen cache
    var libraryScrollCache: Int = 0
    
    // History of played videos this session to prevent autoplay loops
    val sessionPlayHistory = mutableSetOf<String>()
}
