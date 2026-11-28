package com.videhub.extractor

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as DownloaderRequest
import org.schabi.newpipe.extractor.downloader.Response as DownloaderResponse
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import org.json.JSONArray
import java.net.URLEncoder

data class ChannelAboutInfo(
    val description: String? = null,
    val country: String? = null,
    val joinDate: String? = null,
    val totalViews: Long = -1L,
    val subscriberCount: Long = -1L,
    val socialLinks: List<String> = emptyList()
)

data class SponsorSegment(val start: Float, val end: Float, val category: String)

object ExtractorHelper {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    suspend fun getSponsorSegments(videoId: String): List<SponsorSegment> = withContext(Dispatchers.IO) {
        try {
            val url = "https://sponsor.ajay.app/api/skipSegments?videoID=${URLEncoder.encode(videoId, "UTF-8")}"
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val jsonStr = response.body?.string() ?: return@withContext emptyList()
                    val jsonArray = JSONArray(jsonStr)
                    val segments = mutableListOf<SponsorSegment>()
                    for (i in 0 until jsonArray.length()) {
                        val obj = jsonArray.optJSONObject(i) ?: continue
                        val segment = obj.optJSONArray("segment") ?: continue
                        if (segment.length() < 2) continue
                        val start = segment.optDouble(0, -1.0).toFloat()
                        val end = segment.optDouble(1, -1.0).toFloat()
                        val category = obj.optString("category", "")
                        if (category == "sponsor" && start >= 0f && end > start) {
                            segments.add(SponsorSegment(start, end, category))
                        }
                    }
                    return@withContext segments
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "SponsorBlock fetch failed: ${e.message}")
        }
        return@withContext emptyList()
    }

    @Volatile
    private var initialized = false

    private const val ANDROID_USER_AGENT =
        "com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip"

    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val COOKIES =
        "SOCS=CAESNQgDEitib3FfaWRlbnRpdHlmcm9udGVuZHVpc2VydmVyXzIwMjQwNDAyLjA3X3AwGgJlbiABGgYIgMvFsAY; GPS=1"

    // Build fresh OkHttpClient — uses proxy if enabled, direct if not
    fun buildClient(): OkHttpClient {
        return if (ProxyManager.isProxyEnabled()) {
            ProxyManager.buildClient()
        } else {
            ProxyManager.buildClient(null) // direct connection
        }
    }

    private var currentLanguage = "en"
    private var currentCountry = "US"

    @Synchronized
    fun init(context: Context) {
        ProxyManager.init(context.applicationContext)
        initNewPipe()
    }

    @Synchronized
    fun updateLocalization(language: String, country: String) {
        if (currentLanguage == language && currentCountry == country) return
        currentLanguage = language
        currentCountry = country
        initialized = false
        initNewPipe()
    }

    // Call this again after changing proxy settings
    @Synchronized
    fun reinit() {
        initialized = false
        initNewPipe()
    }

    @Synchronized
    private fun initNewPipe() {
        if (initialized) return

        val client = buildClient()

        NewPipe.init(
            object : Downloader() {
                override fun execute(request: DownloaderRequest): DownloaderResponse {
                    val url = request.url()

                    val isPlayerRequest = url.contains("youtubei/v1/player") ||
                            url.contains("get_video_info") ||
                            url.contains("videoplayback")

                    val userAgent = if (isPlayerRequest) ANDROID_USER_AGENT else WEB_USER_AGENT

                    val okRequest = Request.Builder()
                        .url(url)
                        .apply {
                            // Let NewPipe set its own headers, but we can provide defaults if missing
                            var hasUserAgent = false
                            var hasAcceptLanguage = false
                            var contentType = "application/json; charset=utf-8"
                            
                            request.headers()?.forEach { (key, values) ->
                                if (key.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
                                if (key.equals("Accept-Language", ignoreCase = true)) hasAcceptLanguage = true
                                if (key.equals("Content-Type", ignoreCase = true)) contentType = values.firstOrNull() ?: contentType
                                
                                values.forEach { value -> addHeader(key, value) }
                            }
                            
                            if (!hasUserAgent) {
                                addHeader("User-Agent", userAgent)
                            }
                            if (!hasAcceptLanguage) {
                                addHeader("Accept-Language", "$currentLanguage-$currentCountry,$currentLanguage;q=0.9")
                            }
                            
                            val method = request.httpMethod()
                            val data = request.dataToSend()
                            if (data != null) {
                                val mediaType = contentType.toMediaTypeOrNull() ?: "application/json; charset=utf-8".toMediaType()
                                method(method, data.toRequestBody(mediaType))
                            } else if (method.equals("POST", ignoreCase = true)) {
                                method(method, ByteArray(0).toRequestBody(null))
                            } else {
                                method(method, null)
                            }
                        }
                        .build()

                    try {
                        client.newCall(okRequest).execute().use { response ->
                            val body = response.body?.string() ?: ""

                            return DownloaderResponse(
                                response.code,
                                response.message,
                                response.headers.toMultimap(),
                                body,
                                response.request.url.toString()
                            )
                        }
                    } catch (e: Exception) {
                        // If a custom user-enabled proxy failed, fall back to direct connection once
                        if (ProxyManager.isProxyEnabled()) {
                            try {
                                val directClient = ProxyManager.buildClient(null)
                                directClient.newCall(okRequest).execute().use { directResponse ->
                                    val directBody = directResponse.body?.string() ?: ""
                                    return DownloaderResponse(
                                        directResponse.code,
                                        directResponse.message,
                                        directResponse.headers.toMultimap(),
                                        directBody,
                                        directResponse.request.url.toString()
                                    )
                                }
                            } catch (fallbackEx: Exception) {
                                android.util.Log.w("ExtractorHelper", "Direct fallback after proxy failure also failed: ${fallbackEx.message}")
                            }
                        }
                        if (e is IOException) throw e
                        throw IOException(e)
                    }
                }
            },
            org.schabi.newpipe.extractor.localization.Localization(currentLanguage, currentCountry)
        )
        initialized = true
    }

    suspend fun searchYouTube(query: String, pages: Int = 3): SearchInfo =
        withContext(Dispatchers.IO) {
            val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
            val firstPage = SearchInfo.getInfo(ServiceList.YouTube, handler)
            var nextPage = firstPage.nextPage
            var pagesLoaded = 1
            // Keep loading pages until no more or limit reached
            while (nextPage != null && pagesLoaded < pages) {
                try {
                    val more = SearchInfo.getMoreItems(
                        ServiceList.YouTube, handler, nextPage
                    )
                    firstPage.relatedItems.addAll(more.items ?: emptyList())
                    nextPage = more.nextPage
                    pagesLoaded++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ExtractorHelper", "searchYouTube extra page failed: ${e.message}")
                    break
                }
            }
            firstPage.relatedItems?.removeAll { item ->
                item is org.schabi.newpipe.extractor.stream.StreamInfoItem &&
                        com.videhub.utils.ChannelLiveStatusManager.isScheduledOrUpcomingVideo(item)
            }
            firstPage
        }

    suspend fun searchWithChannels(query: String): Pair<SearchInfo, List<org.schabi.newpipe.extractor.channel.ChannelInfoItem>> =
        withContext(Dispatchers.IO) {
            val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
            val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
            // Try to get more items
            if (info.nextPage != null) {
                try {
                    val more = SearchInfo.getMoreItems(ServiceList.YouTube, handler, info.nextPage)
                    info.relatedItems.addAll(more.items ?: emptyList())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ExtractorHelper", "searchWithChannels page 2 failed: ${e.message}")
                }
            }
            info.relatedItems?.removeAll { item ->
                item is org.schabi.newpipe.extractor.stream.StreamInfoItem &&
                        com.videhub.utils.ChannelLiveStatusManager.isScheduledOrUpcomingVideo(item)
            }
            val channels = info.relatedItems
                .filterIsInstance<org.schabi.newpipe.extractor.channel.ChannelInfoItem>()
            Pair(info, channels)
        }

    fun getSearchPagingSource(query: String): ListExtractorPagingSource {
        val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
        val extractor = ServiceList.YouTube.getSearchExtractor(handler)
        return ListExtractorPagingSource(extractor)
    }

    suspend fun getSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        try {
            // 1. Try NewPipe's official suggestion extractor
            try {
                val suggestionExtractor = ServiceList.YouTube.suggestionExtractor
                if (suggestionExtractor != null) {
                    val suggestions = suggestionExtractor.suggestionList(query)
                    if (!suggestions.isNullOrEmpty()) {
                        return@withContext suggestions.take(10)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ExtractorHelper", "NewPipe suggestions failed: ${e.message}")
            }

            // 2. High-speed YouTube Suggestion API fallback
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://suggestqueries.google.com/complete/search?client=youtube&ds=yt&client=firefox&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            buildClient().newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: ""
                    if (body.startsWith("[")) {
                        val array = JSONArray(body)
                        if (array.length() > 1) {
                            val suggestionsArray = array.optJSONArray(1) ?: return@withContext emptyList()
                            val results = mutableListOf<String>()
                            for (i in 0 until suggestionsArray.length()) {
                                val item = suggestionsArray.optString(i, "")
                                if (item.isNotBlank()) results.add(item)
                            }
                            return@withContext results.take(10)
                        }
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "getSearchSuggestions failed: ${e.message}")
        }
        emptyList()
    }

    fun getChannelPagingSource(info: ChannelInfo): ListExtractorPagingSource? {
        val tab = info.tabs.firstOrNull() as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
        return if (tab != null) {
            val extractor = ServiceList.YouTube.getChannelTabExtractor(tab)
            ListExtractorPagingSource(extractor)
        } else {
            null
        }
    }

    suspend fun getMoreSearchItems(query: String): List<org.schabi.newpipe.extractor.InfoItem> = withContext(Dispatchers.IO) {
        try {
            val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
            val extractor = ServiceList.YouTube.getSearchExtractor(handler)
            extractor.fetchPage()
            val items = mutableListOf<org.schabi.newpipe.extractor.InfoItem>()
            items.addAll(extractor.initialPage.items ?: emptyList())
            
            try {
                var currentPage = extractor.initialPage
                var pagesFetched = 0
                while (currentPage.hasNextPage() && pagesFetched < 5) {
                    val nextPage = extractor.getPage(currentPage.nextPage)
                    items.addAll(nextPage.items ?: emptyList())
                    currentPage = nextPage
                    pagesFetched++
                }
            } catch (e: Exception) {
                // Ignore pagination errors
            }
            
            com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(items)
        } catch (e: Exception) {
            emptyList()
        }
    }

    suspend fun getShortsFeed(
        category: String = "All",
        maxPages: Int = 3
    ): List<org.schabi.newpipe.extractor.stream.StreamInfoItem> = withContext(Dispatchers.IO) {
        try {
            val query = when (category.lowercase()) {
                "all" -> listOf("#shorts", "trending shorts", "viral shorts", "youtube shorts", "#shortsvideo").random()
                "trending" -> listOf("trending shorts", "viral shorts 2024", "most viewed shorts").random()
                "gaming" -> listOf("gaming shorts", "gameplay shorts #shorts", "funny gaming shorts").random()
                "music" -> listOf("music shorts", "song shorts #shorts", "trending songs shorts").random()
                "comedy" -> listOf("comedy shorts", "funny shorts #shorts", "humor viral shorts").random()
                "tech" -> listOf("tech shorts", "gadgets shorts #shorts", "technology review shorts").random()
                "viral" -> listOf("viral shorts", "best viral shorts #shorts", "trending now shorts").random()
                "anime" -> listOf("anime shorts", "anime edit shorts #shorts", "manga shorts").random()
                else -> "$category #shorts"
            }
            val handler = ServiceList.YouTube.searchQHFactory.fromQuery(query)
            val extractor = ServiceList.YouTube.getSearchExtractor(handler)
            extractor.fetchPage()
            val rawItems = mutableListOf<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
            val initial = extractor.initialPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>() ?: emptyList()
            rawItems.addAll(initial)

            var currentPage = extractor.initialPage
            var pagesFetched = 1
            while (currentPage.hasNextPage() && pagesFetched < maxPages) {
                try {
                    val nextPage = extractor.getPage(currentPage.nextPage)
                    val nextItems = nextPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>() ?: emptyList()
                    rawItems.addAll(nextItems)
                    currentPage = nextPage
                    pagesFetched++
                } catch (e: Exception) {
                    break
                }
            }

            // Filter for shorts (duration <= 90s or #short in title or shorts in URL, or fallback)
            val shortsFiltered = rawItems.filter { item ->
                val dur = item.duration
                val name = item.name ?: ""
                val url = item.url ?: ""
                val isShortDuration = dur in 1..90
                val isShortTagged = name.contains("#short", ignoreCase = true) || 
                                    name.contains("shorts", ignoreCase = true) || 
                                    url.contains("shorts", ignoreCase = true)
                isShortDuration || isShortTagged || dur <= 0
            }.distinctBy { it.url ?: it.name ?: "" }

            if (shortsFiltered.isNotEmpty()) shortsFiltered else rawItems.distinctBy { it.url ?: "" }
        } catch (e: Exception) {
            android.util.Log.e("ExtractorHelper", "Error getting shorts feed", e)
            emptyList()
        }
    }

    suspend fun getChannelShorts(
        channelUrl: String,
        maxPages: Int = 3
    ): List<org.schabi.newpipe.extractor.stream.StreamInfoItem> = withContext(Dispatchers.IO) {
        try {
            val allVideos = getChannelVideosSorted(channelUrl, "latest", maxPages)
            val shorts = allVideos.filter { item ->
                val dur = item.duration
                val name = item.name ?: ""
                val url = item.url ?: ""
                val isShortDuration = dur in 1..90
                val isShortTagged = name.contains("#short", ignoreCase = true) || 
                                    name.contains("shorts", ignoreCase = true) || 
                                    url.contains("shorts", ignoreCase = true)
                isShortDuration || isShortTagged
            }.distinctBy { it.url ?: it.name ?: "" }
            
            if (shorts.isNotEmpty()) {
                shorts
            } else {
                // If no direct shorts found in channel latest, search for channel name + #shorts
                val channelInfo = getChannelInfo(channelUrl)
                val channelName = channelInfo.name ?: ""
                if (channelName.isNotBlank()) {
                    getShortsFeed(category = "$channelName #shorts", maxPages = 2)
                } else {
                    emptyList()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("ExtractorHelper", "Error getting channel shorts", e)
            emptyList()
        }
    }

    private const val MAX_STREAM_CACHE_SIZE = 60
    private val streamCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, StreamInfo>>()

    suspend fun prefetchStreamInfo(url: String) = withContext(Dispatchers.IO) {
        try {
            getStreamInfo(url)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // ignore prefetch failure
        }
    }

    suspend fun getStreamInfo(url: String, useCache: Boolean = true): StreamInfo = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (useCache) {
            val cached = streamCache[url]
            if (cached != null && now - cached.first < 30 * 60 * 1000L) {
                return@withContext cached.second
            }
        }

        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        if (useCache) {
            if (streamCache.size >= MAX_STREAM_CACHE_SIZE) {
                streamCache.entries.removeIf { now - it.value.first >= 30 * 60 * 1000L }
                if (streamCache.size >= MAX_STREAM_CACHE_SIZE) {
                    val oldestKey = streamCache.entries.minByOrNull { it.value.first }?.key
                    if (oldestKey != null) streamCache.remove(oldestKey)
                }
            }
            streamCache[url] = now to info
        }
        
        android.util.Log.d("StreamInfo", "videoStreams: ${info.videoStreams?.size ?: 0}")
        android.util.Log.d("StreamInfo", "videoOnlyStreams: ${info.videoOnlyStreams?.size ?: 0}")
        android.util.Log.d("StreamInfo", "audioStreams: ${info.audioStreams?.size ?: 0}")
        android.util.Log.d("StreamInfo", "hlsUrl: ${info.hlsUrl ?: ""}")
        android.util.Log.d("StreamInfo", "dashUrl: ${info.dashMpdUrl ?: ""}")

        if (!info.videoStreams.isNullOrEmpty()) {
            android.util.Log.d("StreamInfo", "First video stream: ${info.videoStreams[0].url?.take(100) ?: ""}")
            android.util.Log.d("StreamInfo", "First video mime: ${info.videoStreams[0].format?.mimeType ?: ""}")
        }
        
        info
    }

    fun getPlaylistInfo(url: String): org.schabi.newpipe.extractor.playlist.PlaylistInfo {
        initNewPipe()
        return org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(url)
    }

    suspend fun getChannelAboutInfo(channelUrl: String): ChannelAboutInfo = withContext(Dispatchers.IO) {
        var result = ChannelAboutInfo()
        try {
            val client = buildClient()
            val url = if (channelUrl.endsWith("/about")) channelUrl else "${channelUrl.removeSuffix("/")}/about"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", COOKIES)
                .build()
            
            val html = client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() ?: "" else ""
            }
            
            val jsonStartStr = "var ytInitialData = "
            val jsonStartIndex = html.indexOf(jsonStartStr)
            if (jsonStartIndex != -1) {
                val start = jsonStartIndex + jsonStartStr.length
                val jsonEndIndex = html.indexOf(";</script>", start)
                if (jsonEndIndex != -1) {
                    val json = html.substring(start, jsonEndIndex)
                    
                    var joinDate: String? = null
                    var country: String? = null
                    var totalViews: Long = -1L
                    val socialLinks = mutableListOf<String>()
                    
                    val joinDateRegex = """"joinedDateText":\{"content":"([^"]+)"""".toRegex()
                    joinDateRegex.find(json)?.let { joinDate = it.groupValues[1] }
                    
                    val countryRegex = """"country":"([^"]+)"""".toRegex()
                    countryRegex.find(json)?.let { country = it.groupValues[1] }
                    
                    val viewsRegex = """"viewCountText":\{"simpleText":"([\d,]+)[^"]*"""".toRegex()
                    viewsRegex.find(json)?.let { 
                        totalViews = it.groupValues[1].replace(",", "").toLongOrNull() ?: -1L 
                    }
                    
                    val linksRegex = """"urlEndpoint":\{"url":"(http[^"]+)"""".toRegex()
                    linksRegex.findAll(json).forEach {
                        var link = it.groupValues[1].replace("\\u0026", "&")
                        if (link.contains("youtube.com/redirect")) {
                            val qMatch = Regex("""[?&]q=([^&]+)""").find(link)
                            if (qMatch != null) {
                                link = try { java.net.URLDecoder.decode(qMatch.groupValues[1], "UTF-8") } catch(e: Exception) { qMatch.groupValues[1] }
                            }
                        }
                        val lower = link.lowercase()
                        val isInternalFooter = lower.contains("policies.google.com") ||
                            lower.contains("support.google.com") ||
                            lower.contains("accounts.google.com") ||
                            lower.contains("youtube.com/t/") ||
                            lower.contains("youtube.com/howyoutubeworks") ||
                            lower.contains("youtube.com/about")
                        if (!isInternalFooter) {
                            socialLinks.add(link)
                        }
                    }

                    val channelLinkModelRegex = """"channelExternalLinkViewModel":\{.*?"link":\{"content":"([^"]+)"""".toRegex()
                    channelLinkModelRegex.findAll(json).forEach { match ->
                        val rawLink = match.groupValues[1].replace("\\u0026", "&").trim()
                        if (rawLink.isNotBlank()) {
                            val fullLink = if (rawLink.startsWith("http://") || rawLink.startsWith("https://")) {
                                rawLink
                            } else {
                                "https://$rawLink"
                            }
                            socialLinks.add(fullLink)
                        }
                    }
                    
                    result = ChannelAboutInfo(
                        country = country,
                        joinDate = joinDate,
                        totalViews = totalViews,
                        socialLinks = socialLinks.distinct()
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "Failed to load channel about info: ${e.message}")
        }
        
        android.util.Log.d("ChannelAboutInfo", "Result: $result"); return@withContext result
    }

    private const val MAX_CHANNEL_CACHE_SIZE = 100
    private val channelInfoCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, ChannelInfo>>()

    suspend fun getChannelInfo(url: String, useCache: Boolean = true): ChannelInfo = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val normalizedUrl = when {
            url.startsWith("http") -> url
            url.startsWith("@") -> "https://www.youtube.com/$url"
            else -> "https://www.youtube.com/channel/$url"
        }
        if (useCache) {
            val cached = channelInfoCache[normalizedUrl]
            if (cached != null && now - cached.first < 2 * 60 * 1000L) {
                return@withContext cached.second
            }
        }
        val info = ChannelInfo.getInfo(ServiceList.YouTube, normalizedUrl)
        if (channelInfoCache.size >= MAX_CHANNEL_CACHE_SIZE) {
            channelInfoCache.entries.removeIf { now - it.value.first >= 2 * 60 * 1000L }
            if (channelInfoCache.size >= MAX_CHANNEL_CACHE_SIZE) {
                val oldestKey = channelInfoCache.entries.minByOrNull { it.value.first }?.key
                if (oldestKey != null) channelInfoCache.remove(oldestKey)
            }
        }
        channelInfoCache[normalizedUrl] = now to info
        if (info.url.isNotBlank()) {
            channelInfoCache[info.url] = now to info
        }
        info
    }


    suspend fun getChannelVideosSorted(
        channelUrl: String,
        sortFilter: String = "latest",
        maxPages: Int = 3
    ): List<org.schabi.newpipe.extractor.stream.StreamInfoItem> = withContext(Dispatchers.IO) {
        val svc = ServiceList.YouTube
        val items = mutableListOf<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
        try {
            val info = ChannelInfo.getInfo(svc, channelUrl)
            
            // Determine how many pages to fetch based on filter
            val fetchPages = if (sortFilter.equals("latest", ignoreCase = true)) 1 else maxPages
            
            // Try to find if extractor supports passing sort (often not exposed directly for channel tabs in this version)
            // Fall back to fetching multiple pages
            val tab = info.tabs?.firstOrNull() as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
            if (tab != null) {
                val extractor = svc.getChannelTabExtractor(tab)
                extractor.fetchPage()
                
                items.addAll(extractor.initialPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>() ?: emptyList())
                
                try {
                    var currentPage = extractor.initialPage
                    var pagesFetched = 1
                    while (currentPage.hasNextPage() && pagesFetched < fetchPages) {
                        val nextPage = extractor.getPage(currentPage.nextPage)
                        items.addAll(nextPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>() ?: emptyList())
                        currentPage = nextPage
                        pagesFetched++
                    }
                } catch (e: Exception) {
                    // Graceful handling of extractor errors mid-fetch, return what we have
                    e.printStackTrace()
                }
            }
            
            when (sortFilter.lowercase()) {
                "popular" -> items.sortByDescending { 
                    if (it.viewCount < 0) Long.MIN_VALUE else it.viewCount 
                }
                "oldest" -> items.sortBy { video ->
                    video.uploadDate?.offsetDateTime()?.toEpochSecond() ?: Long.MAX_VALUE
                }
                // "latest" or others -> keep API order
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return@withContext com.videhub.utils.ChannelLiveStatusManager.filterPlayableVideos(items)
    }

    suspend fun getChannelVideos(info: ChannelInfo, maxPages: Int = 10): List<org.schabi.newpipe.extractor.InfoItem> = withContext(Dispatchers.IO) {
        val svc = ServiceList.YouTube
        val items = mutableListOf<org.schabi.newpipe.extractor.InfoItem>()
        // Just take the first tab (usually "Videos") and extract items
        try {
            val tab = info.tabs?.firstOrNull() as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
            if (tab != null) {
                val extractor = svc.getChannelTabExtractor(tab)
                extractor.fetchPage()
                items.addAll(extractor.initialPage.items ?: emptyList())
                
                try {
                    var currentPage = extractor.initialPage
                    // Fetch up to maxPages more pages
                    var pagesFetched = 0
                    while (currentPage.hasNextPage() && pagesFetched < maxPages) {
                        val nextPage = extractor.getPage(currentPage.nextPage)
                        items.addAll(nextPage.items ?: emptyList())
                        currentPage = nextPage
                        pagesFetched++
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ExtractorHelper", "getChannelVideos pagination failed: ${e.message}")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "getChannelVideos failed: ${e.message}")
        }
        com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(items)
    }

    suspend fun getChannelPlaylists(
        channelUrl: String,
        maxPages: Int = 3
    ): List<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem> = withContext(Dispatchers.IO) {
        val svc = ServiceList.YouTube
        val items = mutableListOf<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
        try {
            val info = ChannelInfo.getInfo(svc, channelUrl)
            val playlistTab = info.tabs?.firstOrNull { tab ->
                val linkHandler = tab as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
                linkHandler?.url?.contains("playlists", ignoreCase = true) == true ||
                linkHandler?.id?.contains("playlists", ignoreCase = true) == true
            } as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler

            val tabHandler = playlistTab ?: try {
                val cleanUrl = if (channelUrl.endsWith("/")) "${channelUrl}playlists" else "$channelUrl/playlists"
                svc.channelTabLHFactory.fromUrl(cleanUrl)
            } catch (_: Exception) { null }

            if (tabHandler != null) {
                val extractor = svc.getChannelTabExtractor(tabHandler)
                extractor.fetchPage()
                val initialItems = extractor.initialPage.items?.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
                    ?: emptyList()
                items.addAll(initialItems)

                var currentPage = extractor.initialPage
                var pagesFetched = 1
                while (currentPage.hasNextPage() && pagesFetched < maxPages) {
                    val nextPage = extractor.getPage(currentPage.nextPage)
                    val nextItems = nextPage.items?.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
                        ?: emptyList()
                    items.addAll(nextItems)
                    currentPage = nextPage
                    pagesFetched++
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "getChannelPlaylists failed: ${e.message}")
        }
        return@withContext items.distinctBy { it.url ?: it.name ?: "" }
    }

    suspend fun getChannelLiveStreams(
        channelUrl: String,
        maxPages: Int = 1
    ): List<org.schabi.newpipe.extractor.stream.StreamInfoItem> = withContext(Dispatchers.IO) {
        if (channelUrl.isBlank()) return@withContext emptyList()
        val normalizedUrl = when {
            channelUrl.startsWith("http") -> channelUrl
            channelUrl.startsWith("@") -> "https://www.youtube.com/$channelUrl"
            else -> "https://www.youtube.com/channel/$channelUrl"
        }
        val svc = ServiceList.YouTube
        val items = mutableListOf<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
        try {
            val info = getChannelInfo(normalizedUrl)
            val liveTab = info.tabs?.firstOrNull { tab ->
                val linkHandler = tab as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
                linkHandler?.url?.contains("streams", ignoreCase = true) == true ||
                linkHandler?.url?.contains("live", ignoreCase = true) == true ||
                linkHandler?.id?.contains("streams", ignoreCase = true) == true ||
                linkHandler?.id?.contains("live", ignoreCase = true) == true
            } as? org.schabi.newpipe.extractor.linkhandler.ListLinkHandler

            val canonicalBaseUrl = info.url.ifBlank { normalizedUrl }.removeSuffix("/")
            val tabHandler = liveTab ?: try {
                svc.channelTabLHFactory.fromUrl("$canonicalBaseUrl/streams")
            } catch (_: Exception) { null }

            if (tabHandler != null) {
                val extractor = svc.getChannelTabExtractor(tabHandler)
                extractor.fetchPage()
                val initialItems = extractor.initialPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
                    ?: emptyList()
                items.addAll(initialItems)

                var currentPage = extractor.initialPage
                var pagesFetched = 1
                while (currentPage.hasNextPage() && pagesFetched < maxPages) {
                    val nextPage = extractor.getPage(currentPage.nextPage)
                    val nextItems = nextPage.items?.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>()
                        ?: emptyList()
                    items.addAll(nextItems)
                    currentPage = nextPage
                    pagesFetched++
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "getChannelLiveStreams failed: ${e.message}")
        }
        return@withContext items.distinctBy { it.url ?: it.name ?: "" }
    }

    suspend fun searchPlaylists(query: String): List<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem> = withContext(Dispatchers.IO) {
        try {
            val handler = try {
                ServiceList.YouTube.searchQHFactory.fromQuery(query, listOf("playlists"), "")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                ServiceList.YouTube.searchQHFactory.fromQuery(query)
            }
            val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
            val items = mutableListOf<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
            items.addAll(info.relatedItems.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>())
            if (info.nextPage != null && items.size < 10) {
                try {
                    val more = SearchInfo.getMoreItems(ServiceList.YouTube, handler, info.nextPage)
                    items.addAll(more.items.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("ExtractorHelper", "searchPlaylists extra page failed: ${e.message}")
                }
            }
            items.distinctBy { it.url ?: it.name ?: "" }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "searchPlaylists failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun getTrending(): List<org.schabi.newpipe.extractor.InfoItem> = withContext(Dispatchers.IO) {
        try {
            val svc = ServiceList.YouTube
            val kioskId = svc.kioskList.defaultKioskId
            val info = KioskInfo.getInfo(svc, kioskId)
            val items = (info.relatedItems ?: emptyList()).toMutableList<org.schabi.newpipe.extractor.InfoItem>()
            if (items.isEmpty()) throw Exception("Kiosk empty")
            // Also fetch extra videos to pad the home feed
            try {
                val extra = searchYouTube("trending videos today", pages = 1)
                items.addAll(extra.relatedItems ?: emptyList())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ExtractorHelper", "Extra trending search failed: ${e.message}")
            }
            com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(items.distinctBy { it.url ?: "" })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ExtractorHelper", "Trending kiosk failed, using search fallback: ${e.message}")
            try {
                val fallback = searchYouTube("trending videos", pages = 2)
                com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(fallback.relatedItems ?: emptyList())
            } catch (inner: kotlinx.coroutines.CancellationException) {
                throw inner
            } catch (inner: Exception) {
                android.util.Log.w("ExtractorHelper", "Trending fallback search failed: ${inner.message}")
                emptyList()
            }
        }
    }
}

class ListExtractorPagingSource(
    private val listExtractor: org.schabi.newpipe.extractor.ListExtractor<*>
) {
    private var currentPage: org.schabi.newpipe.extractor.Page? = null
    var hasMore = true
        private set
    
    suspend fun loadInitial(): List<org.schabi.newpipe.extractor.InfoItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        listExtractor.fetchPage()
        currentPage = listExtractor.initialPage?.nextPage
        hasMore = listExtractor.initialPage?.hasNextPage() ?: false
        val rawInitial = listExtractor.initialPage?.items ?: emptyList()
        val filtered = com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(rawInitial).toMutableList()
        // If the first page was mostly scheduled/upcoming videos, automatically fetch up to 2 more pages so published videos appear immediately
        var extraPagesLoaded = 0
        while (filtered.size < 6 && hasMore && currentPage != null && extraPagesLoaded < 2) {
            try {
                val next = listExtractor.getPage(currentPage)
                currentPage = next?.nextPage
                hasMore = next?.hasNextPage() ?: false
                filtered.addAll(com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(next?.items ?: emptyList()))
                extraPagesLoaded++
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ListExtractorPaging", "loadInitial extra page failed: ${e.message}")
                break
            }
        }
        filtered
    }
    
    suspend fun loadNextPage(): List<org.schabi.newpipe.extractor.InfoItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val current = currentPage ?: return@withContext emptyList()
        try {
            val page = listExtractor.getPage(current)
            currentPage = page?.nextPage
            hasMore = page?.hasNextPage() ?: false
            com.videhub.utils.ChannelLiveStatusManager.filterPlayableInfoItems(page?.items ?: emptyList())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("ListExtractorPaging", "loadNextPage failed: ${e.message}")
            hasMore = false
            emptyList()
        }
    }
}