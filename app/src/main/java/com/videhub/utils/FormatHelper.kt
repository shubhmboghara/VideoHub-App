package com.videhub.utils

import java.util.concurrent.ConcurrentHashMap

object FormatHelper {
    private const val MAX_CACHE_ENTRIES = 500
    private val titleCache = ConcurrentHashMap<String, String>()
    private val countCache = ConcurrentHashMap<Long, String>()
    private val subCountCache = ConcurrentHashMap<Long, String>()

    private val spacesRegex = Regex("\\s+")

    private inline fun <K, V> getOrPutBounded(
        cache: ConcurrentHashMap<K, V>,
        key: K,
        compute: () -> V
    ): V {
        cache[key]?.let { return it }
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        val computed = compute()
        cache[key] = computed
        return computed
    }

    fun cleanDisplayTitle(rawTitle: String): String {
        return getOrPutBounded(titleCache, rawTitle) {
            rawTitle
                .replace("_", " ")  // underscores -> spaces
                .replace(spacesRegex, " ") // collapse multiple spaces
                .trim()
        }
    }

    fun formatCount(count: Long): String {
        if (count < 0) return ""
        if (count < 1_000) return count.toString()
        val formatFn = { value: Double, suffix: String ->
            when {
                suffix == "k" && value >= 10.0 -> String.format(java.util.Locale.US, "%.0f", value) + suffix
                suffix == "m" && value >= 100.0 -> String.format(java.util.Locale.US, "%.0f", value) + suffix
                suffix == "b" && value >= 100.0 -> String.format(java.util.Locale.US, "%.0f", value) + suffix
                else -> {
                    val str = String.format(java.util.Locale.US, "%.1f", value)
                    if (str.endsWith(".0")) {
                        str.substringBefore(".") + suffix
                    } else {
                        str + suffix
                    }
                }
            }
        }
        return getOrPutBounded(countCache, count) {
            when {
                count >= 1_000_000_000 -> formatFn(count / 1_000_000_000.0, "b")
                count >= 1_000_000 -> formatFn(count / 1_000_000.0, "m")
                count >= 1_000 -> formatFn(count / 1_000.0, "k")
                else -> count.toString()
            }
        }
    }

    fun formatSubscriberCount(count: Long): String {
        if (count < 0) return ""
        return getOrPutBounded(subCountCache, count) {
            val countText = formatCount(count)
            if (count == 1L) "$countText subscriber" else "$countText subscribers"
        }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return "0:00"
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainingSeconds = seconds % 60
        return if (hours > 0) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, remainingSeconds)
        } else {
            String.format(java.util.Locale.US, "%d:%02d", minutes, remainingSeconds)
        }
    }

    fun formatDate(dateString: String?): String {
        if (dateString.isNullOrBlank()) return ""
        if (!dateString.contains("T") && !dateString.startsWith("DateWrapper")) {
            return dateString
        }
        return try {
            var isoString = dateString
            if (dateString.startsWith("DateWrapper{instant=")) {
                isoString = dateString.substringAfter("instant=").substringBefore(",").trimEnd('}')
            }
            val instant = java.time.Instant.parse(isoString)
            val now = java.time.Instant.now()
            val diff = java.time.Duration.between(instant, now)
            val seconds = diff.seconds

            when {
                seconds < 60 -> "just now"
                seconds < 3600 -> {
                    val mins = seconds / 60
                    if (mins == 1L) "1 minute ago" else "$mins minutes ago"
                }
                seconds < 86400 -> {
                    val hours = seconds / 3600
                    if (hours == 1L) "1 hour ago" else "$hours hours ago"
                }
                seconds < 2592000 -> {
                    val days = seconds / 86400
                    if (days == 1L) "1 day ago" else "$days days ago"
                }
                seconds < 31536000 -> {
                    val months = seconds / 2592000
                    if (months == 1L) "1 month ago" else "$months months ago"
                }
                else -> {
                    val years = seconds / 31536000
                    if (years == 1L) "1 year ago" else "$years years ago"
                }
            }
        } catch (_: Exception) {
            dateString
        }
    }
}
