package com.videhub.ui.components

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CaptionLine3(
    val startMillis: Long,
    val endMillis: Long,
    val nativeText: String,
    val romanizedText: String? = null,
    val englishText: String? = null
)

object LiveCaptionsManager {
    private var currentFetchJob: kotlinx.coroutines.Job? = null
    private var currentTransliterationJob: kotlinx.coroutines.Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _captions = MutableStateFlow<List<CaptionLine3>>(emptyList())
    val captions: StateFlow<List<CaptionLine3>> = _captions.asStateFlow()

    private val _availableTracks = MutableStateFlow<List<CaptionTrack>>(emptyList())
    val availableTracks: StateFlow<List<CaptionTrack>> = _availableTracks.asStateFlow()

    private val _selectedTrack = MutableStateFlow<CaptionTrack?>(null)
    val selectedTrack: StateFlow<CaptionTrack?> = _selectedTrack.asStateFlow()

    private val _selectedLanguageCode = MutableStateFlow<String?>(null)
    val selectedLanguageCode: StateFlow<String?> = _selectedLanguageCode.asStateFlow()

    private val _isError = MutableStateFlow(false)
    val isError: StateFlow<Boolean> = _isError.asStateFlow()

    private val _isMusicMode = MutableStateFlow(false)
    val isMusicMode: StateFlow<Boolean> = _isMusicMode.asStateFlow()

    private var currentOfflineJson: String? = null

    fun setMusicMode(isMusic: Boolean) {
        _isMusicMode.value = isMusic
    }

    fun setAvailableTracks(tracks: List<CaptionTrack>) {
        _availableTracks.value = tracks
    }

    fun selectTrack(track: CaptionTrack?) {
        _selectedTrack.value = track
        _selectedLanguageCode.value = track?.languageTag
        if (track == null) {
            currentFetchJob?.cancel()
            currentTransliterationJob?.cancel()
            _captions.value = emptyList()
        }
    }

    fun loadSubtitles(subtitlesJson: String?, autoTranslate: Boolean) {
        _isError.value = false
        if (subtitlesJson.isNullOrBlank()) {
            _captions.value = emptyList()
            return
        }
        try {
            val parsed = parseSubtitlesJson(subtitlesJson)
            _captions.value = parsed
            if (autoTranslate) {
                detectAndTranslateCaptions(_captions.value.toList())
            }
        } catch (e: Exception) {
            Log.e("LiveCaptionsManager", "Failed to parse JSON subtitles", e)
            _captions.value = emptyList()
        }
    }

    private fun extractLyricsFromDescription(description: String): List<String> {
        val lowerDesc = description.lowercase()
        var index = lowerDesc.indexOf("lyrics :")
        if (index == -1) index = lowerDesc.indexOf("lyrics:")
        if (index == -1) index = lowerDesc.indexOf("lyrics\n")
            
        if (index != -1) {
            val substring = description.substring(index)
            val lines = substring.lines().drop(1) // drop the "lyrics:" line
            
            val result = mutableListOf<String>()
            var emptyCount = 0
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) {
                    emptyCount++
                    if (emptyCount >= 3) break // Assume end of lyrics if 3 empty lines
                    result.add("")
                } else {
                    emptyCount = 0
                    // stop if line looks like a promo/link
                    if (trimmed.startsWith("http") || trimmed.lowercase().contains("subscribe") || trimmed.lowercase().contains("follow")) {
                        break
                    }
                    result.add(trimmed)
                }
            }
            
            // Remove trailing empty lines
            while (result.isNotEmpty() && result.last().isEmpty()) {
                result.removeAt(result.lastIndex)
            }
            
