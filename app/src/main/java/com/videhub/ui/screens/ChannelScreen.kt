package com.videhub.ui.screens

import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.tooling.preview.Preview
import com.videhub.ui.theme.AppTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.videhub.ui.components.CompactPlaylistResultItem
import com.videhub.ui.components.PulsatingLiveBadge
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.border
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.videhub.data.AppDatabase
import com.videhub.data.entity.ChannelEntity
import com.videhub.ui.components.AnimatedSubscribeButton
import com.videhub.extractor.ExtractorHelper
import com.videhub.ui.components.VideoCard
import com.videhub.ui.components.VideoRowShimmer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

@Composable
fun ChannelInfoRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    isLink: Boolean = false
) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .then(
                if (isLink) {
                    Modifier.clickable {
                        if (!com.videhub.ui.components.isSafeExternalUrl(text)) {
                            Toast.makeText(context, "Unsupported link", Toast.LENGTH_SHORT).show()
                            return@clickable
                        }
                        try {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(text))
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "Cannot open link", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else Modifier
            )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isLink) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ChannelHeaderShimmer() {
    val brush = com.videhub.ui.components.shimmerBrush()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        // Banner (110dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .background(brush)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Avatar (72dp) on the left
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(brush)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .height(22.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(brush)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(100.dp)
                        .height(14.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(brush)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(140.dp)
                        .height(14.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(brush)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(38.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(brush)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChannelScreen(
    sharedViewModel: com.videhub.viewmodel.MainViewModel,
    channelId: String,
    onBack: () -> Unit,
    onVideoClick: (String, String, String) -> Unit,
    onPlaylistClick: (String) -> Unit = {},
    onAboutClick: () -> Unit,
    onSearchClick: () -> Unit = {}
) {
    var showChannelMenu by remember { mutableStateOf(false) }
    // Determine if we should load from cache
    val isSameChannel = sharedViewModel.currentChannelId == channelId
    var channelInfo by remember(channelId) { mutableStateOf<ChannelInfo?>(if (isSameChannel) sharedViewModel.channelInfoCache else null) }
    var channelAboutInfo by remember(channelId) { mutableStateOf<com.videhub.extractor.ChannelAboutInfo?>(if (isSameChannel) sharedViewModel.channelAboutInfoCache else null) }
    var channelVideos by remember(channelId) { mutableStateOf<List<StreamInfoItem>>(if (isSameChannel) sharedViewModel.channelVideosCache ?: emptyList() else emptyList()) }
    var channelPlaylists by remember(channelId) { mutableStateOf<List<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>>(if (isSameChannel) sharedViewModel.channelPlaylistsCache ?: emptyList() else emptyList()) }
    var channelLiveStreams by remember(channelId) { mutableStateOf<List<StreamInfoItem>>(if (isSameChannel) sharedViewModel.channelLiveStreamsCache ?: emptyList() else emptyList()) }
    var selectedTab by remember(channelId) { mutableIntStateOf(0) } // 0: Home, 1: Videos, 2: Live, 3: Playlists
    var hasVideosLoaded by remember(channelId) { mutableStateOf(isSameChannel && sharedViewModel.channelVideosCache != null) }
    var hasLiveLoaded by remember(channelId) { mutableStateOf(isSameChannel && sharedViewModel.channelLiveStreamsCache != null) }
    var hasPlaylistsLoaded by remember(channelId) { mutableStateOf(isSameChannel && sharedViewModel.channelPlaylistsCache != null) }
    var isPlaylistsLoading by remember(channelId) { mutableStateOf(false) }
    var playlistsError by remember(channelId) { mutableStateOf<String?>(null) }
    var isLiveLoading by remember(channelId) { mutableStateOf(!hasLiveLoaded) }
    var liveError by remember(channelId) { mutableStateOf<String?>(null) }
    var isHeaderLoading by remember(channelId) { mutableStateOf(channelInfo == null) }
    var headerError by remember(channelId) { mutableStateOf<String?>(null) }
    var isVideoListLoading by remember(channelId) { mutableStateOf(!hasVideosLoaded) }
    var videoListError by remember(channelId) { mutableStateOf<String?>(null) }
    
    val context = LocalContext.current
    val db = remember { AppDatabase.getDatabase(context) }
    val scope = rememberCoroutineScope()
    val isOnline by remember { com.videhub.utils.NetworkUtils.getNetworkStatusFlow(context) }
        .collectAsStateWithLifecycle(initialValue = com.videhub.utils.NetworkUtils.isNetworkAvailable(context))

    LaunchedEffect(Unit) {
        sharedViewModel.ensureSubscriptionsLoaded(context)
    }
    val subscribedChannels by sharedViewModel.subscribedChannelsFlow.collectAsStateWithLifecycle()
    val actualChannelUrl = remember(channelId) {
        when {
            channelId.startsWith("http") -> channelId
            channelId.startsWith("@") -> "https://www.youtube.com/$channelId"
            else -> "https://www.youtube.com/channel/$channelId"
        }
    }
    val isSubscribed = remember(subscribedChannels, channelInfo, channelId, actualChannelUrl) {
        sharedViewModel.isChannelSubscribed(
            channelId = channelInfo?.url ?: actualChannelUrl,
            channelName = channelInfo?.name,
            secondaryChannelId = channelId
        )
    }
    var playlistDialogVideo by remember { mutableStateOf<StreamInfoItem?>(null) }
    var selectedPlaylistForMenu by remember { mutableStateOf<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem?>(null) }
    var pagingSource by remember(channelId) { mutableStateOf<com.videhub.extractor.ListExtractorPagingSource?>(if (isSameChannel) sharedViewModel.channelPagingSourceCache else null) }
    var isPaginating by remember { mutableStateOf(false) }
    var headerRetryTrigger by remember(channelId) { mutableIntStateOf(0) }
    var videoRetryTrigger by remember(channelId) { mutableIntStateOf(0) }
    var playlistRetryTrigger by remember(channelId) { mutableIntStateOf(0) }
    var liveRetryTrigger by remember(channelId) { mutableIntStateOf(0) }
    var isRefreshing by remember(channelId) { mutableStateOf(false) }
    
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = if (isSameChannel) sharedViewModel.channelScrollIndexCache else 0,
        initialFirstVisibleItemScrollOffset = if (isSameChannel) sharedViewModel.channelScrollOffsetCache else 0
    )

    val currentChannelInfo by rememberUpdatedState(channelInfo)
    val currentChannelAboutInfo by rememberUpdatedState(channelAboutInfo)
    val currentChannelVideos by rememberUpdatedState(channelVideos)
    val currentChannelPlaylists by rememberUpdatedState(channelPlaylists)
    val currentChannelLiveStreams by rememberUpdatedState(channelLiveStreams)
    val currentPagingSource by rememberUpdatedState(pagingSource)
    val currentHasVideosLoaded by rememberUpdatedState(hasVideosLoaded)
    val currentHasPlaylistsLoaded by rememberUpdatedState(hasPlaylistsLoaded)
    val currentHasLiveLoaded by rememberUpdatedState(hasLiveLoaded)

    DisposableEffect(channelId) {
        onDispose {
            sharedViewModel.currentChannelId = channelId
            sharedViewModel.channelInfoCache = currentChannelInfo
            sharedViewModel.channelAboutInfoCache = currentChannelAboutInfo
            sharedViewModel.channelVideosCache = if (currentHasVideosLoaded) currentChannelVideos else null
            sharedViewModel.channelPlaylistsCache = if (currentHasPlaylistsLoaded) currentChannelPlaylists else null
            sharedViewModel.channelLiveStreamsCache = if (currentHasLiveLoaded) currentChannelLiveStreams else null
            sharedViewModel.channelPagingSourceCache = currentPagingSource
            sharedViewModel.channelScrollIndexCache = listState.firstVisibleItemIndex
            sharedViewModel.channelScrollOffsetCache = listState.firstVisibleItemScrollOffset
        }
    }

    fun refresh() {
        if (isRefreshing || isHeaderLoading || isVideoListLoading || isPlaylistsLoading || isLiveLoading || isPaginating) return
        // "new render" - clear cache and show shimmer
        channelVideos = emptyList()
        channelPlaylists = emptyList()
        channelLiveStreams = emptyList()
        channelInfo = null
        channelAboutInfo = null
        hasVideosLoaded = false
        hasLiveLoaded = false
        hasPlaylistsLoaded = false
        sharedViewModel.channelVideosCache = null
        sharedViewModel.channelPlaylistsCache = null
        sharedViewModel.channelLiveStreamsCache = null
        sharedViewModel.channelInfoCache = null
        sharedViewModel.channelAboutInfoCache = null
        isHeaderLoading = true
        isVideoListLoading = true
        isLiveLoading = true
        isPlaylistsLoading = (selectedTab == 3)
        isRefreshing = true
        headerRetryTrigger++
        videoRetryTrigger++
        playlistRetryTrigger++
        liveRetryTrigger++
    }

    var verifiedActiveLiveStream by remember {
        mutableStateOf<StreamInfoItem?>(
            if (isSameChannel) {
                (sharedViewModel.channelLiveStreamsCache ?: emptyList())
                    .filter { com.videhub.utils.ChannelLiveStatusManager.isStreamCurrentlyLive(it) }
                    .maxByOrNull { it.viewCount }
            } else null
        )
    }
    var hasVerifiedLiveStatus by remember { mutableStateOf(false) }

    LaunchedEffect(isOnline) {
        if (isOnline && channelInfo == null && headerError != null && !isHeaderLoading) {
            headerError = null
            videoListError = null
            liveError = null
            playlistsError = null
            isHeaderLoading = true
            isVideoListLoading = true
            isLiveLoading = true
            headerRetryTrigger++
            videoRetryTrigger++
            liveRetryTrigger++
        }
    }

    LaunchedEffect(channelId, headerRetryTrigger) {
        val actualUrl = when {
            channelId.startsWith("http") -> channelId
            channelId.startsWith("@") -> "https://www.youtube.com/$channelId"
            else -> "https://www.youtube.com/channel/$channelId"
        }
        val existingInfo = channelInfo
        if (isSameChannel && existingInfo != null && !isRefreshing) {
            isHeaderLoading = false
            // Always re-verify in background whether any live stream has ended
            launch(Dispatchers.IO) {
                try {
                    val freshLiveStreams = ExtractorHelper.getChannelLiveStreams(existingInfo.url.ifBlank { actualUrl })
                    val activeVerified = com.videhub.utils.ChannelLiveStatusManager.verifyAndSetChannelLiveStreams(
                        channelUrl = actualUrl,
                        secondaryChannelUrl = existingInfo.url,
                        channelName = existingInfo.name,
                        streams = freshLiveStreams
                    )
                    if (activeVerified == null) {
                        com.videhub.utils.ChannelLiveStatusManager.unregisterLiveStream(
                            channelUrl = channelId,
                            channelName = existingInfo.name,
                            secondaryChannelUrl = existingInfo.url
                        )
                    }
                    withContext(Dispatchers.Main) {
                        channelLiveStreams = freshLiveStreams
                        sharedViewModel.channelLiveStreamsCache = freshLiveStreams
                        verifiedActiveLiveStream = activeVerified
                        hasVerifiedLiveStatus = true
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {}
            }
            return@LaunchedEffect
        }
        if (!isRefreshing) isHeaderLoading = true
        headerError = null
        try {
            val (info, aboutInfo, liveStreams) = kotlinx.coroutines.coroutineScope {
                val infoDeferred = async(Dispatchers.IO) { ExtractorHelper.getChannelInfo(actualUrl) }
                val aboutDeferred = async(Dispatchers.IO) {
                    try {
                        ExtractorHelper.getChannelAboutInfo(actualUrl)
                    } catch (_: Exception) {
                        com.videhub.extractor.ChannelAboutInfo()
                    }
                }
                val liveDeferred = async(Dispatchers.IO) {
                    try {
                        ExtractorHelper.getChannelLiveStreams(actualUrl)
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                Triple(infoDeferred.await(), aboutDeferred.await(), liveDeferred.await())
            }
            val activeVerified = withContext(Dispatchers.IO) {
                try {
                    val verified = com.videhub.utils.ChannelLiveStatusManager.verifyAndSetChannelLiveStreams(
                        channelUrl = actualUrl,
                        secondaryChannelUrl = info.url,
                        channelName = info.name,
                        streams = liveStreams
                    )
                    if (verified == null) {
                        com.videhub.utils.ChannelLiveStatusManager.unregisterLiveStream(
                            channelUrl = channelId,
                            channelName = info.name,
                            secondaryChannelUrl = info.url
                        )
                    }
                    verified
                } catch (_: Exception) {
                    null
                }
            }
            channelInfo = info
            channelAboutInfo = aboutInfo
            channelLiveStreams = liveStreams
            verifiedActiveLiveStream = activeVerified
            hasVerifiedLiveStatus = true
            hasLiveLoaded = true
            isLiveLoading = false

            sharedViewModel.currentChannelId = channelId
            sharedViewModel.channelInfoCache = info
            sharedViewModel.channelAboutInfoCache = aboutInfo
            sharedViewModel.channelLiveStreamsCache = liveStreams
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val friendlyMsg = com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(
                throwable = e,
                fallback = "Could not load channel. Please try again."
            )
            headerError = friendlyMsg
            videoListError = friendlyMsg
            liveError = friendlyMsg
            playlistsError = friendlyMsg
            isVideoListLoading = false
            isLiveLoading = false
            isPlaylistsLoading = false
        } finally {
            isHeaderLoading = false
            if (headerError != null) {
                isLiveLoading = false
            }
            if (isRefreshing && headerError != null) {
                isRefreshing = false
            }
        }
    }

    var initialVideoLoadDone by remember(channelId) { mutableStateOf(false) }

    LaunchedEffect(channelInfo, videoRetryTrigger) {
        if (channelInfo == null) return@LaunchedEffect
        
        if (isSameChannel && !initialVideoLoadDone && hasVideosLoaded && !isRefreshing) {
            isVideoListLoading = false
            initialVideoLoadDone = true
            return@LaunchedEffect
        }
        initialVideoLoadDone = true
        
        val infoSnapshot = channelInfo ?: return@LaunchedEffect
        isVideoListLoading = true
        videoListError = null
        try {
            val videos = withContext(Dispatchers.IO) {
                val source = ExtractorHelper.getChannelPagingSource(infoSnapshot)
                pagingSource = source
                val raw = source?.loadInitial()?.filterIsInstance<StreamInfoItem>() ?: emptyList()
                com.videhub.utils.ChannelLiveStatusManager.filterPlayableVideos(raw)
            }
            channelVideos = videos
            sharedViewModel.channelVideosCache = videos
            hasVideosLoaded = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            videoListError = com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(
                throwable = e,
                fallback = "Could not load videos. Please try again."
            )
        } finally {
            isVideoListLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(channelInfo, liveRetryTrigger) {
        val infoSnapshot = channelInfo
        if (infoSnapshot != null) {
            if ((hasLiveLoaded || channelLiveStreams.isNotEmpty()) && !isRefreshing) {
                hasLiveLoaded = true
                isLiveLoading = false
                return@LaunchedEffect
            }
            isLiveLoading = true
            liveError = null
            try {
                val streams = withContext(Dispatchers.IO) {
                    ExtractorHelper.getChannelLiveStreams(infoSnapshot.url)
                }
                val activeVerified = withContext(Dispatchers.IO) {
                    com.videhub.utils.ChannelLiveStatusManager.verifyAndSetChannelLiveStreams(
                        channelUrl = channelId,
                        secondaryChannelUrl = infoSnapshot.url,
                        channelName = infoSnapshot.name,
                        streams = streams
                    )
                }
                channelLiveStreams = streams
                verifiedActiveLiveStream = activeVerified
                hasVerifiedLiveStatus = true
                hasLiveLoaded = true
                sharedViewModel.channelLiveStreamsCache = streams
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                liveError = com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(
                    throwable = e,
                    fallback = "Could not load live streams. Please try again."
                )
            } finally {
                isLiveLoading = false
            }
        }
    }

    LaunchedEffect(selectedTab, channelInfo, playlistRetryTrigger) {
        val infoSnapshot = channelInfo
        if (selectedTab == 3 && infoSnapshot != null) {
            if ((hasPlaylistsLoaded || channelPlaylists.isNotEmpty()) && !isRefreshing) {
                hasPlaylistsLoaded = true
                isPlaylistsLoading = false
                return@LaunchedEffect
            }
            isPlaylistsLoading = true
            playlistsError = null
            try {
                val lists = withContext(Dispatchers.IO) {
                    ExtractorHelper.getChannelPlaylists(infoSnapshot.url)
                }
                channelPlaylists = lists
                sharedViewModel.channelPlaylistsCache = lists
                hasPlaylistsLoaded = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                playlistsError = com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(
                    throwable = e,
                    fallback = "Could not load playlists. Please try again."
                )
            } finally {
                isPlaylistsLoading = false
            }
        }
    }

    fun loadNextPage() {
        if (isPaginating || pagingSource?.hasMore != true) return
        scope.launch {
            isPaginating = true
            try {
                val items = pagingSource?.loadNextPage()?.filterIsInstance<StreamInfoItem>() ?: emptyList()
                val playableItems = com.videhub.utils.ChannelLiveStatusManager.filterPlayableVideos(items)
                channelVideos = channelVideos + playableItems
                sharedViewModel.channelVideosCache = channelVideos
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ChannelScreen", "Pagination failed: ${e.message}")
            }
            isPaginating = false
        }
    }

    val liveKeys by com.videhub.utils.ChannelLiveStatusManager.liveChannelKeys.collectAsStateWithLifecycle()
    val topLiveStream = verifiedActiveLiveStream

    val endedLiveUrls = remember(channelLiveStreams, topLiveStream) {
        channelLiveStreams.mapNotNull { it.url }
            .filter { it != topLiveStream?.url }
            .toSet()
    }
    val regularHomeVideos = remember(channelVideos, endedLiveUrls, topLiveStream) {
        channelVideos.filterNot { item ->
            com.videhub.utils.ChannelLiveStatusManager.isEndedOrPastLiveStream(item) ||
            com.videhub.utils.ChannelLiveStatusManager.isScheduledOrUpcomingVideo(item) ||
            (item.url != null && item.url in endedLiveUrls) ||
            (topLiveStream != null && item.url == topLiveStream.url)
        }
    }

    val showTopBarTitle by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showTopBarTitle,
                        enter = androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.fadeOut()
                    ) {
                        Text(
                            text = channelInfo?.name ?: "Channel",
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = onSearchClick,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Search")
                    }
                    Box {
                        IconButton(
                            onClick = { showChannelMenu = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showChannelMenu,
                            onDismissRequest = { showChannelMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = {
                                    Icon(
                                        painter = androidx.compose.ui.res.painterResource(id = com.videhub.R.drawable.ic_share_youtube),
                                        contentDescription = "Share channel",
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                onClick = {
                                    showChannelMenu = false
                                    val shareUrl = channelInfo?.url?.ifBlank { null }
                                        ?: when {
                                            channelId.startsWith("http") -> channelId
                                            channelId.startsWith("@") -> "https://www.youtube.com/$channelId"
                                            else -> "https://www.youtube.com/channel/$channelId"
                                        }
                                    val sendIntent = android.content.Intent().apply {
                                        action = android.content.Intent.ACTION_SEND
                                        putExtra(android.content.Intent.EXTRA_TEXT, shareUrl)
                                        type = "text/plain"
                                    }
                                    val shareIntent = android.content.Intent.createChooser(sendIntent, "Share channel")
                                    try {
                                        context.startActivity(shareIntent)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "No app available to share", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("About") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Info,
                                        contentDescription = "About channel"
                                    )
                                },
                                onClick = {
                                    showChannelMenu = false
                                    sharedViewModel.currentChannelId = channelId
                                    sharedViewModel.channelInfoCache = channelInfo
                                    sharedViewModel.channelAboutInfoCache = channelAboutInfo
                                    onAboutClick()
                                }
                            )
                        }
                    }
                },
                windowInsets = WindowInsets(0.dp)
            )
        }
    ) { paddingValues ->
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { refresh() },
            modifier = Modifier.fillMaxSize().padding(paddingValues)
        ) {
            androidx.compose.animation.AnimatedContent(
                targetState = Triple(isHeaderLoading, isVideoListLoading, headerError != null),
                transitionSpec = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)).togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)))
                },
                label = "ChannelScreenTransition"
            ) { (headerLoading, videoLoading, hasHeaderError) ->
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                // Collapsing Header Item: Banner, Avatar, Name, Subscriber count, Subscribe button, Description
                item(key = "channel_collapsing_header") {
                    if (headerLoading) {
                        ChannelHeaderShimmer()
                    } else if (hasHeaderError) {
                        com.videhub.ui.components.NetworkErrorState(
                            errorMessage = headerError,
                            isOffline = !isOnline,
                            onRetry = {
                                headerError = null
                                videoListError = null
                                liveError = null
                                playlistsError = null
                                isHeaderLoading = true
                                isVideoListLoading = true
                                isLiveLoading = true
                                headerRetryTrigger++
                                videoRetryTrigger++
                                liveRetryTrigger++
                            },
                            modifier = Modifier.fillParentMaxSize()
                        )
                    } else {
                        val info = channelInfo
                        if (info != null) {
                        val bannerUrl = try { info.banners.firstOrNull()?.url } catch (e: Exception) { null }
                        val avatarUrl = try { com.videhub.utils.AvatarHelper.getBestAvatarUrl(info.avatars) } catch (e: Exception) { null }
                        val subText = com.videhub.utils.FormatHelper.formatSubscriberCount(info.subscriberCount)
                        val streamCount = try {
                            info.javaClass.getMethod("getStreamCount").invoke(info) as? Long
                        } catch (e: Exception) { null }
                        val statsText = if (streamCount != null && streamCount > 0) {
                            val formattedVideos = "${com.videhub.utils.FormatHelper.formatCount(streamCount)} videos"
                            "$subText • $formattedVideos"
                        } else {
                            subText
                        }

                        val handle = remember(info) {
                            if (info.url.contains("@")) {
                                info.url.substringAfter("@", "").substringBefore("/").ifBlank { null }
                            } else null
                        }

                        val descriptionSummary = remember(info.description) {
                            val raw = info.description ?: ""
                            val clean = raw.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: ""
                            if (clean.length > 40) clean.take(37) + "..." else clean
                        }

                        val isChannelCurrentlyLive = remember(hasVerifiedLiveStatus, topLiveStream, liveKeys, channelId, info.name) {
                            if (hasVerifiedLiveStatus) {
                                topLiveStream != null
                            } else {
                                topLiveStream != null || com.videhub.utils.ChannelLiveStatusManager.isChannelLive(channelId, info.name)
                            }
                        }

                        ChannelHeaderSection(
                            bannerUrl = bannerUrl,
                            avatarUrl = avatarUrl,
                            name = info.name,
                            handle = handle,
                            isVerified = info.isVerified,
                            statsText = statsText,
                            descriptionSummary = descriptionSummary,
                            isSubscribed = isSubscribed,
                            hasLiveStream = isChannelCurrentlyLive,
                            channelUrl = info.url.ifBlank { actualChannelUrl },
                            onAvatarClick = {
                                topLiveStream?.let { liveItem ->
                                    val liveUrl = liveItem.url ?: ""
                                    val liveTitle = liveItem.name ?: info.name
                                    val liveThumb = liveItem.thumbnails?.firstOrNull()?.url ?: avatarUrl ?: ""
                                    if (liveUrl.isNotBlank()) {
                                        onVideoClick(liveUrl, liveTitle, liveThumb)
                                    }
                                }
                            },
                            onSubscribeClick = {
                                scope.launch {
                                    val avatar = com.videhub.utils.AvatarHelper.getBestAvatarUrl(info.avatars) ?: ""
                                    val nowSubscribed = sharedViewModel.toggleChannelSubscription(
                                        context = context,
                                        channelId = info.url.ifBlank { actualChannelUrl },
                                        channelName = info.name,
                                        avatarUrl = avatar,
                                        currentlySubscribed = isSubscribed,
                                        secondaryChannelId = actualChannelUrl
                                    )
                                    Toast.makeText(
                                        context,
                                        if (nowSubscribed) "Subscribed" else "Unsubscribed",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onAboutClick = {
                                sharedViewModel.currentChannelId = channelId
                                sharedViewModel.channelInfoCache = channelInfo
                                sharedViewModel.channelAboutInfoCache = channelAboutInfo
                                onAboutClick()
                            }
                        )
                        }
                    }
                }

                // Sticky tabs: Pin Home, Videos, Live, Playlists tabs under the top bar while scrolling
                if (!hasHeaderError) {
                    stickyHeader {
                        ChannelTabsSection(
                            selectedTab = selectedTab,
                            onTabSelected = { selectedTab = it }
                        )
                    }
                }

                // Tab 0: Home Tab (Featured Live Stream + For You carousel + Videos section)
                if (selectedTab == 0) {
                    // Featured top live stream at the top of Home tab ONLY when currently live
                    topLiveStream?.let { liveStream ->
                        item(key = "channel_featured_live_stream") {
                            val liveUrl = liveStream.url ?: ""
                            val liveTitle = liveStream.name ?: ""
                            val liveThumb = liveStream.thumbnails?.firstOrNull()?.url ?: ""
                            val avatarUrl = try { com.videhub.utils.AvatarHelper.getBestAvatarUrl(channelInfo?.avatars) } catch (e: Exception) { null }

                            com.videhub.ui.components.VideoCard(
                                title = liveTitle,
                                channelName = channelInfo?.name ?: liveStream.uploaderName ?: "",
                                thumbnailUrl = liveThumb,
                                url = liveUrl,
                                duration = liveStream.duration,
                                viewCount = liveStream.viewCount,
                                channelAvatarUrl = avatarUrl,
                                uploadDate = "Live",
                                channelUrl = channelInfo?.url ?: "",
                                isLive = true,
                                onClick = { url, t, th ->
                                    if (url.isNotBlank()) onVideoClick(url, t, th)
                                },
                                onChannelClick = {}
                            )
                        }
                    }

                    val showHomeShimmer = (videoLoading || (!hasVideosLoaded && videoListError == null && !hasHeaderError)) && topLiveStream == null
                    if (showHomeShimmer) {
                        item(key = "channel_home_shimmer") {
                            com.videhub.ui.components.ChannelHomeTabShimmer()
                        }
                    } else if (hasVideosLoaded && regularHomeVideos.isEmpty() && topLiveStream == null && videoListError == null && !hasHeaderError) {
                        item {
                            com.videhub.ui.components.EmptyState(
                                icon = Icons.Default.PlayArrow,
                                title = "No videos",
                                message = "This channel hasn't uploaded any videos yet."
                            )
                        }
                    } else if (regularHomeVideos.isNotEmpty()) {
                        // "For you" horizontal shelf (excludes ended live streams)
                        val forYouVideos = regularHomeVideos.take(8)
                        if (forYouVideos.isNotEmpty()) {
                            item(key = "for_you_section") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp, bottom = 8.dp)
                                ) {
                                    Text(
                                        text = "For you",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                    )
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        items(
                                            count = forYouVideos.size,
                                            key = { idx -> "for_you_${forYouVideos[idx].url ?: ""}_$idx" }
                                        ) { idx ->
                                            val video = forYouVideos[idx]
                                            ChannelForYouCard(
                                                video = video,
                                                onClick = {
                                                    val url = video.url ?: ""
                                                    if (url.isNotBlank()) {
                                                        onVideoClick(url, video.name ?: "", video.thumbnails?.firstOrNull()?.url ?: "")
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // "Videos >" section
                        item(key = "videos_section_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedTab = 1 }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "Videos",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "View all videos",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        val homeVideos = regularHomeVideos.drop(if (regularHomeVideos.size > 8) 4 else 0).take(10)
                        items(
                            count = homeVideos.size,
                            key = { idx -> "home_vid_${homeVideos[idx].url ?: ""}_$idx" }
                        ) { idx ->
                            val video = homeVideos[idx]
                            com.videhub.ui.components.VideoRowItem(
                                videoUrl = video.url ?: "",
                                title = video.name ?: "",
                                uploaderName = video.uploaderName ?: "",
                                thumbnailUrl = video.thumbnails?.firstOrNull()?.url,
                                duration = video.duration,
                                viewCount = video.viewCount,
                                uploadDate = video.textualUploadDate ?: "",
                                uploaderUrl = video.uploaderUrl,
                                uploaderAvatarUrl = try {
                                    com.videhub.utils.AvatarHelper.getBestAvatarUrl(video.uploaderAvatars)
                                        ?: com.videhub.utils.AvatarHelper.getBestAvatarUrl(channelInfo?.avatars)
                                } catch (e: Exception) { null },
                                onChannelClick = {},
                                onClick = {
                                    val url = video.url ?: ""
                                    if (url.isNotBlank()) {
                                        onVideoClick(url, video.name ?: "", video.thumbnails?.firstOrNull()?.url ?: "")
                                    }
                                }
                            )
                        }
                    }
                }
                
                // Tab 1: Videos Tab (Vertical list, no sorting chips)
                else if (selectedTab == 1) {
                    val showVideosShimmer = videoLoading || (!hasVideosLoaded && videoListError == null && !hasHeaderError)
                    if (showVideosShimmer) {
                        items(6, key = { "channel_videos_shimmer_$it" }) {
                            com.videhub.ui.components.VideoRowShimmer()
                        }
                    } else if (videoListError != null && !hasHeaderError) {
                        item {
                            com.videhub.ui.components.NetworkErrorState(
                                errorMessage = videoListError,
                                isOffline = !isOnline,
                                onRetry = {
                                    if (channelInfo == null) {
                                        headerRetryTrigger++
                                    } else {
                                        videoRetryTrigger++
                                    }
                                }
                            )
                        }
                    } else if (!headerLoading && !hasHeaderError) {
                        if (hasVideosLoaded && channelVideos.isEmpty()) {
                            item {
                                com.videhub.ui.components.EmptyState(
                                    icon = Icons.Default.PlayArrow,
                                    title = "No videos",
                                    message = "This channel hasn't uploaded any videos yet."
                                )
                            }
                        } else {
                            items(
                                count = channelVideos.size,
                                key = { index -> "${channelVideos[index].url ?: index.toString()}_$index" }
                            ) { index ->
                                val video = channelVideos[index]
                                
                                if (index == channelVideos.size - 1 && !isPaginating && pagingSource?.hasMore == true) {
                                    LaunchedEffect(Unit) {
                                        loadNextPage()
                                    }
                                }
                                
                                com.videhub.ui.components.VideoRowItem(
                                    videoUrl = video.url ?: "",
                                    title = video.name ?: "",
                                    uploaderName = video.uploaderName ?: "",
                                    thumbnailUrl = video.thumbnails?.firstOrNull()?.url,
                                    duration = video.duration,
                                    viewCount = video.viewCount,
                                    uploadDate = video.textualUploadDate ?: "",
                                    uploaderUrl = video.uploaderUrl,
                                    uploaderAvatarUrl = try {
                                        com.videhub.utils.AvatarHelper.getBestAvatarUrl(video.uploaderAvatars)
                                            ?: com.videhub.utils.AvatarHelper.getBestAvatarUrl(channelInfo?.avatars)
                                    } catch (e: Exception) { null },
                                    onChannelClick = {},
                                    onClick = {
                                        val url = video.url ?: ""
                                        if (url.isNotBlank()) {
                                            onVideoClick(url, video.name ?: "", video.thumbnails?.firstOrNull()?.url ?: "")
                                        }
                                    }
                                )
                            }
                            
                            if (isPaginating) {
                                item {
                                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                
                // Tab 2: Live Tab (Live streams, running, upcoming, and past completed)
                else if (selectedTab == 2) {
                    val showLiveShimmer = isLiveLoading || (!hasLiveLoaded && liveError == null && !hasHeaderError)
                    if (showLiveShimmer) {
                        items(5, key = { "channel_live_shimmer_$it" }) {
                            com.videhub.ui.components.VideoRowShimmer()
                        }
                    } else if (liveError != null && !hasHeaderError) {
                        item {
                            com.videhub.ui.components.NetworkErrorState(
                                errorMessage = liveError,
                                isOffline = !isOnline,
                                onRetry = { liveRetryTrigger++ }
                            )
                        }
                    } else if (!hasHeaderError && hasLiveLoaded && channelLiveStreams.isEmpty()) {
                        item {
                            com.videhub.ui.components.EmptyState(
                                icon = Icons.Default.Sensors,
                                title = "No live streams",
                                message = "This channel has no live streams or scheduled events."
                            )
                        }
                    } else {
                        items(
                            count = channelLiveStreams.size,
                            key = { index -> "live_${channelLiveStreams[index].url ?: ""}_$index" }
                        ) { index ->
                            val stream = channelLiveStreams[index]
                            ChannelLiveStreamItem(
                                video = stream,
                                onClick = {
                                    if (com.videhub.utils.ChannelLiveStatusManager.isScheduledOrUpcomingVideo(stream)) {
                                        Toast.makeText(
                                            context,
                                            "This scheduled video hasn't premiered yet.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        val url = stream.url ?: ""
                                        if (url.isNotBlank()) {
                                            onVideoClick(url, stream.name ?: "", stream.thumbnails?.firstOrNull()?.url ?: "")
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
                
                // Tab 3: Playlists Tab (Compact playlist rows matching Image 4)
                else if (selectedTab == 3) {
                    val showPlaylistsShimmer = isPlaylistsLoading || (!hasPlaylistsLoaded && playlistsError == null && !hasHeaderError)
                    if (showPlaylistsShimmer) {
                        items(5, key = { "channel_playlists_shimmer_$it" }) {
                            com.videhub.ui.components.CompactPlaylistRowShimmer()
                        }
                    } else if (playlistsError != null && !hasHeaderError) {
                        item {
                            com.videhub.ui.components.NetworkErrorState(
                                errorMessage = playlistsError,
                                isOffline = !isOnline,
                                onRetry = { playlistRetryTrigger++ }
                            )
                        }
                    } else if (!hasHeaderError && hasPlaylistsLoaded && channelPlaylists.isEmpty()) {
                        item {
                            com.videhub.ui.components.EmptyState(
                                icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                                title = "No playlists",
                                message = "This channel has not created any public playlists."
                            )
                        }
                    } else {
                        items(
                            count = channelPlaylists.size,
                            key = { index -> "${channelPlaylists[index].url ?: index.toString()}_$index" }
                        ) { index ->
                            val playlist = channelPlaylists[index]
                            CompactPlaylistResultItem(
                                playlist = playlist,
                                onClick = {
                                    val url = playlist.url ?: ""
                                    if (url.isNotBlank()) {
                                        onPlaylistClick(url)
                                    }
                                },
                                onMoreClick = {
                                    selectedPlaylistForMenu = playlist
                                }
                            )
                        }
                    }
                }
            }
            } // close AnimatedContent
        }
        
        playlistDialogVideo?.let { video ->
            com.videhub.ui.components.AddToPlaylistDialog(
                videoUrl = video.url ?: "",
                title = video.name ?: "",
                thumbnailUrl = video.thumbnails?.firstOrNull()?.url ?: "",
                channelName = video.uploaderName ?: "",
                onDismiss = { playlistDialogVideo = null }
            )
        }

        selectedPlaylistForMenu?.let { playlistItem ->
            com.videhub.ui.components.PlaylistActionBottomSheet(
                playlist = playlistItem,
                onDismiss = { selectedPlaylistForMenu = null }
            )
        }
    }
}

@Composable
fun ChannelForYouCard(
    video: StreamInfoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .width(220.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                val thumbUrl = video.thumbnails?.firstOrNull()?.url
                if (!thumbUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = thumbUrl,
                        contentDescription = video.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (video.duration > 0) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.8f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = com.videhub.utils.FormatHelper.formatDuration(video.duration),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = video.name ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "More options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val viewsPart = if (video.viewCount > 0) "${com.videhub.utils.FormatHelper.formatCount(video.viewCount)} views" else null
            val datePart = video.textualUploadDate?.ifBlank { null }
            val meta = listOfNotNull(viewsPart, datePart).joinToString(" • ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ChannelLiveStreamItem(
    video: StreamInfoItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isUpcoming = com.videhub.utils.ChannelLiveStatusManager.isScheduledOrUpcomingVideo(video)

    val isRunningLive = !isUpcoming && com.videhub.utils.ChannelLiveStatusManager.isStreamCurrentlyLive(video)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .width(140.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            val thumbUrl = video.thumbnails?.firstOrNull()?.url
            if (!thumbUrl.isNullOrBlank()) {
                AsyncImage(
                    model = thumbUrl,
                    contentDescription = video.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (isRunningLive) {
                com.videhub.ui.components.PulsatingLiveBadge(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                )
            } else if (isUpcoming) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                ) {
                    Text(
                        text = "Upcoming",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            } else if (video.duration > 0) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color.Black.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                ) {
                    Text(
                        text = com.videhub.utils.FormatHelper.formatDuration(video.duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = video.name ?: "",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "More options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))

            val metadataText = when {
                isRunningLive -> {
                    if (video.viewCount > 0) "${com.videhub.utils.FormatHelper.formatCount(video.viewCount)} watching" else "LIVE"
                }
                isUpcoming -> {
                    video.textualUploadDate?.ifBlank { "Upcoming" } ?: "Upcoming"
                }
                else -> {
                    val viewsPart = if (video.viewCount > 0) com.videhub.utils.FormatHelper.formatCount(video.viewCount) else null
                    val datePart = video.textualUploadDate?.ifBlank { null }
                    val isStreamEnded = datePart?.contains("Streamed", ignoreCase = true) == true || video.streamType?.name?.contains("ENDED", ignoreCase = true) == true
                    val formattedDate = if (isStreamEnded) datePart else (datePart?.let { "Streamed $it" } ?: "Streamed")
                    listOfNotNull(viewsPart, formattedDate).joinToString(" · ")
                }
            }

            Text(
                text = metadataText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ChannelHeaderSection(
    bannerUrl: String?,
    avatarUrl: String?,
    name: String,
    handle: String?,
    isVerified: Boolean,
    statsText: String,
    descriptionSummary: String,
    isSubscribed: Boolean,
    hasLiveStream: Boolean = false,
    channelUrl: String? = null,
    onAvatarClick: () -> Unit = {},
    onSubscribeClick: () -> Unit,
    onAboutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        // Banner height about 110dp
        if (!bannerUrl.isNullOrBlank()) {
            AsyncImage(
                model = bannerUrl,
                contentDescription = "Channel banner",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Row: Avatar on the left with glowing red ring & LIVE badge if hasLiveStream
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            com.videhub.ui.components.LiveAvatar(
                avatarUrl = avatarUrl,
                channelName = name,
                isLive = hasLiveStream,
                size = 78.dp,
                channelUrl = channelUrl,
                onClick = onAvatarClick
            )

            Spacer(modifier = Modifier.width(16.dp))

            // Details on the right
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isVerified) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Verified channel",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                if (!handle.isNullOrBlank()) {
                    Text(
                        text = if (handle.startsWith("@")) handle else "@$handle",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }

                if (statsText.isNotBlank()) {
                    Text(
                        text = statsText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Bio / About line with "...more" (aligned start, horizontal padding 16dp)
        if (descriptionSummary.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAboutClick() }
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = androidx.compose.ui.text.buildAnnotatedString {
                        append(descriptionSummary)
                        append(" ")
                        pushStyle(
                            androidx.compose.ui.text.SpanStyle(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        append("...more")
                        pop()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Full width pill Subscribe button (Image 1 & 6)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            ChannelSubscribeButton(
                isSubscribed = isSubscribed,
                onClick = onSubscribeClick,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelTabsSection(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val tabTitles = listOf("Home", "Videos", "Live", "Playlists")
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                divider = {}
            ) {
                tabTitles.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { onTabSelected(index) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minHeight = 48.dp),
                        text = {
                            Text(
                                text = title,
                                fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
            HorizontalDivider(
                color = Color(0xFF272727),
                thickness = 1.dp
            )
        }
    }
}

@Composable
fun ChannelSubscribeButton(
    isSubscribed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isSubscribed) {
        FilledTonalButton(
            onClick = onClick,
            shape = RoundedCornerShape(19.dp),
            modifier = modifier.height(38.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
        ) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = "Subscribed notifications",
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Subscribed",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
        }
    } else {
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(19.dp),
            modifier = modifier.height(38.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White,
                contentColor = Color.Black
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)
        ) {
            Text(
                text = "Subscribe",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(name = "Channel Header Expanded", showBackground = true, backgroundColor = 0xFF0F0F0F)
@Composable
fun ChannelHeaderExpandedPreview() {
    AppTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        // Title hidden when header is expanded
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {},
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    windowInsets = WindowInsets(0.dp)
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                ChannelHeaderSection(
                    bannerUrl = null,
                    avatarUrl = null,
                    name = "Rom Rom Ji",
                    handle = "RomRomJi",
                    isVerified = true,
                    statsText = "629k subscribers • 456 videos",
                    descriptionSummary = "Rom Rom ji",
                    isSubscribed = true,
                    onSubscribeClick = {},
                    onAboutClick = {}
                )
                ChannelTabsSection(
                    selectedTab = 0,
                    onTabSelected = {}
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(name = "Channel Header Collapsed", showBackground = true, backgroundColor = 0xFF0F0F0F)
@Composable
fun ChannelHeaderCollapsedPreview() {
    AppTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "Rom Rom Ji",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {},
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    windowInsets = WindowInsets(0.dp)
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                // Header is scrolled away, sticky tabs pinned under top bar
                ChannelTabsSection(
                    selectedTab = 1,
                    onTabSelected = {}
                )
            }
        }
    }
}

