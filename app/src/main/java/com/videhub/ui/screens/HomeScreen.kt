package com.videhub.ui.screens

import androidx.lifecycle.compose.collectAsStateWithLifecycle


import android.content.Context
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.videhub.data.AppDatabase
import com.videhub.extractor.ExtractorHelper
import com.videhub.ui.components.VideoCard
import com.videhub.ui.components.VideoCardShimmer
import com.videhub.ui.theme.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem

@kotlin.OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)
@Composable
fun HomeScreen(
    sharedViewModel: com.videhub.viewmodel.MainViewModel,
    onVideoClick: (String, String, String) -> Unit,
    onChannelClick: (String) -> Unit = {},
    onSearchClick: () -> Unit = {},
    onPlaylistClick: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getDatabase(context) }
    val isDarkMode by ThemeManager.isDarkMode.collectAsStateWithLifecycle()

    // Tab colors adapt to theme
    val tabBg = MaterialTheme.colorScheme.surface
    val tabSelected = MaterialTheme.colorScheme.onSurface
    val tabUnselected = MaterialTheme.colorScheme.onSurfaceVariant
    val indicatorColor = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedTab by remember { mutableIntStateOf(sharedViewModel.homeSelectedTabCache) }

    // Recommended playlists state from cache or fetched
    var recommendedPlaylists by remember {
        mutableStateOf<List<com.videhub.recommendation.RecommendedPlaylistInfo>>(
            sharedViewModel.homeRecommendedPlaylistsCache ?: emptyList()
        )
    }

    // Use state map directly for videos
    val currentTabVideos = sharedViewModel.homeVideosCacheMap[selectedTab]
    val videos = currentTabVideos ?: emptyList()
    val hasCachedVideos = !currentTabVideos.isNullOrEmpty()
    LaunchedEffect(videos) {
        if (videos.isNotEmpty()) {
            videos.filterIsInstance<StreamInfoItem>().forEach { video ->
                com.videhub.utils.ChannelLiveStatusManager.processStreamItem(video)
            }
        }
    }
    var retryTrigger by remember { mutableIntStateOf(0) }
    var hasCompletedEmptyLoad by remember(selectedTab, retryTrigger) { mutableStateOf(false) }
    var isLoading by remember(selectedTab, retryTrigger) { mutableStateOf(!hasCachedVideos) }
    var isPaginating by remember { mutableStateOf(false) }
    var pagingSource by remember { mutableStateOf<com.videhub.extractor.ListExtractorPagingSource?>(sharedViewModel.homePagingSourceMap[selectedTab]) }
    
    // We remember the scroll state for each tab so we can restore it immediately.
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = sharedViewModel.homeScrollStateMap[selectedTab]?.first ?: if (selectedTab == 0) sharedViewModel.homeScrollIndexCache else 0,
        initialFirstVisibleItemScrollOffset = sharedViewModel.homeScrollStateMap[selectedTab]?.second ?: if (selectedTab == 0) sharedViewModel.homeScrollOffsetCache else 0
    )
    
    val customTabsString by com.videhub.data.SettingsManager.getCustomTabs(context).collectAsStateWithLifecycle(initialValue = "Music,Gaming,News,Sports")
    val channels by db.channelDao().getAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val channelMap = remember(channels) { channels.associateBy { it.channelId } }
    val channelByNameMap = remember(channels) { channels.associateBy { it.name.trim().lowercase() } }
    val tabs = remember(customTabsString) {
        val list = mutableStateListOf("All")
        if (customTabsString.isNotEmpty()) {
            list.addAll(customTabsString.split(","))
        }
        list
    }
    
    val isOnline by remember { com.videhub.utils.NetworkUtils.getNetworkStatusFlow(context) }.collectAsStateWithLifecycle(initialValue = com.videhub.utils.NetworkUtils.isNetworkAvailable(context))
    val offlineDownloadsState by db.downloadedVideoDao().getAllDownloads().collectAsStateWithLifecycle(initialValue = null)
    val offlineDownloads = offlineDownloadsState ?: emptyList()
    
    val feedRepository = remember(db, context) { com.videhub.data.repository.FeedRepository(db, context) }
    
    var showAddDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showInterestsSheet by remember { mutableStateOf(false) }
    var tabToDelete by remember { mutableIntStateOf(-1) }
    var newTabName by remember { mutableStateOf("") }
    var playlistDialogVideo by remember { mutableStateOf<StreamInfoItem?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var homeFeedPage by remember { mutableIntStateOf(1) }
    var refreshCounter by remember { mutableIntStateOf(0) }

    val onError: (String) -> Unit = { message ->
        errorText = message
        isLoading = false
    }

    fun loadNextPage() {
        if (isPaginating) return
        val current = sharedViewModel.homeVideosCacheMap[selectedTab] ?: emptyList()
        if (current.isEmpty()) return

        scope.launch {
            isPaginating = true
            try {
                if (selectedTab == 0) {
                    val existingUrls = current.mapNotNull {
                        when (it) {
                            is StreamInfoItem -> it.url
                            is com.videhub.data.entity.FeedCacheEntity -> it.videoId
                            else -> null
                        }
                    }.toSet()
                    val nextVideos = feedRepository.getHomeFeedNextPage(
                        pageNumber = ++homeFeedPage,
                        existingUrls = existingUrls
                    )
                    if (nextVideos.isNotEmpty()) {
                        sharedViewModel.homeVideosCacheMap[0] = current + nextVideos
                    }
                } else {
                    if (pagingSource?.hasMore == true) {
                        val items = pagingSource?.loadNextPage() ?: emptyList()
                        val newItems = items.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
                        if (newItems.isNotEmpty()) {
                            sharedViewModel.homeVideosCacheMap[selectedTab] = current + newItems
                        }
                    } else if (pagingSource == null && selectedTab < tabs.size) {
                        // Fallback pagination for custom tabs
                        val tabName = tabs[selectedTab]
                        val (moreFeed, newSource) = feedRepository.loadCustomTabFeed(tabName)
                        pagingSource = newSource
                        sharedViewModel.homePagingSourceMap[selectedTab] = newSource
                        if (moreFeed.isNotEmpty()) {
                            sharedViewModel.homeVideosCacheMap[selectedTab] = current + moreFeed
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("HomeScreen", "Error loading next page", e)
            } finally {
                isPaginating = false
            }
        }
    }

    // Trigger pagination when nearing end of list (within last 3 items)
    val shouldLoadMore by remember {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisibleItemIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItemIndex >= totalItems - 3 && !isPaginating
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && videos.isNotEmpty() && !isLoading && !isRefreshing) {
            loadNextPage()
        }
    }

    // Save scroll state continuously or when selectedTab changes
    LaunchedEffect(selectedTab) {
        sharedViewModel.homeSelectedTabCache = selectedTab
        pagingSource = sharedViewModel.homePagingSourceMap[selectedTab]
        // We will restore the scroll state for this new tab
        val savedScroll = sharedViewModel.homeScrollStateMap[selectedTab]
        if (savedScroll != null) {
            listState.scrollToItem(savedScroll.first, savedScroll.second)
        } else {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(listState, selectedTab) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                sharedViewModel.homeScrollStateMap[selectedTab] = Pair(index, offset)
                if (selectedTab == 0) {
                    sharedViewModel.homeScrollIndexCache = index
                    sharedViewModel.homeScrollOffsetCache = offset
                }
            }
    }

    DisposableEffect(selectedTab) {
        onDispose {
            sharedViewModel.homeScrollStateMap[selectedTab] = Pair(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            if (selectedTab == 0) {
                sharedViewModel.homeScrollIndexCache = listState.firstVisibleItemIndex
                sharedViewModel.homeScrollOffsetCache = listState.firstVisibleItemScrollOffset
            }
        }
    }

    fun refresh(force: Boolean = false) {
        if (!force && (isRefreshing || isLoading || isPaginating)) return
        val tabToRefresh = selectedTab
        scope.launch {
            // "new render": remove cached tab so leaving mid-refresh never leaves an emptyList() stub
            sharedViewModel.homeVideosCacheMap.remove(tabToRefresh)
            sharedViewModel.homeScrollStateMap[tabToRefresh] = Pair(0, 0)
            hasCompletedEmptyLoad = false
            isLoading = true
            isRefreshing = true
            errorText = null
            refreshCounter++
            homeFeedPage = 1
            try {
                val safeTab = if (tabs.isNotEmpty()) tabToRefresh.coerceIn(0, tabs.size - 1) else 0
                val newVideos = mutableListOf<Any>()
                when (safeTab) {
                    0 -> {
                        var freshVideos: List<InfoItem> = emptyList()
                        coroutineScope {
                            val playlistsDeferred = async(Dispatchers.IO) {
                                try {
                                    feedRepository.getRecommendedPlaylists(isRefresh = true, refreshCount = refreshCounter)
                                } catch (e: Exception) {
                                    if (e is kotlinx.coroutines.CancellationException) throw e
                                    emptyList<com.videhub.recommendation.RecommendedPlaylistInfo>()
                                }
                            }
                            val feedDeferred = async(Dispatchers.IO) {
                                feedRepository.getHomeFeed(isRefresh = true, refreshCount = refreshCounter)
                            }
                            freshVideos = feedDeferred.await()
                            val fetchedPlaylists = playlistsDeferred.await()
                            if (fetchedPlaylists.isNotEmpty()) {
                                recommendedPlaylists = fetchedPlaylists
                                sharedViewModel.homeRecommendedPlaylistsCache = fetchedPlaylists
                            }
                        }

                        if (freshVideos.isNotEmpty()) {
                            newVideos.addAll(freshVideos)
                        }
                        pagingSource = null
                    }
                    else -> {
                        if (safeTab < tabs.size) {
                            val (customFeed, source) = feedRepository.loadCustomTabFeed(
                                tabName = tabs[safeTab],
                                isRefresh = true,
                                refreshCount = refreshCounter
                            )
                            pagingSource = source
                            newVideos.addAll(customFeed)
                        }
                    }
                }
                if (newVideos.isNotEmpty()) {
                    sharedViewModel.homeVideosCacheMap[tabToRefresh] = newVideos
                    hasCompletedEmptyLoad = false
                } else {
                    sharedViewModel.homeVideosCacheMap.remove(tabToRefresh)
                    hasCompletedEmptyLoad = true
                }
                sharedViewModel.homePagingSourceMap[tabToRefresh] = pagingSource
                listState.scrollToItem(0)
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("HomeScreen", "Error loading tab", e)
                    onError(com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(e, "Could not load videos. Please try again."))
                } else {
                    throw e
                }
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    LaunchedEffect(isOnline) {
        if (isOnline && videos.isEmpty() && errorText != null && !isLoading) {
            errorText = null
            hasCompletedEmptyLoad = false
            isLoading = true
            retryTrigger++
        }
    }

    LaunchedEffect(selectedTab, retryTrigger) {
        val currentCached = sharedViewModel.homeVideosCacheMap[selectedTab]
        if (!currentCached.isNullOrEmpty()) {
            // Already cached with real items
            isLoading = false
            hasCompletedEmptyLoad = false
            return@LaunchedEffect
        }

        // Immediately enter loading state BEFORE any IO suspension so EmptyState never flashes
        isLoading = true
        hasCompletedEmptyLoad = false
        errorText = null

        val safeTab = if (tabs.isNotEmpty()) selectedTab.coerceIn(0, tabs.size - 1) else 0

        try {
            when (safeTab) {
                0 -> {
                    pagingSource = null
                    val cachedFeed = withContext(Dispatchers.IO) { db.feedCacheDao().getAll() }
                    if (cachedFeed.isNotEmpty()) {
                        sharedViewModel.homeVideosCacheMap[0] = cachedFeed
                        isLoading = false
                    }

                    // Concurrently load recommended playlists if not cached
                    if (sharedViewModel.homeRecommendedPlaylistsCache == null) {
                        scope.launch(Dispatchers.IO) {
                            try {
                                val fetchedPlaylists = feedRepository.getRecommendedPlaylists()
                                if (fetchedPlaylists.isNotEmpty()) {
                                    recommendedPlaylists = fetchedPlaylists
                                    sharedViewModel.homeRecommendedPlaylistsCache = fetchedPlaylists
                                }
                            } catch (_: Exception) {}
                        }
                    }

                    try {
                        val freshVideos = feedRepository.getHomeFeed(isRefresh = false)
                        if (freshVideos.isNotEmpty()) {
                            sharedViewModel.homeVideosCacheMap[0] = freshVideos
                            hasCompletedEmptyLoad = false
                        } else if (sharedViewModel.homeVideosCacheMap[0].isNullOrEmpty()) {
                            sharedViewModel.homeVideosCacheMap.remove(0)
                            hasCompletedEmptyLoad = true
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        if (sharedViewModel.homeVideosCacheMap[0].isNullOrEmpty()) {
                            android.util.Log.e("HomeScreen", "Error loading All tab", e)
                            onError(com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(e, "Could not load videos. Please try again."))
                        }
                    }
                }
                else -> {
                    if (safeTab < tabs.size) {
                        val (customFeed, source) = feedRepository.loadCustomTabFeed(tabs[safeTab])
                        pagingSource = source
                        sharedViewModel.homePagingSourceMap[selectedTab] = source
                        if (customFeed.isNotEmpty()) {
                            sharedViewModel.homeVideosCacheMap[selectedTab] = customFeed
                            hasCompletedEmptyLoad = false
                        } else {
                            sharedViewModel.homeVideosCacheMap.remove(selectedTab)
                            hasCompletedEmptyLoad = true
                        }
                    } else {
                        hasCompletedEmptyLoad = true
                    }
                }
            }
            sharedViewModel.homePagingSourceMap[selectedTab] = pagingSource
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("HomeScreen", "Error loading tab", e)
            onError(com.videhub.utils.NetworkUtils.getFriendlyErrorMessage(e, "Could not load videos. Please try again."))
        } finally {
            isLoading = false
        }
    }

    if (!isOnline) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Text(
                text = "Offline Mode",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Here are your downloaded videos & songs:",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (offlineDownloadsState == null) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(4, key = { "offline_shimmer_$it" }) {
                        VideoCardShimmer()
                    }
                }
            } else if (offlineDownloads.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    com.videhub.ui.components.EmptyState(
                        icon = Icons.Default.DownloadForOffline,
                        title = "No offline downloads",
                        message = "Downloaded videos and songs will appear here when you are offline."
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    itemsIndexed(offlineDownloads, key = { index, download -> "${download.videoId}_$index" }) { index, download ->
                        VideoCard(
                            title = download.title,
                            channelName = download.channelName,
                            thumbnailUrl = download.thumbnailUrl,
                            url = download.videoId,
                            duration = -1L,
                            viewCount = download.viewCount,
                            channelAvatarUrl = null,
                            uploadDate = download.uploadDate,
                            onClick = { _, _, _ ->
                                val downloadDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                                val localUri = android.net.Uri.fromFile(java.io.File(downloadDir, download.fileName)).toString()
                                onVideoClick(localUri, download.title, download.thumbnailUrl)
                            },
                            onChannelClick = {}
                        )
                    }
                }
            }
        }
        return
    }

    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(rememberTopAppBarState())
    val chipListState = androidx.compose.foundation.lazy.rememberLazyListState()

    LaunchedEffect(selectedTab) {
        scrollBehavior.state.heightOffset = 0f
        if (selectedTab in 0 until tabs.size) {
            runCatching {
                chipListState.animateScrollToItem((selectedTab - 1).coerceAtLeast(0))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
    ) {
        // Unified YouTube-style Collapsible Header (Top Bar + Category Chips)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val totalHeight = placeable.height.toFloat()
                    if (scrollBehavior.state.heightOffsetLimit != -totalHeight) {
                        scrollBehavior.state.heightOffsetLimit = -totalHeight
                    }
                    val offset = scrollBehavior.state.heightOffset
                        .roundToInt()
                        .coerceIn(-placeable.height, 0)
                    val visibleHeight = (placeable.height + offset).coerceAtLeast(0)
                    layout(placeable.width, visibleHeight) {
                        placeable.placeRelative(0, offset)
                    }
                }
        ) {
            com.videhub.ui.components.VideoHubTopBar(
                showFilter = true,
                onSearch = onSearchClick,
                onFilter = { showInterestsSheet = true },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )

            val safeSelectedTab = if (tabs.isNotEmpty()) selectedTab.coerceIn(0, tabs.size - 1) else 0
            val selectedChipBg = MaterialTheme.colorScheme.onSurface
            val unselectedChipBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            val selectedText = MaterialTheme.colorScheme.surface
            val unselectedText = MaterialTheme.colorScheme.onSurface

            androidx.compose.foundation.lazy.LazyRow(
                state = chipListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(count = tabs.size, key = { index -> "tab_${tabs[index]}_$index" }) { index ->
                    val tab = tabs[index]
                    val isSelected = safeSelectedTab == index
                    val isCustom = tab != "All"

                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) selectedChipBg else unselectedChipBg)
                            .semantics {
                                contentDescription = if (isSelected) "$tab tab, selected" else "$tab tab"
                            }
                            .combinedClickable(
                                role = androidx.compose.ui.semantics.Role.Tab,
                                onClick = { selectedTab = index },
                                onLongClick = {
                                    if (isCustom) {
                                        tabToDelete = index
                                        showDeleteDialog = true
                                    }
                                }
                            )
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (isSelected) selectedText else unselectedText
                        )
                    }
                }
                item(key = "add_custom_category_chip") {
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(unselectedChipBg)
                            .semantics {
                                contentDescription = "Add custom category"
                            }
                            .clickable { showAddDialog = true }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Add custom category",
                            tint = unselectedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
        }

        if (showAddDialog) {
            AlertDialog(
                onDismissRequest = { showAddDialog = false },
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                title = { Text("Add Category") },
                text = {
                    OutlinedTextField(
                        value = newTabName,
                        onValueChange = { newTabName = it },
                        label = { Text("Category Name") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                            focusedBorderColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            focusedLabelColor = MaterialTheme.colorScheme.onSurface,
                            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (newTabName.isNotBlank() && !tabs.contains(newTabName.trim())) {
                                val category = newTabName.trim()
                                tabs.add(category)
                                val customTabs = tabs.filter { it != "All" }.joinToString(",")
                                scope.launch { com.videhub.data.SettingsManager.setCustomTabs(context, customTabs) }
                                selectedTab = tabs.size - 1
                            }
                            newTabName = ""
                            showAddDialog = false
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("Add")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { 
                            showAddDialog = false 
                            newTabName = ""
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showDeleteDialog && tabToDelete in 1 until tabs.size) {
            val titleToDelete = tabs[tabToDelete]
            AlertDialog(
                onDismissRequest = { showDeleteDialog = false },
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                title = { Text("Delete Category") },
                text = { Text("Are you sure you want to delete '$titleToDelete'?") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            tabs.removeAt(tabToDelete)
                            val customTabs = tabs.filter { it != "All" }.joinToString(",")
                            scope.launch { com.videhub.data.SettingsManager.setCustomTabs(context, customTabs) }
                            
                            // Adjust selected tab safely
                            if (selectedTab >= tabs.size) {
                                selectedTab = tabs.size - 1
                            } else if (selectedTab == tabToDelete) {
                                selectedTab = 0 // Reset to home if deleted tab was selected
                            }
                            
                            showDeleteDialog = false
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("Delete")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showDeleteDialog = false },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { refresh() },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            val showShimmer = (isLoading || isRefreshing || (videos.isEmpty() && !hasCompletedEmptyLoad)) && errorText == null
            androidx.compose.animation.AnimatedContent(
                targetState = Triple(selectedTab, showShimmer, errorText != null),
                transitionSpec = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)).togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200)))
                },
                label = "HomeScreenStateTransition"
            ) { (tab, shimmerActive, hasError) ->
                when {
                    shimmerActive -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(5, key = { "home_shimmer_$it" }) { VideoCardShimmer() }
                    }
                    hasError -> com.videhub.ui.components.NetworkErrorState(
                        errorMessage = errorText,
                        isOffline = !isOnline,
                        onRetry = {
                            errorText = null
                            hasCompletedEmptyLoad = false
                            isLoading = true
                            retryTrigger++
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    videos.isEmpty() && hasCompletedEmptyLoad -> com.videhub.ui.components.EmptyState(
                        icon = Icons.Default.Home,
                        title = "No videos found",
                        message = "Try exploring other categories.",
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(
                        count = videos.size,
                        key = { index -> 
                            val v = videos[index]
                            when (v) {
                                is StreamInfoItem -> "stream_${v.url ?: ""}_$index"
                                is com.videhub.data.entity.FeedCacheEntity -> "feed_${v.videoId}_$index"
                                is com.videhub.data.entity.HistoryEntity -> "hist_${v.videoId}_$index"
                                is com.videhub.data.entity.WatchLaterEntity -> "wl_${v.videoId}_$index"
                                is com.videhub.data.entity.LikedVideoEntity -> "liked_${v.videoId}_$index"
                                is com.videhub.data.entity.DownloadedVideoEntity -> "dl_${v.videoId}_$index"
                                is com.videhub.data.entity.PlaylistVideoEntity -> "pl_${v.videoId}_$index"
                                else -> "item_$index"
                            }
                        },
                        contentType = { index ->
                            videos[index]::class.java.simpleName
                        }
                    ) { index ->
                        val video = videos[index]
                        
                        when (video) {
                            is StreamInfoItem -> {
                                val cId = video.uploaderUrl ?: ""
                                val avatarUrl = channelMap[cId]?.thumbnailUrl
                                VideoCard(
                                    item = video,
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick,
                                    channelAvatarUrl = avatarUrl
                                )
                            }
                            is com.videhub.data.entity.FeedCacheEntity -> {
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl,
                                    url = video.videoId,
                                    duration = video.duration,
                                    viewCount = video.viewCount,
                                    channelAvatarUrl = video.channelAvatarUrl,
                                    uploadDate = video.publishedText,
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick
                                )
                            }
                            is com.videhub.data.entity.HistoryEntity -> {
                                val matchedChannel = channelByNameMap[video.channelName.trim().lowercase()]
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl ?: "",
                                    url = video.videoId,
                                    duration = -1L,
                                    viewCount = video.viewCount,
                                    channelAvatarUrl = matchedChannel?.thumbnailUrl,
                                    uploadDate = video.uploadDate,
                                    channelUrl = matchedChannel?.channelId ?: "",
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick
                                )
                            }
                            is com.videhub.data.entity.WatchLaterEntity -> {
                                val matchedChannel = channelByNameMap[video.channelName.trim().lowercase()]
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl,
                                    url = video.videoId,
                                    duration = -1L,
                                    viewCount = -1L,
                                    channelAvatarUrl = matchedChannel?.thumbnailUrl,
                                    uploadDate = "",
                                    channelUrl = matchedChannel?.channelId ?: "",
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick
                                )
                            }
                            is com.videhub.data.entity.LikedVideoEntity -> {
                                val matchedChannel = channelByNameMap[video.channelName.trim().lowercase()]
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl,
                                    url = video.videoId,
                                    duration = -1L,
                                    viewCount = video.viewCount,
                                    channelAvatarUrl = matchedChannel?.thumbnailUrl,
                                    uploadDate = video.uploadDate,
                                    channelUrl = matchedChannel?.channelId ?: "",
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick
                                )
                            }
                            is com.videhub.data.entity.DownloadedVideoEntity -> {
                                val matchedChannel = channelByNameMap[video.channelName.trim().lowercase()]
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl,
                                    url = video.videoId,
                                    duration = -1L,
                                    viewCount = video.viewCount,
                                    channelAvatarUrl = matchedChannel?.thumbnailUrl,
                                    uploadDate = video.uploadDate,
                                    channelUrl = matchedChannel?.channelId ?: "",
                                    onClick = { _: String, _: String, _: String ->
                                        val downloadDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                                        val localUri = android.net.Uri.fromFile(java.io.File(downloadDir, video.fileName)).toString()
                                        onVideoClick(localUri, video.title, video.thumbnailUrl)
                                    },
                                    onChannelClick = onChannelClick
                                )
                            }
                            is com.videhub.data.entity.PlaylistVideoEntity -> {
                                val matchedChannel = channelByNameMap[video.channelName.trim().lowercase()]
                                VideoCard(
                                    title = video.title,
                                    channelName = video.channelName,
                                    thumbnailUrl = video.thumbnailUrl ?: "",
                                    url = video.videoId,
                                    duration = -1L,
                                    viewCount = video.viewCount,
                                    channelAvatarUrl = matchedChannel?.thumbnailUrl,
                                    uploadDate = video.uploadDate,
                                    channelUrl = matchedChannel?.channelId ?: "",
                                    onClick = onVideoClick,
                                    onChannelClick = onChannelClick,
                                    modifier = Modifier.animateItem()
                                )
                            }
                        }

                        // YouTube-style Recommended Playlists & Mixes shelf injected right below the first video
                        if (selectedTab == 0 && recommendedPlaylists.isNotEmpty() && index == 0) {
                            com.videhub.ui.components.RecommendedPlaylistsShelf(
                                playlists = recommendedPlaylists,
                                onPlaylistClick = onPlaylistClick
                            )
                        }
                    }
                    
                    if (isPaginating) {
                        item {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                } // End of when
            } // End of AnimatedContent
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

        if (showInterestsSheet) {
            com.videhub.ui.components.InterestsBottomSheet(
                onDismiss = { showInterestsSheet = false },
                onSaved = {
                    sharedViewModel.homeVideosCacheMap.clear()
                    sharedViewModel.homeRecommendedPlaylistsCache = null
                    scope.launch(Dispatchers.IO) {
                        try {
                            db.feedCacheDao().clearAll()
                        } catch (_: Exception) {}
                        withContext(Dispatchers.Main) {
                            selectedTab = 0
                            refresh(force = true)
                        }
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun HomeScreenPreview() {
    com.videhub.ui.theme.AppTheme {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            com.videhub.ui.components.VideoHubTopBar(
                showFilter = true,
                onSearch = {},
                onFilter = {}
            )
            com.videhub.ui.components.VideoCard(
                title = "Android Jetpack Compose Architecture Guide 2026",
                channelName = "Android Developers and 2 more creators",
                thumbnailUrl = "",
                url = "preview_url",
                duration = 345L,
                viewCount = 21600L,
                channelAvatarUrl = null,
                uploadDate = "2 years ago",
                onClick = { _, _, _ -> }
            )
        }
    }
}
