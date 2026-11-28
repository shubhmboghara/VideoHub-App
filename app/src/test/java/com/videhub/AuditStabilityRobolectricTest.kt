package com.videhub

import android.net.Uri
import com.videhub.extractor.ProxyConfig
import com.videhub.extractor.ProxyManager
import com.videhub.navigation.Screen
import com.videhub.service.MediaSessionManager
import com.videhub.ui.theme.AppFontFamily
import com.videhub.ui.theme.AppThemeMode
import com.videhub.ui.theme.AppTypography
import com.videhub.ui.theme.ThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuditStabilityRobolectricTest {

    @Test
    fun `Screen Player createRoute properly URI-encodes query parameters with reserved characters`() {
        val rawUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123&t=42s"
        val rawTitle = "Best Song #1 / 100% Live & Acoustic?"
        val rawThumb = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=-oaymwEc&rs=ABC"

        val route = Screen.Player.createRoute(
            videoUrl = rawUrl,
            title = rawTitle,
            thumbnailUrl = rawThumb,
            isMusicMode = true,
            isFullscreen = true
        )

        val parsed = Uri.parse("app://host/$route")
        assertEquals(rawUrl, parsed.getQueryParameter("videoUrl"))
        assertEquals(rawTitle, parsed.getQueryParameter("title"))
        assertEquals(rawThumb, parsed.getQueryParameter("thumbnailUrl"))
        assertEquals("true", parsed.getQueryParameter("isMusicMode"))
        assertEquals("true", parsed.getQueryParameter("isFullscreen"))
    }

    @Test
    fun `ThemeManager resolveIsDark accurately reflects SYSTEM LIGHT and DARK modes`() {
        assertTrue(ThemeManager.resolveIsDark(AppThemeMode.SYSTEM, systemInDark = true))
        assertFalse(ThemeManager.resolveIsDark(AppThemeMode.SYSTEM, systemInDark = false))
        assertFalse(ThemeManager.resolveIsDark(AppThemeMode.LIGHT, systemInDark = true))
        assertFalse(ThemeManager.resolveIsDark(AppThemeMode.LIGHT, systemInDark = false))
        assertTrue(ThemeManager.resolveIsDark(AppThemeMode.DARK, systemInDark = false))
        assertTrue(ThemeManager.resolveIsDark(AppThemeMode.DARK, systemInDark = true))
    }

    @Test
    fun `ProxyManager caches OkHttpClient per proxy configuration instead of leaking pools`() {
        val direct1 = ProxyManager.buildClient(null)
        val direct2 = ProxyManager.buildClient(null)
        assertSame("Direct OkHttpClient must be reused", direct1, direct2)

        val cfgA = ProxyConfig("10.0.0.1", 8080, Proxy.Type.HTTP)
        val cfgB = ProxyConfig("10.0.0.2", 8080, Proxy.Type.HTTP)
        val proxyA1 = ProxyManager.buildClient(cfgA)
        val proxyA2 = ProxyManager.buildClient(cfgA)
        val proxyB = ProxyManager.buildClient(cfgB)

        assertSame("Identical proxy config should reuse OkHttpClient", proxyA1, proxyA2)
        assertNotSame("Different proxy config should build a distinct OkHttpClient", proxyA1, proxyB)
    }

    @Test
    fun `MediaSessionManager peekSession does not eagerly create session when released`() {
        MediaSessionManager.release()
        assertNull(MediaSessionManager.peekSession())
    }

    @Test
    fun `AppTypography uses custom bundled Inter font family`() {
        assertNotNull(AppFontFamily)
        assertSame(AppFontFamily, AppTypography.bodyLarge.fontFamily)
        assertSame(AppFontFamily, AppTypography.titleLarge.fontFamily)
        assertSame(AppFontFamily, AppTypography.labelMedium.fontFamily)
    }

    @Test
    fun `QueueManager setQueue deduplicates duplicate IDs to prevent Compose LazyColumn key crashes`() {
        QueueManager.clear()
        val item1 = PlayQueueItem(url = "https://youtu.be/abc123", title = "Song A", uploaderName = "Artist", thumbnailUrl = "")
        val dup = PlayQueueItem(url = "https://youtu.be/abc123", title = "Song A Copy", uploaderName = "Artist", thumbnailUrl = "")
        val item2 = PlayQueueItem(url = "https://youtu.be/xyz789", title = "Song B", uploaderName = "Artist", thumbnailUrl = "")

        QueueManager.setQueue(listOf(item1, dup, item2))
        assertEquals(2, QueueManager.queue.value.size)
        assertEquals(listOf("https://youtu.be/abc123", "https://youtu.be/xyz789"), QueueManager.queue.value.map { it.id })
        QueueManager.clear()
    }

    @Test
    fun `LyricsManager parseLrc safely parses 1 2 and 3 digit milliseconds and ignores malformed timestamps`() {
        val sample = """
            [ti:Test Track]
            [00:01.5]Half second line
            [00:02.25]Quarter second line
            [00:03.125]Millisecond line
            [99:99.999]Valid high timestamp
            [bad:line]Malformed line should not crash
        """.trimIndent()

        val parsed = com.videhub.audio.LyricsManager.parseLrc(sample)
        assertEquals(4, parsed.size)
        assertEquals(1500L, parsed[0].timeMs)
        assertEquals(2250L, parsed[1].timeMs)
        assertEquals(3125L, parsed[2].timeMs)
    }

    @Test
    fun `ProxyManager falls back to direct client when proxy port is invalid`() {
        val direct = ProxyManager.buildClient(null)
        val invalidZero = ProxyManager.buildClient(ProxyConfig("10.0.0.1", 0, Proxy.Type.HTTP))
        val invalidHigh = ProxyManager.buildClient(ProxyConfig("10.0.0.1", 70000, Proxy.Type.HTTP))
        assertSame(direct, invalidZero)
        assertSame(direct, invalidHigh)
    }

    @Test
    fun `isSafeExternalUrl allows http and https while rejecting unsafe schemes`() {
        assertTrue(com.videhub.ui.components.isSafeExternalUrl("https://www.youtube.com/watch?v=abc"))
        assertTrue(com.videhub.ui.components.isSafeExternalUrl("http://example.com/page"))
        assertFalse(com.videhub.ui.components.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(com.videhub.ui.components.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(com.videhub.ui.components.isSafeExternalUrl("content://com.videhub.ovaqqj.provider/secret"))
        assertFalse(com.videhub.ui.components.isSafeExternalUrl("intent://scan/#Intent;end"))
        assertFalse(com.videhub.ui.components.isSafeExternalUrl(""))
    }

    @Test
    fun `EqualizerManager clamps out of range bass and virtualizer strengths safely`() {
        com.videhub.audio.EqualizerManager.setBassStrength(5000)
        assertEquals(1000.toShort(), com.videhub.audio.EqualizerManager.bassStrength.value)
        com.videhub.audio.EqualizerManager.setBassStrength(-200)
        assertEquals(0.toShort(), com.videhub.audio.EqualizerManager.bassStrength.value)

        com.videhub.audio.EqualizerManager.setVirtualizerStrength(2500)
        assertEquals(1000.toShort(), com.videhub.audio.EqualizerManager.virtualizerStrength.value)
        com.videhub.audio.EqualizerManager.setVirtualizerStrength(-50)
        assertEquals(0.toShort(), com.videhub.audio.EqualizerManager.virtualizerStrength.value)
        com.videhub.audio.EqualizerManager.release()
    }

    @Test
    fun `LiveCaptionsManager loadSubtitles handles malformed JSON3 entries without crashing`() {
        val mixedJson3 = """
            {
              "events": [
                null,
                "not_an_object",
                { "tStartMs": 1000, "dDurationMs": 2000, "segs": [null, { "utf8": "Hello " }, { "utf8": "World" }] },
                { "tStartMs": -500, "dDurationMs": -100, "segs": [{ "utf8": "Clamped line" }] }
              ]
            }
        """.trimIndent()

        com.videhub.ui.components.LiveCaptionsManager.loadSubtitles(mixedJson3, autoTranslate = false)
        val lines = com.videhub.ui.components.LiveCaptionsManager.captions.value
        assertEquals(2, lines.size)
        assertEquals("Hello World", lines[0].nativeText)
        assertEquals(1000L, lines[0].startMillis)
        assertEquals(0L, lines[1].startMillis)

        com.videhub.ui.components.LiveCaptionsManager.release()
        com.videhub.ui.components.LiveCaptionsManager.clear()
        assertTrue(com.videhub.ui.components.LiveCaptionsManager.captions.value.isEmpty())
    }

    @Test
    fun `CaptionService createVttFile formats ASCII timestamps regardless of device locale and skips bad entries`() {
        val appContext = org.robolectric.RuntimeEnvironment.getApplication()
        val prevLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("ar", "EG"))
            val payload = """
                [
                  null,
                  { "startMillis": -100, "endMillis": 1500, "nativeText": "First line" },
                  { "startMillis": 3661005, "endMillis": 3664000, "nativeText": "Second line" },
                  { "startMillis": 4000, "endMillis": 5000, "nativeText": "   " }
                ]
            """.trimIndent()

            val file = com.videhub.ui.components.CaptionService.createVttFile(appContext, "vid/../../unsafe?id=123", payload)
            assertNotNull(file)
            val content = file!!.readText()
            assertTrue(content.startsWith("WEBVTT"))
            assertTrue("Timestamps must use ASCII digits", content.contains("00:00:00.000 --> 00:00:01.500"))
            assertTrue("Hour timestamp must use ASCII digits", content.contains("01:01:01.005 --> 01:01:04.000"))
            assertFalse("Blank caption lines should be skipped", content.contains("00:00:04.000"))
            file.delete()
        } finally {
            java.util.Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun `FormatHelper handles high-cardinality inputs safely with bounded caches`() {
        for (i in 1..650) {
            val cleaned = com.videhub.utils.FormatHelper.cleanDisplayTitle("Video_${i}__Live   Stream")
            assertEquals("Video $i Live Stream", cleaned)
            val formatted = com.videhub.utils.FormatHelper.formatCount(1_000L + i)
            assertTrue(formatted.endsWith("k"))
        }
        assertEquals("0:00", com.videhub.utils.FormatHelper.formatDuration(-5L))
        assertEquals("1:01:05", com.videhub.utils.FormatHelper.formatDuration(3665L))
    }

    @Test
    fun `RadioManager stopRadio safely resets active state and seed title`() {
        com.videhub.audio.RadioManager.stopRadio()
        assertFalse(com.videhub.audio.RadioManager.isRadioActive.value)
        assertNull(com.videhub.audio.RadioManager.radioSeedTitle.value)
    }

    @Test
    fun `DataBackupManager inspectBackupJson rejects malformed or empty payloads gracefully`() {
        assertNull(com.videhub.data.DataBackupManager.inspectBackupJson(""))
        assertNull(com.videhub.data.DataBackupManager.inspectBackupJson("not json at all"))
        assertNull(com.videhub.data.DataBackupManager.inspectBackupJson("{\"unrelated\": 123}"))
    }

    @Test
    fun `CrashHandler double init does not recurse infinitely and delegates cleanly to prior handler`() {
        val appContext = org.robolectric.RuntimeEnvironment.getApplication()
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        var delegatedCount = 0
        val probeHandler = Thread.UncaughtExceptionHandler { _, _ -> delegatedCount++ }
        try {
            Thread.setDefaultUncaughtExceptionHandler(probeHandler)
            CrashHandler.init(appContext)
            CrashHandler.init(appContext)

            val boom = IllegalStateException("Simulated Pass 4 crash")
            CrashHandler.uncaughtException(Thread.currentThread(), boom)

            assertEquals("Prior handler should be invoked exactly once without self-recursion", 1, delegatedCount)
            val prefs = appContext.getSharedPreferences("crash_prefs", android.content.Context.MODE_PRIVATE)
            val saved = prefs.getString("last_crash", null)
            assertNotNull("Crash stack trace should be persisted", saved)
            assertTrue(saved!!.contains("Simulated Pass 4 crash"))
            prefs.edit().remove("last_crash").commit()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
        }
    }

    @Test
    fun `QueueDownloadService handles null and mismatched intents cleanly without crashing`() {
        val controller = org.robolectric.Robolectric.buildService(com.videhub.service.QueueDownloadService::class.java)
        val service = controller.create().get()
        val nullResult = service.onStartCommand(null, 0, 1)
        assertEquals(android.app.Service.START_NOT_STICKY, nullResult)

        val mismatchedIntent = android.content.Intent(service, com.videhub.service.QueueDownloadService::class.java).apply {
            putStringArrayListExtra("urls", arrayListOf("https://www.youtube.com/watch?v=abc"))
            putStringArrayListExtra("titles", arrayListOf())
        }
        val mismatchResult = service.onStartCommand(mismatchedIntent, 0, 2)
        assertEquals(android.app.Service.START_NOT_STICKY, mismatchResult)
        controller.destroy()
    }

    @Test
    fun `resolveYouTubeUrl accepts valid YouTube inputs and rejects non-YouTube or local URLs`() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            resolveYouTubeUrl("Check out https://www.youtube.com/watch?v=dQw4w9WgXcQ!")
        )
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            resolveYouTubeUrl("https://youtu.be/dQw4w9WgXcQ")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            resolveYouTubeUrl("vnd.youtube:dQw4w9WgXcQ?t=10")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            resolveYouTubeUrl("dQw4w9WgXcQ")
        )
        assertEquals(
            "https://www.youtube.com/@GoogleDevelopers",
            resolveYouTubeUrl("@GoogleDevelopers")
        )
        assertEquals(
            "https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
            resolveYouTubeUrl("UC_x5XG1OV2P6uZZ5FSM9Ttw")
        )

        // Malicious / non-YouTube URLs must be rejected
        assertNull(resolveYouTubeUrl("http://127.0.0.1:8080/admin"))
        assertNull(resolveYouTubeUrl("http://169.254.169.254/latest/meta-data"))
        assertNull(resolveYouTubeUrl("https://evil.example/watch?v=dQw4w9WgXcQ"))
        assertNull(resolveYouTubeUrl("https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ"))
        assertNull(resolveYouTubeUrl("javascript:alert(1)"))
        assertNull(resolveYouTubeUrl("file:///data/local/tmp/secret"))
        assertNull(resolveYouTubeUrl("vnd.youtube:../../etc/passwd"))
        assertNull(resolveYouTubeUrl("@invalid handle/../../path"))
    }

    @Test
    fun `PipState safeAspectRatio clamps extreme ratios and handles invalid rationals safely`() {
        assertEquals(android.util.Rational(16, 9), PipState.safeAspectRatio(null))
        assertEquals(android.util.Rational(16, 9), PipState.safeAspectRatio(android.util.Rational(0, 0)))
        assertEquals(android.util.Rational(16, 9), PipState.safeAspectRatio(android.util.Rational(-16, 9)))
        assertEquals(android.util.Rational(239, 100), PipState.safeAspectRatio(android.util.Rational(100, 1)))
        assertEquals(android.util.Rational(4184, 10000), PipState.safeAspectRatio(android.util.Rational(1, 100)))
        assertEquals(android.util.Rational(9, 16), PipState.safeAspectRatio(android.util.Rational(9, 16)))
    }

    @Test
    fun `LyricsManager extractLyricsTextFromDescription handles Unicode length-expanding characters without throwing`() =
        kotlinx.coroutines.runBlocking {
            val expandingPrefix = "\u0130".repeat(40) // Turkish dotted capital I expands to 2 chars on lowercase()
            val description = """
                $expandingPrefix
                Lyrics:
                First line of the chorus goes here
                Second line of the chorus goes here
                Third line of the chorus goes here
                Fourth line of the chorus goes here
            """.trimIndent()
            val extracted = com.videhub.audio.LyricsManager.extractLyricsTextFromDescription(description)
            assertNotNull("Valid lyric block after Unicode prefix should extract cleanly", extracted)
            assertTrue(extracted!!.contains("First line of the chorus"))
        }
}


