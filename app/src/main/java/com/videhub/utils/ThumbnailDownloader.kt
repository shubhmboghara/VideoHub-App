package com.videhub.utils

import android.content.Context
import com.videhub.ui.screens.extractYouTubeId
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ThumbnailDownloader {
    private fun sanitizeFileKey(rawId: String): String {
        val cleaned = rawId.replace(Regex("[^a-zA-Z0-9\\-_]"), "_").trim('_')
        if (cleaned.isBlank()) return ""
        return if (cleaned.length > 80) {
            "${cleaned.take(64)}_${rawId.hashCode().toUInt().toString(16)}"
        } else {
            cleaned
        }
    }

    private fun resolveConfinedFile(thumbnailsDir: File, fileName: String): File? {
        val candidate = File(thumbnailsDir, fileName)
        return try {
            val baseCanonical = thumbnailsDir.canonicalPath
            val targetCanonical = candidate.canonicalPath
            if (targetCanonical.startsWith(baseCanonical + File.separator)) candidate else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadThumbnail(context: Context, videoId: String, urlString: String?): String? {
        val safeVideoId = sanitizeFileKey(videoId)
        if (safeVideoId.isBlank()) return urlString

        return withContext(Dispatchers.IO) {
            try {
                val thumbnailsDir = File(context.filesDir, "thumbnails")
                if (!thumbnailsDir.exists()) {
                    thumbnailsDir.mkdirs()
                }
                
                val file = resolveConfinedFile(thumbnailsDir, "${safeVideoId}.jpg") ?: return@withContext urlString
                if (file.exists() && file.length() > 0L) {
                    return@withContext "file://${file.absolutePath}"
                }

                // Check provided urlString
                var targetUrl: String? = urlString?.trim()
                if (!targetUrl.isNullOrBlank() && (targetUrl.startsWith("file://") || targetUrl.startsWith("/"))) {
                    val cleanPath = targetUrl.removePrefix("file://")
                    val existingFile = File(cleanPath)
                    if (existingFile.exists() && existingFile.isFile && existingFile.length() > 0L) {
                        return@withContext "file://${existingFile.absolutePath}"
                    }
                    // Local file path is dead/invalid, wipe targetUrl to trigger online/YouTube fallback
                    targetUrl = null
                }

                if (targetUrl.isNullOrBlank()) {
                    val ytId = extractYouTubeId(videoId) ?: extractYouTubeId(urlString)
                    targetUrl = if (!ytId.isNullOrBlank()) "https://i.ytimg.com/vi/$ytId/hqdefault.jpg" else null
                }

                if (targetUrl.isNullOrBlank()) return@withContext null

                val httpsUrlString = targetUrl.replace("http://", "https://")
                val url = URL(httpsUrlString)
                val connection = url.openConnection()
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                try {
                    connection.getInputStream().use { input ->
                        FileOutputStream(file).use { output ->
                            input.copyTo(output)
                        }
                    }
                } finally {
                    (connection as? HttpURLConnection)?.disconnect()
                }
                
                if (file.exists() && file.length() > 0L) {
                    return@withContext "file://${file.absolutePath}"
                }
                
                urlString
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Retry with YouTube high quality default thumbnail URL
                val ytId = extractYouTubeId(videoId) ?: extractYouTubeId(urlString)
                if (!ytId.isNullOrBlank()) {
                    try {
                        val thumbnailsDir = File(context.filesDir, "thumbnails")
                        if (!thumbnailsDir.exists()) thumbnailsDir.mkdirs()
                        val file = resolveConfinedFile(thumbnailsDir, "${safeVideoId}.jpg") ?: return@withContext urlString
                        val ytUrl = "https://i.ytimg.com/vi/$ytId/hqdefault.jpg"
                        val conn = URL(ytUrl).openConnection()
                        conn.connectTimeout = 10000
                        conn.readTimeout = 10000
                        try {
                            conn.getInputStream().use { input ->
                                FileOutputStream(file).use { output ->
                                    input.copyTo(output)
                                }
                            }
                        } finally {
                            (conn as? HttpURLConnection)?.disconnect()
                        }
                        if (file.exists() && file.length() > 0L) {
                            return@withContext "file://${file.absolutePath}"
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {}
                }
                urlString
            }
        }
    }
}