            return result
        }
        return emptyList()
    }

    private fun detectAndTranslateCaptions(lines: List<CaptionLine3>) {
        currentTransliterationJob?.cancel()
        currentTransliterationJob = scope.launch(Dispatchers.IO) {
            try {
                if (lines.isEmpty()) return@launch
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    _captions.value = lines
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LiveCaptionsManager", "Caption update failed: ${e.message}")
            }
        }
    }
    private fun parseLrc(lrcText: String): List<CaptionLine3> {
        val lines = mutableListOf<CaptionLine3>()
        val regex = Regex("\\[(\\d+):(\\d+)\\.(\\d+)\\](.*)")
        lrcText.split("\n").forEach { line ->
            val match = regex.find(line.trim())
            if (match != null) {
                val min = match.groupValues[1].toLongOrNull() ?: return@forEach
                val sec = match.groupValues[2].toLongOrNull() ?: return@forEach
                val ms = match.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                val text = match.groupValues[4].trim()
                val start = (min * 60 + sec) * 1000 + ms
                lines.add(CaptionLine3(start, start + 3000, text, null, null))
            }
        }
        // Smoothly adjust end timestamps based on next lines
        return lines.mapIndexed { index, item ->
            val end = if (index < lines.size - 1) lines[index + 1].startMillis else item.startMillis + 4000
            item.copy(endMillis = end)
        }
    }

    private fun parseSubtitlesJson(json: String): List<CaptionLine3> {
        val list = mutableListOf<CaptionLine3>()
        try {
            val root = JSONObject(json)
            val array = root.optJSONArray("events") ?: return emptyList()
            for (i in 0 until array.length()) {
                val event = array.optJSONObject(i) ?: continue
                val start = event.optLong("tStartMs", 0L).coerceAtLeast(0L)
                val duration = event.optLong("dDurationMs", 0L).coerceAtLeast(0L)
                val segments = event.optJSONArray("segs")
                if (segments != null) {
                    val textBuilder = StringBuilder()
                    for (j in 0 until segments.length()) {
                        val seg = segments.optJSONObject(j) ?: continue
                        textBuilder.append(seg.optString("utf8", ""))
                    }
                    val text = textBuilder.toString().trim()
                    if (text.isNotEmpty() && text != "\n") {
                        val end = if (duration > 0) start + duration else start + 3500L
                        val safeEnd = maxOf(start + 1500L, end)
                        list.add(CaptionLine3(start, safeEnd, text, null, null))
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("LiveCaptionsManager", "Error parsing json3 subtitles", e)
        }
        return list
    }

    private fun parseVttOrSrt(text: String): List<CaptionLine3> {
        val lines = mutableListOf<CaptionLine3>()
        val regex = Regex("(\\d{1,2}:\\d{2}(?::\\d{2})?[.,]\\d{3})\\s*-->\\s*(\\d{1,2}:\\d{2}(?::\\d{2})?[.,]\\d{3})")
        val matches = regex.findAll(text).toList()
        for (i in matches.indices) {
            val match = matches[i]
            val start = parseTime(match.groupValues[1])
            var end = parseTime(match.groupValues[2])
            if (end <= start) end = start + 3500L
            val textStartIndex = match.range.last + 1
            val textEndIndex = if (i + 1 < matches.size) matches[i+1].range.first else text.length
            
            var content = text.substring(textStartIndex, textEndIndex)
                .lines()
                .filter { it.isNotBlank() && !it.trim().matches(Regex("^\\d+$")) && !it.trim().startsWith("WEBVTT") && !it.trim().startsWith("Kind:") && !it.trim().startsWith("Language:") }
                .joinToString("\n")
                .replace(Regex("<[^>]*>"), "")
                .trim()
                
            if (content.isNotEmpty()) {
                lines.add(CaptionLine3(start, end, content, null, null))
            }
        }
        return lines
    }

    private fun parseTime(timeStr: String): Long {
        val clean = timeStr.replace(",", ".")
        val parts = clean.split(":")
        if (parts.isEmpty()) return 0L
        var h = 0L
        var m = 0L
        val sAndMs = parts.last().split(".")
        val s = sAndMs.firstOrNull()?.toLongOrNull() ?: 0L
        val ms = if (sAndMs.size > 1) sAndMs[1].padEnd(3, '0').take(3).toLongOrNull() ?: 0L else 0L

        if (parts.size == 3) {
            h = parts[0].toLongOrNull() ?: 0L
            m = parts[1].toLongOrNull() ?: 0L
        } else if (parts.size == 2) {
            m = parts[0].toLongOrNull() ?: 0L
        }
        return (h * 3600000 + m * 60000 + s * 1000 + ms).coerceAtLeast(0L)
    }

    private fun parseTtmlTimeMs(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return try {
            when {
                trimmed.endsWith("ms", ignoreCase = true) ->
                    trimmed.dropLast(2).trim().toDoubleOrNull()?.toLong()
                trimmed.endsWith("s", ignoreCase = true) ->
                    ((trimmed.dropLast(1).trim().toDoubleOrNull() ?: return null) * 1000.0).toLong()
                trimmed.contains(":") -> parseTime(trimmed)
                else -> ((trimmed.toDoubleOrNull() ?: return null) * 1000.0).toLong()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeXmlText(rawBody: String): String {
        val withLineBreaks = rawBody.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        var content = withLineBreaks.replace(Regex("<[^>]*>"), "").trim()
        content = content
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&#x27;", "'")
            .replace("&amp;apos;", "'")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
        return android.text.Html.fromHtml(content, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
    }

    private fun parseXml(xmlText: String): List<CaptionLine3> {
        val lines = mutableListOf<CaptionLine3>()
        try {
            val textTagRegex = Regex("<text\\b([^>]*)>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
            val startSecRegex = Regex("start=\"([\\d.]+)\"")
            val durSecRegex = Regex("dur=\"([\\d.]+)\"")

            var hasMatches = false
            textTagRegex.findAll(xmlText).forEach { match ->
                hasMatches = true
                val attrs = match.groupValues[1]
                val body = match.groupValues[2]
                val startMatch = startSecRegex.find(attrs)
                if (startMatch != null) {
                    val startSec = startMatch.groupValues[1].toDoubleOrNull() ?: 0.0
                    val durSec = durSecRegex.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: 3.5
                    val content = decodeXmlText(body)
                    if (content.isNotEmpty()) {
                        val start = (startSec * 1000).toLong()
                        val end = maxOf(start + 1500L, ((startSec + durSec) * 1000).toLong())
                        lines.add(CaptionLine3(start, end, content, null, null))
                    }
                }
            }
            if (hasMatches && lines.isNotEmpty()) return lines

            val pTagRegex = Regex("<p\\b([^>]*)>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
            val tRegex = Regex("\\bt=\"([\\d]+)\"")
            val dRegex = Regex("\\bd=\"([\\d]+)\"")
            val beginRegex = Regex("\\bbegin=\"([^\"]+)\"")
            val endRegex = Regex("\\bend=\"([^\"]+)\"")
            val durAttrRegex = Regex("\\bdur=\"([^\"]+)\"")
            pTagRegex.findAll(xmlText).forEach { match ->
                val attrs = match.groupValues[1]
                val body = match.groupValues[2]
                val tMatch = tRegex.find(attrs)
                val beginMatch = beginRegex.find(attrs)
                if (tMatch != null) {
                    val startMs = tMatch.groupValues[1].toLongOrNull() ?: 0L
                    val durMs = dRegex.find(attrs)?.groupValues?.get(1)?.toLongOrNull() ?: 3500L
                    val content = decodeXmlText(body)
                    if (content.isNotEmpty()) {
                        val end = maxOf(startMs + 1500L, startMs + durMs)
                        lines.add(CaptionLine3(startMs, end, content, null, null))
                    }
                } else if (beginMatch != null) {
                    val startMs = parseTtmlTimeMs(beginMatch.groupValues[1]) ?: 0L
                    val explicitEndMs = endRegex.find(attrs)?.groupValues?.get(1)?.let { parseTtmlTimeMs(it) }
                    val durMs = durAttrRegex.find(attrs)?.groupValues?.get(1)?.let { parseTtmlTimeMs(it) } ?: 3500L
                    val endMs = explicitEndMs?.takeIf { it > startMs } ?: maxOf(startMs + 1500L, startMs + durMs)
                    val content = decodeXmlText(body)
                    if (content.isNotEmpty()) {
                        lines.add(CaptionLine3(startMs, endMs, content, null, null))
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("LiveCaptionsManager", "Error parsing XML subtitles", e)
        }
        return lines
    }

    private fun parseSubtitleContent(rawContent: String?): List<CaptionLine3> {
        val content = rawContent?.trim().orEmpty()
        if (content.isEmpty()) return emptyList()
        return try {
            when {
                content.startsWith("{") -> parseSubtitlesJson(content)
                content.startsWith("WEBVTT") || content.contains("-->") -> parseVttOrSrt(content)
                content.startsWith("<?xml") || content.startsWith("<") -> parseXml(content)
                else -> emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .header("Accept", "*/*")
                .build()
            chain.proceed(request)
        }
        .build()

    private suspend fun fetchAndParseSubtitlesDirect(rawUrl: String): List<CaptionLine3> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (rawUrl.isBlank()) return@withContext emptyList()

        val urlsToTry = mutableListOf<String>()
        val json3Url = when {
            rawUrl.contains("fmt=") -> rawUrl.replace(Regex("fmt=[^&]*"), "fmt=json3")
            rawUrl.contains("?") -> "$rawUrl&fmt=json3"
            else -> "$rawUrl?fmt=json3"
        }
        urlsToTry.add(json3Url)

        val vttUrl = when {
            rawUrl.contains("fmt=") -> rawUrl.replace(Regex("fmt=[^&]*"), "fmt=vtt")
            rawUrl.contains("?") -> "$rawUrl&fmt=vtt"
            else -> "$rawUrl?fmt=vtt"
        }
        urlsToTry.add(vttUrl)

        val srv1Url = when {
            rawUrl.contains("fmt=") -> rawUrl.replace(Regex("fmt=[^&]*"), "fmt=srv1")
            rawUrl.contains("?") -> "$rawUrl&fmt=srv1"
            else -> "$rawUrl?fmt=srv1"
        }
        urlsToTry.add(srv1Url)
        urlsToTry.add(rawUrl)

        for (targetUrl in urlsToTry.distinct()) {
            try {
                val body = org.schabi.newpipe.extractor.NewPipe.getDownloader()
                    .get(targetUrl, org.schabi.newpipe.extractor.localization.Localization.DEFAULT)
                    .responseBody()
                val parsed = parseSubtitleContent(body)
                if (parsed.isNotEmpty()) return@withContext parsed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fallback to OkHttp below
            }

            try {
                val request = okhttp3.Request.Builder()
                    .url(targetUrl)
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string()
                        val parsed = parseSubtitleContent(body)
                        if (parsed.isNotEmpty()) return@withContext parsed
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LiveCaptionsManager", "Fetch failed for $targetUrl: ${e.message}")
            }
        }

        emptyList()
    }

    private suspend fun tryFallbackLyrics(artist: String, title: String, description: String?, expectedLang: String? = null, context: android.content.Context? = null, videoId: String? = null) {
        val lyrics = com.videhub.audio.LyricsManager.getLyrics(title, artist, 0L, emptyList(), description, context, videoId)
        if (lyrics != null && lyrics.lines.isNotEmpty()) {
            val lines = lyrics.lines.map { 
                CaptionLine3(it.timeMs, if (it.timeMs < Long.MAX_VALUE - 1000) it.timeMs + 3000 else Long.MAX_VALUE, it.text)
            }
            _captions.value = lines
            _isError.value = false
            detectAndTranslateCaptions(_captions.value.toList())
        } else {
            _isError.value = true
        }
    }

    
    suspend fun downloadAndSaveCaptions(context: android.content.Context, videoId: String, nativeUrl: String?, englishUrl: String?, artist: String, title: String, description: String?, subtitlesJson: String? = null): String? {
        try {
            val allParsed = mutableMapOf<String, List<CaptionLine3>>()

            if (!subtitlesJson.isNullOrBlank()) {
                try {
                    val arr = org.json.JSONArray(subtitlesJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val u = obj.optString("url", "")
                        val tag = obj.optString("languageTag", "")
                        val isAuto = obj.optBoolean("isAutoGenerated", false)
                        val key = if (isAuto) "$tag-auto" else tag
                        
                        if (u.isNotBlank() && tag.isNotBlank() && !allParsed.containsKey(key)) {
                            var p: List<CaptionLine3> = emptyList()
                            val formatsToTry = listOf("json3", "vtt", "")
                            for (fmt in formatsToTry) {
                                var urlToFetch = u
                                if (urlToFetch.contains("youtube.com") || urlToFetch.contains("timedtext")) {
                                    if (fmt.isNotEmpty()) {
                                        urlToFetch = when {
                                            urlToFetch.contains("fmt=") -> urlToFetch.replace(Regex("fmt=[^&]*"), "fmt=$fmt")
                                            urlToFetch.contains("?") -> "$urlToFetch&fmt=$fmt"
                                            else -> "$urlToFetch?fmt=$fmt"
                                        }
                                    }
                                }
                                val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    try {
                                        org.schabi.newpipe.extractor.NewPipe.getDownloader().get(urlToFetch, org.schabi.newpipe.extractor.localization.Localization.DEFAULT).responseBody()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        try {
                                            val request = okhttp3.Request.Builder().url(urlToFetch).header("User-Agent", "Mozilla/5.0").build()
                                            client.newCall(request).execute().use { resp ->
                                                if (resp.isSuccessful) resp.body?.string() else null
                                            }
                                        } catch (inner: CancellationException) {
                                            throw inner
                                        } catch (_: Exception) {
                                            null
                                        }
                                    }
                                }
                                if (json != null) {
                                    p = parseSubtitleContent(json)
                                    if (p.isNotEmpty()) break
                                }
                            }
                            if (p.isNotEmpty()) {
                                allParsed[key] = p
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LiveCaptionsManager", "Failed parsing subtitle track list: ${e.message}")
                }
            }

            var lrclibParsed: List<CaptionLine3> = emptyList()
            if (allParsed.isEmpty()) {
                lrclibParsed = getLrclibCaptions(artist, title, description, context, videoId)
            }

            if (allParsed.isNotEmpty() || lrclibParsed.isNotEmpty()) {
                val finalObj = org.json.JSONObject()
                
                if (allParsed.isNotEmpty()) {
                    for ((k, parsed) in allParsed) {
                        val jsonArray = org.json.JSONArray()
                        for (line in parsed) {
                            val obj = org.json.JSONObject()
                            obj.put("startMillis", line.startMillis)
                            obj.put("endMillis", line.endMillis)
                            obj.put("nativeText", line.nativeText)
                            line.romanizedText?.let { obj.put("romanizedText", it) }
                            line.englishText?.let { obj.put("englishText", it) }
                            jsonArray.put(obj)
                        }
                        finalObj.put(k, jsonArray)
                    }
                } else if (lrclibParsed.isNotEmpty()) {
                    val jsonArray = org.json.JSONArray()
                    for (line in lrclibParsed) {
                        val obj = org.json.JSONObject()
                        obj.put("startMillis", line.startMillis)
                        obj.put("endMillis", line.endMillis)
                        obj.put("nativeText", line.nativeText)
                        line.romanizedText?.let { obj.put("romanizedText", it) }
                        line.englishText?.let { obj.put("englishText", it) }
                        jsonArray.put(obj)
                    }
                    finalObj.put("lrclib", jsonArray)
                }
                
                val lyricsJson = finalObj.toString()
                com.videhub.data.AppDatabase.getDatabase(context).savedLyricsDao().insertLyrics(
                    com.videhub.data.entity.SavedLyricsEntity(videoId, lyricsJson)
                )
                return lyricsJson
            }
        } catch (e: Exception) {
            android.util.Log.e("LiveCaptionsManager", "Failed to download and save captions", e)
        }
        return null
    }
    
    fun loadCaptionsFromDb(context: android.content.Context, videoId: String, lyricsJson: String? = null) {
        currentFetchJob?.cancel()
        currentTransliterationJob?.cancel()
        currentFetchJob = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        _isError.value = false
        _captions.value = emptyList()
        try {
            var finalJson = lyricsJson
            if (finalJson.isNullOrBlank()) {
                val downloaded = com.videhub.data.AppDatabase.getDatabase(context).downloadedVideoDao().getDownloadByFileName(videoId.substringAfterLast("/"))
                if (downloaded != null && !downloaded.lyrics.isNullOrBlank()) {
                    finalJson = downloaded.lyrics
                } else {
                    val entity = com.videhub.data.AppDatabase.getDatabase(context).savedLyricsDao().getLyrics(videoId)
                    if (entity != null) finalJson = entity.lyricsJson
                }
            }
            if (finalJson.isNullOrBlank()) {
                _captions.value = emptyList()
                return@launch
            }
            currentOfflineJson = finalJson
            
            var array: org.json.JSONArray? = null
            val finalTrimmed = finalJson.trim()
            if (finalTrimmed.startsWith("{")) {
                val obj = org.json.JSONObject(finalTrimmed)
                val keys = obj.keys()
                val keyList = mutableListOf<String>()
                val availableTracks = mutableListOf<CaptionTrack>()
                while (keys.hasNext()) {
                    val k = keys.next()
                    keyList.add(k)
                    val isAuto = k.endsWith("-auto")
                    val tag = if (isAuto) k.removeSuffix("-auto") else k
                    val loc = try { java.util.Locale(tag) } catch(e: Exception) { java.util.Locale.ENGLISH }
                    val dName = loc.getDisplayLanguage(loc).ifEmpty { tag }
                    availableTracks.add(CaptionTrack(url = "", displayName = dName, languageTag = tag, isAutoGenerated = isAuto))
                }
                _availableTracks.value = availableTracks

                val selectedKey = _selectedLanguageCode.value
                val bestKey = if (selectedKey != null) {
                    keyList.find { it == selectedKey } ?: keyList.find { it.startsWith(selectedKey) }
                } else null
                
                val fallbackKey = bestKey ?: keyList.find { it == "en" } ?: keyList.find { it.startsWith("en") } ?: keyList.firstOrNull()
                if (fallbackKey != null) {
                    array = obj.optJSONArray(fallbackKey)
                    val tag = if (fallbackKey.endsWith("-auto")) fallbackKey.removeSuffix("-auto") else fallbackKey
                    _selectedLanguageCode.value = tag
                    _selectedTrack.value = availableTracks.find { it.languageTag == tag && it.isAutoGenerated == fallbackKey.endsWith("-auto") }
                }
            } else if (finalTrimmed.startsWith("[")) {
                array = org.json.JSONArray(finalTrimmed)
            }

            if (array == null) {
                _captions.value = emptyList()
                return@launch
            }

            val list = mutableListOf<CaptionLine3>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val nativeText = obj.optString("nativeText", "")
                if (nativeText.isBlank()) continue
                val startMillis = obj.optLong("startMillis", 0L).coerceAtLeast(0L)
                val endMillis = obj.optLong("endMillis", startMillis + 3000L).coerceAtLeast(startMillis)
                val hasRom = obj.has("romanizedText") && !obj.isNull("romanizedText")
                val hasEng = obj.has("englishText") && !obj.isNull("englishText")
                list.add(CaptionLine3(
                    startMillis = startMillis,
                    endMillis = endMillis,
                    nativeText = nativeText,
                    romanizedText = if (hasRom) obj.optString("romanizedText", "").takeIf { it.isNotBlank() } else null,
                    englishText = if (hasEng) obj.optString("englishText", "").takeIf { it.isNotBlank() } else null
                ))
            }
            _captions.value = list
            _isError.value = false
            if (list.isNotEmpty() && list.any { it.romanizedText.isNullOrBlank() && it.englishText.isNullOrBlank() }) {
                detectAndTranslateCaptions(list)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("LiveCaptionsManager", "Failed to load captions from DB", e)
            _isError.value = true
        }
        }
    }

    private suspend fun getLrclibCaptions(artist: String, title: String, description: String?, context: android.content.Context? = null, videoId: String? = null): List<CaptionLine3> {
        val lyrics = com.videhub.audio.LyricsManager.getLyrics(title, artist, 0L, emptyList(), description, context, videoId)
        if (lyrics != null && lyrics.lines.isNotEmpty()) {
            return lyrics.lines.map { 
                CaptionLine3(it.timeMs, if (it.timeMs < Long.MAX_VALUE - 1000) it.timeMs + 3000 else Long.MAX_VALUE, it.text) 
            }
        }
        return emptyList()
    }

    fun clear() {
        currentFetchJob?.cancel()
        currentTransliterationJob?.cancel()
        _isError.value = false
        _captions.value = emptyList()
        _selectedTrack.value = null
        _selectedLanguageCode.value = null
        _availableTracks.value = emptyList()
    }

    private fun detectNativeLanguage(
        title: String,
        artist: String,
        availableTracks: List<CaptionTrack>
    ): String? {
        if (availableTracks.isEmpty()) return null
        val userLang = java.util.Locale.getDefault().language
        var matchingTrack = availableTracks.find {
            !it.isAutoGenerated && it.languageTag.startsWith(userLang, ignoreCase = true)
        } ?: availableTracks.find {
            it.isAutoGenerated && it.languageTag.startsWith(userLang, ignoreCase = true)
        } ?: availableTracks.find {
            !it.isAutoGenerated && it.languageTag.startsWith("en", ignoreCase = true)
        } ?: availableTracks.find {
            it.isAutoGenerated && it.languageTag.startsWith("en", ignoreCase = true)
        } ?: availableTracks.find { !it.isAutoGenerated } ?: availableTracks.firstOrNull()
        return matchingTrack?.url
    }

    fun fetchCaptions(
        selectedUrl: String?, 
        availableTracks: List<CaptionTrack>, 
        artist: String, 
        title: String, 
        description: String?, 
        isMusicMode: Boolean, 
        durationSeconds: Long = 0L,
        context: android.content.Context? = null,
        videoId: String? = null
    ) {
        currentFetchJob?.cancel()
        currentTransliterationJob?.cancel()
        currentFetchJob = scope.launch {
            _isError.value = false
            _captions.value = emptyList()

            var finalTrackUrl = selectedUrl
            if (finalTrackUrl == null && availableTracks.isNotEmpty()) {
                finalTrackUrl = detectNativeLanguage(title, artist, availableTracks)
            }
            
            val trackToUse = availableTracks.find { it.url == finalTrackUrl }
            _selectedTrack.value = trackToUse
            val urlToUse = finalTrackUrl ?: selectedUrl
            _selectedLanguageCode.value = trackToUse?.languageTag ?: extractLangFromUrl(urlToUse ?: "")

            // Parallel Execution: Fetch CC and Lyrics simultaneously
            val ccJob = async(Dispatchers.IO) {
                if (urlToUse.isNullOrBlank()) return@async emptyList<CaptionLine3>()
                try {
                    fetchAndParseSubtitlesDirect(urlToUse)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }

            // Only fetch LRCLIB lyrics if we don't have an explicit user-selected caption track
            val isExplicitUserTrack = selectedUrl != null
            val lyricsJob = if (isMusicMode && !isExplicitUserTrack) {
                async(Dispatchers.IO) {
                    com.videhub.audio.LyricsManager.getLyrics(title, artist, durationSeconds, emptyList(), description, context, videoId)
                }
            } else null

            // Wait for CC first as it is usually the fastest (Priority 1)
            val rawCC = ccJob.await()
            val parsedCC = rawCC.filter { line ->
                val text = line.nativeText.trim()
                text.isNotBlank() && (!isMusicMode || !com.videhub.audio.LyricsManager.isPureSoundAnnotation(text))
            }

            if (parsedCC.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    _captions.value = parsedCC
                    _isError.value = false
                }
                detectAndTranslateCaptions(parsedCC)
                // If user selected an explicit track or not music mode, do not override!
                if (!isMusicMode || isExplicitUserTrack) return@launch
            }

            // Now wait for High-Fidelity Lyrics (Priority 2)
            if (lyricsJob != null) {
                val highFidLyrics = lyricsJob.await()
                if (highFidLyrics != null && highFidLyrics.lines.isNotEmpty()) {
                    val lines = highFidLyrics.lines.map { 
                        CaptionLine3(it.timeMs, if (it.timeMs < Long.MAX_VALUE - 1000) it.timeMs + 3000 else Long.MAX_VALUE, it.text)
                    }
                    withContext(Dispatchers.Main) {
                        _captions.value = lines
                        _isError.value = false
                    }
                    detectAndTranslateCaptions(lines)
                    return@launch
                }
            }

            // Final fallbacks if still empty (only for music mode or when no explicit video subtitle track was chosen)
            if (_captions.value.isEmpty() && (isMusicMode || !isExplicitUserTrack)) {
                tryFallbackLyrics(artist, title, description, extractLangFromUrl(urlToUse ?: ""), context, videoId)
            } else if (_captions.value.isEmpty()) {
                _isError.value = true
            }
        }
    }

    fun cancelCurrentTrack() {
        currentFetchJob?.cancel()
        currentTransliterationJob?.cancel()
    }

    fun release() {
        cancelCurrentTrack()
        // scope.cancel() // Don't cancel the singleton scope
    }

    private fun extractLangFromUrl(url: String): String? {
        val uri = android.net.Uri.parse(url)
        return uri.getQueryParameter("lang") ?: uri.getQueryParameter("tlang")
    }

    private fun isTextInExpectedScript(text: String, langCode: String): Boolean {
        // Fast sanity check for script mismatch based on common unicode blocks
        return when (langCode) {
            "hi", "mr", "ne" -> text.any { it.code in 0x0900..0x097F } // Devanagari
            "gu" -> text.any { it.code in 0x0A80..0x0AFF } // Gujarati
            "pa" -> text.any { it.code in 0x0A00..0x0A7F } // Gurmukhi
            "bn", "as" -> text.any { it.code in 0x0980..0x09FF } // Bengali
            "ta" -> text.any { it.code in 0x0B80..0x0BFF } // Tamil
            "te" -> text.any { it.code in 0x0C00..0x0C7F } // Telugu
            "kn" -> text.any { it.code in 0x0C80..0x0CFF } // Kannada
            "ml" -> text.any { it.code in 0x0D00..0x0D7F } // Malayalam
            "si" -> text.any { it.code in 0x0D80..0x0DFF } // Sinhala
            "th" -> text.any { it.code in 0x0E00..0x0E7F } // Thai
            "lo" -> text.any { it.code in 0x0E80..0x0EFF } // Lao
            "my" -> text.any { it.code in 0x1000..0x109F } // Myanmar
            "ka" -> text.any { it.code in 0x10A0..0x10FF } // Georgian
            "km" -> text.any { it.code in 0x1780..0x17FF } // Khmer
            "ar", "fa", "ur", "ps" -> text.any { it.code in 0x0600..0x06FF } // Arabic
            "he" -> text.any { it.code in 0x0590..0x05FF } // Hebrew
            "ja" -> text.any { it.code in 0x3040..0x309F || it.code in 0x30A0..0x30FF || it.code in 0x4E00..0x9FFF } // Hiragana/Katakana/Kanji
            "zh", "zh-CN", "zh-TW" -> text.any { it.code in 0x4E00..0x9FFF } // CJK
            "ko" -> text.any { it.code in 0xAC00..0xD7AF || it.code in 0x1100..0x11FF } // Hangul
            "el" -> text.any { it.code in 0x0370..0x03FF } // Greek
            "ru", "uk", "be", "bg", "sr", "mk" -> text.any { it.code in 0x0400..0x04FF } // Cyrillic
            "hy" -> text.any { it.code in 0x0530..0x058F } // Armenian
            "en", "es", "fr", "de", "it", "pt", "nl", "sv", "da", "no", "fi", "tr", "id", "ms", "vi", "pl", "cs", "hu", "ro", "sk", "sl", "hr" -> 
                text.any { it.code in 0x0000..0x024F } // Latin Extended
            else -> true // Unknown language -> skip script check
        }
    }

    fun switchOfflineTrack(track: CaptionTrack) {
        val finalJson = currentOfflineJson ?: return
        try {
            val finalTrimmed = finalJson.trim()
            if (finalTrimmed.startsWith("{")) {
                val obj = org.json.JSONObject(finalTrimmed)
                val key = if (track.isAutoGenerated) "${track.languageTag}-auto" else track.languageTag
                val array = obj.optJSONArray(key) ?: obj.optJSONArray(track.languageTag)
                if (array != null) {
                    val list = mutableListOf<CaptionLine3>()
                    for (i in 0 until array.length()) {
                        val o = array.optJSONObject(i) ?: continue
                        val nativeText = o.optString("nativeText", "")
                        if (nativeText.isBlank()) continue
                        val startMillis = o.optLong("startMillis", 0L).coerceAtLeast(0L)
                        val endMillis = o.optLong("endMillis", startMillis + 3000L).coerceAtLeast(startMillis)
                        list.add(CaptionLine3(
                            startMillis = startMillis,
                            endMillis = endMillis,
                            nativeText = nativeText,
                            romanizedText = if (o.has("romanizedText") && !o.isNull("romanizedText")) o.optString("romanizedText", "").takeIf { it.isNotBlank() } else null,
                            englishText = if (o.has("englishText") && !o.isNull("englishText")) o.optString("englishText", "").takeIf { it.isNotBlank() } else null
                        ))
                    }
                    _captions.value = list
                    _selectedLanguageCode.value = track.languageTag
                    _selectedTrack.value = track
                    if (list.isNotEmpty() && list.any { it.romanizedText.isNullOrBlank() && it.englishText.isNullOrBlank() }) {
                        detectAndTranslateCaptions(list)
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("LiveCaptionsManager", "Failed to switch offline track", e)
        }
    }
}
