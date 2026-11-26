package com.videhub

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.videhub.service.MediaSessionManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerGestureAndStateRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PlayerStateManager.close()
    }

    @After
    fun tearDown() {
        PlayerStateManager.close()
    }

    @Test
    fun `watch page to fullscreen and back preserves active media`() {
        val machine = PlayerStateMachine()
        machine.openVideo(
            url = "https://www.youtube.com/watch?v=test123",
            title = "Sample Video",
            thumbnailUrl = "https://img.youtube.com/vi/test123/hqdefault.jpg",
            channelName = "Test Channel"
        )
        assertEquals(PlayerWindowState.WATCH_PAGE, machine.currentState.value)

        assertTrue(machine.enterFullscreen(uptimeMs = 1000L, isGesture = true))
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)

        assertTrue(machine.exitFullscreen(uptimeMs = 1300L, isGesture = true))
        assertEquals(PlayerWindowState.WATCH_PAGE, machine.currentState.value)
        assertEquals("https://www.youtube.com/watch?v=test123", machine.activeMedia.value?.videoUrl)
    }

    @Test
    fun `invalid direct jumps between fullscreen and miniplayer are rejected`() {
        val machine = PlayerStateMachine()

        // Cannot enter fullscreen or collapse when CLOSED
        assertFalse(machine.enterFullscreen(uptimeMs = 100L, isGesture = true))
        assertFalse(machine.collapseToMiniplayer(uptimeMs = 200L, isGesture = true))

        machine.openVideo(
            url = "https://www.youtube.com/watch?v=abc",
            title = "Video",
            thumbnailUrl = "thumb"
        )
        assertTrue(machine.enterFullscreen(uptimeMs = 500L, isGesture = true))

        // FULLSCREEN -> MINIPLAYER directly is invalid (must step down to WATCH_PAGE first)
        assertFalse(machine.canTransition(PlayerWindowState.FULLSCREEN, PlayerWindowState.MINIPLAYER))
        assertFalse(machine.collapseToMiniplayer(uptimeMs = 800L, isGesture = true))
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)

        // Step down to WATCH_PAGE, then collapse to MINIPLAYER
        assertTrue(machine.exitFullscreen(uptimeMs = 800L, isGesture = true))
        assertTrue(machine.collapseToMiniplayer(uptimeMs = 1100L, isGesture = true))
        assertEquals(PlayerWindowState.MINIPLAYER, machine.currentState.value)

        // MINIPLAYER -> FULLSCREEN directly is invalid (must expand to WATCH_PAGE first)
        assertFalse(machine.canTransition(PlayerWindowState.MINIPLAYER, PlayerWindowState.FULLSCREEN))
        assertFalse(machine.enterFullscreen(uptimeMs = 1400L, isGesture = true))
        assertEquals(PlayerWindowState.MINIPLAYER, machine.currentState.value)
    }

    @Test
    fun `gesture cooldown prevents single swipe from triggering multiple transitions`() {
        val machine = PlayerStateMachine(minGestureTransitionIntervalMs = 160L)
        machine.openVideo("https://www.youtube.com/watch?v=cd1", "Cooldown Video", "thumb")

        // First swipe enters fullscreen at t = 1000ms
        assertTrue(machine.enterFullscreen(uptimeMs = 1000L, isGesture = true))
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)

        // Second transition inside 160ms cooldown window (t = 1050ms) is ignored
        assertFalse(machine.exitFullscreen(uptimeMs = 1050L, isGesture = true))
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)

        // Transition after cooldown window (t = 1200ms) succeeds
        assertTrue(machine.exitFullscreen(uptimeMs = 1200L, isGesture = true))
        assertEquals(PlayerWindowState.WATCH_PAGE, machine.currentState.value)
    }

    @Test
    fun `music mode disables fullscreen transition and exits fullscreen cleanly`() {
        val machine = PlayerStateMachine()
        machine.openVideo("https://www.youtube.com/watch?v=song1", "Song", "thumb", isMusicMode = true)

        assertFalse(machine.enterFullscreen(uptimeMs = 1000L, isGesture = false))
        assertEquals(PlayerWindowState.WATCH_PAGE, machine.currentState.value)

        // Switching to music mode while in fullscreen exits to watch page
        machine.openVideo("https://www.youtube.com/watch?v=vid2", "Vid", "thumb", isMusicMode = false, isFullscreen = true)
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)
        machine.updateMusicMode(true)
        assertEquals(PlayerWindowState.WATCH_PAGE, machine.currentState.value)
    }

    @Test
    fun `system picture in picture stays separate from miniplayer and restores prior state`() {
        val machine = PlayerStateMachine()
        machine.openVideo("https://www.youtube.com/watch?v=pip1", "PiP Video", "thumb")
        assertTrue(machine.enterFullscreen())

        // Enter PiP from FULLSCREEN
        assertTrue(machine.enterPictureInPicture())
        assertEquals(PlayerWindowState.PICTURE_IN_PICTURE, machine.currentState.value)

        // Exiting PiP restores FULLSCREEN (not MINIPLAYER)
        assertTrue(machine.exitPictureInPicture())
        assertEquals(PlayerWindowState.FULLSCREEN, machine.currentState.value)

        // Step back to WATCH_PAGE, then MINIPLAYER, then PiP -> exiting PiP restores MINIPLAYER
        assertTrue(machine.exitFullscreen())
        assertTrue(machine.collapseToMiniplayer())
        assertTrue(machine.enterPictureInPicture())
        assertTrue(machine.exitPictureInPicture())
        assertEquals(PlayerWindowState.MINIPLAYER, machine.currentState.value)
    }

    @Test
    fun `auto advance preserves current player window state`() {
        val machine = PlayerStateMachine()
        machine.openVideo("https://www.youtube.com/watch?v=first", "First", "thumb1")
        assertTrue(machine.collapseToMiniplayer())
        assertEquals(PlayerWindowState.MINIPLAYER, machine.currentState.value)

        machine.updateMediaInCurrentState(
            url = "https://www.youtube.com/watch?v=second",
            title = "Second",
            thumbnailUrl = "thumb2",
            channelName = "Channel 2"
        )
        assertEquals(PlayerWindowState.MINIPLAYER, machine.currentState.value)
        assertEquals("https://www.youtube.com/watch?v=second", machine.activeMedia.value?.videoUrl)
    }

    @Test
    fun `collapse threshold and fling velocity determine watch page vs miniplayer settlement`() {
        // Accidental small drag -> stay on Watch Page
        assertFalse(PlayerStateManager.shouldCollapseOnDragEnd(collapseFraction = 0.12f, velocityY = 120f))

        // Drag past 30% without upward fling -> collapse to Miniplayer
        assertTrue(PlayerStateManager.shouldCollapseOnDragEnd(collapseFraction = 0.35f, velocityY = 50f))

        // Crisp downward fling -> collapse to Miniplayer even under 30%
        assertTrue(PlayerStateManager.shouldCollapseOnDragEnd(collapseFraction = 0.18f, velocityY = 750f))

        // Strong upward pull-back before release -> cancel collapse back to Watch Page
        assertFalse(PlayerStateManager.shouldCollapseOnDragEnd(collapseFraction = 0.55f, velocityY = -500f))
    }

    @Test
    fun `computeMiniPlayerWidthBounds never throws on narrow PiP or extreme screen widths`() {
        val widths = listOf(-10f, 0f, 100f, 180f, 220f, 240f, 288f, 307f, 308f, 360f, 412f, 840f, 1400f)
        for (w in widths) {
            val bounds = PlayerStateManager.computeMiniPlayerWidthBounds(w)
            assertTrue("baseWidthDp positive for w=$w", bounds.baseWidthDp > 0f)
            assertTrue("minWidthDp <= baseWidthDp for w=$w", bounds.minWidthDp <= bounds.baseWidthDp + 0.001f)
            assertTrue("baseWidthDp <= maxWidthDp for w=$w", bounds.baseWidthDp <= bounds.maxWidthDp + 0.001f)
            assertTrue("minScale <= maxScale for w=$w", bounds.minScale <= bounds.maxScale)
        }
    }

    @Test
    fun `miniplayer downward dismiss gesture matches YouTube behavior without false closes`() {
        val maxY = 1780f
        val pipHeight = 304f
        val pullThreshold = 90f
        val nearBottomSlop = 220f
        val minFlingTravel = 36f

        // 1. Pull below resting bottom line (even with slight diagonal X drift) -> dismiss
        assertTrue(
            PlayerStateManager.shouldDismissMiniplayerOnDragEnd(
                endY = maxY + 110f,
                dragStartY = maxY,
                maxY = maxY,
                pipHeightPx = pipHeight,
                dragDeltaX = 75f,
                dragDeltaY = 110f,
                velocityX = 120f,
                velocityY = 200f,
                dismissPullThresholdPx = pullThreshold,
                nearBottomSlopPx = nearBottomSlop,
                minFlingTravelPx = minFlingTravel,
                wasPinch = false
            )
        )

        // 2. Pull down past threshold but fling strongly back up -> cancel dismiss
        assertFalse(
            PlayerStateManager.shouldDismissMiniplayerOnDragEnd(
                endY = maxY + 100f,
                dragStartY = maxY,
                maxY = maxY,
                pipHeightPx = pipHeight,
                dragDeltaX = 10f,
                dragDeltaY = 60f,
                velocityX = 0f,
                velocityY = -500f,
                dismissPullThresholdPx = pullThreshold,
                nearBottomSlopPx = nearBottomSlop,
                minFlingTravelPx = minFlingTravel,
                wasPinch = false
            )
        )

        // 3. Natural downward thumb flick starting near bottom -> dismiss even before deep pull
        assertTrue(
            PlayerStateManager.shouldDismissMiniplayerOnDragEnd(
                endY = maxY + 42f,
                dragStartY = maxY,
                maxY = maxY,
                pipHeightPx = pipHeight,
                dragDeltaX = 24f,
                dragDeltaY = 42f,
                velocityX = 180f,
                velocityY = 620f,
                dismissPullThresholdPx = pullThreshold,
                nearBottomSlopPx = nearBottomSlop,
                minFlingTravelPx = minFlingTravel,
                wasPinch = false
            )
        )

        // 4. Slow reposition from top corner down to bottom resting corner -> do NOT accidentally dismiss
        assertFalse(
            PlayerStateManager.shouldDismissMiniplayerOnDragEnd(
                endY = maxY,
                dragStartY = 120f,
                maxY = maxY,
                pipHeightPx = pipHeight,
                dragDeltaX = 40f,
                dragDeltaY = 1660f,
                velocityX = 40f,
                velocityY = 300f,
                dismissPullThresholdPx = pullThreshold,
                nearBottomSlopPx = nearBottomSlop,
                minFlingTravelPx = minFlingTravel,
                wasPinch = false
            )
        )

        // 5. Two-finger pinch near bottom -> never dismiss
        assertFalse(
            PlayerStateManager.shouldDismissMiniplayerOnDragEnd(
                endY = maxY + 140f,
                dragStartY = maxY,
                maxY = maxY,
                pipHeightPx = pipHeight,
                dragDeltaX = 0f,
                dragDeltaY = 140f,
                velocityX = 0f,
                velocityY = 700f,
                dismissPullThresholdPx = pullThreshold,
                nearBottomSlopPx = nearBottomSlop,
                minFlingTravelPx = minFlingTravel,
                wasPinch = true
            )
        )
    }

    @Test
    fun `close clears active media and sets CLOSED state`() {
        PlayerStateManager.openVideo("https://www.youtube.com/watch?v=cls", "Close Test", "thumb")
        PlayerStateManager.collapseToMiniplayer()
        assertEquals(PlayerWindowState.MINIPLAYER, PlayerStateManager.currentState.value)

        PlayerStateManager.close()
        assertEquals(PlayerWindowState.CLOSED, PlayerStateManager.currentState.value)
        assertNull(PlayerStateManager.activeMedia.value)
    }

    @Test
    fun `single persistent ExoPlayer instance is reused across window state transitions`() {
        val playerInitial = MediaSessionManager.getOrCreatePlayer(context)

        PlayerStateManager.openVideo("https://www.youtube.com/watch?v=cont1", "Continuity", "thumb")
        val playerWatch = MediaSessionManager.getOrCreatePlayer(context)

        PlayerStateManager.enterFullscreen()
        val playerFullscreen = MediaSessionManager.getOrCreatePlayer(context)

        PlayerStateManager.exitFullscreen()
        val playerBackToWatch = MediaSessionManager.getOrCreatePlayer(context)

        PlayerStateManager.collapseToMiniplayer()
        val playerMini = MediaSessionManager.getOrCreatePlayer(context)

        PlayerStateManager.expandFromMiniplayer()
        val playerReExpanded = MediaSessionManager.getOrCreatePlayer(context)

        assertSame(playerInitial, playerWatch)
        assertSame(playerWatch, playerFullscreen)
        assertSame(playerFullscreen, playerBackToWatch)
        assertSame(playerBackToWatch, playerMini)
        assertSame(playerMini, playerReExpanded)
    }

    @Test
    fun `single finger miniplayer hold and drag never shrinks or resizes scale`() {
        val minScale = 0.76f
        val maxScale = 1.45f

        // Single-finger drag must preserve scale even if zoom != 1f or isPinching flag is true
        assertEquals(
            1.0f,
            PlayerStateManager.computeNextMiniPlayerScale(
                currentScale = 1.0f,
                zoom = 0.65f,
                pointerCount = 1,
                isPinching = true,
                minScale = minScale,
                maxScale = maxScale
            ),
            0.0001f
        )

        // Two-finger tiny jitter under 1% without active pinch does not change scale
        assertEquals(
            1.0f,
            PlayerStateManager.computeNextMiniPlayerScale(
                currentScale = 1.0f,
                zoom = 0.995f,
                pointerCount = 2,
                isPinching = false,
                minScale = minScale,
                maxScale = maxScale
            ),
            0.0001f
        )

        // Intentional two-finger pinch zooms smoothly and clamps to bounds
        assertEquals(
            1.25f,
            PlayerStateManager.computeNextMiniPlayerScale(
                currentScale = 1.0f,
                zoom = 1.25f,
                pointerCount = 2,
                isPinching = true,
                minScale = minScale,
                maxScale = maxScale
            ),
            0.0001f
        )
        assertEquals(
            minScale,
            PlayerStateManager.computeNextMiniPlayerScale(
                currentScale = 1.0f,
                zoom = 0.4f,
                pointerCount = 2,
                isPinching = true,
                minScale = minScale,
                maxScale = maxScale
            ),
            0.0001f
        )
    }

    @Test
    fun `MainActivity launches and resumes without crashing`() {
        val controller = org.robolectric.Robolectric.buildActivity(MainActivity::class.java)
            .create()
            .start()
            .resume()
        val activity = controller.get()
        assertFalse(activity.isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun `MainViewModel matches subscribed channels synchronously across URLs handles and IDs`() {
        val vm = com.videhub.viewmodel.MainViewModel(androidx.lifecycle.SavedStateHandle())
        vm.subscribedChannelsCache = listOf(
            com.videhub.data.entity.ChannelEntity(
                channelId = "https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
                name = "Google Developers",
                thumbnailUrl = ""
            ),
            com.videhub.data.entity.ChannelEntity(
                channelId = "https://www.youtube.com/@mkbhd",
                name = "Marques Brownlee",
                thumbnailUrl = ""
            )
        )

        assertTrue(vm.isChannelSubscribed("https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw"))
        assertTrue(vm.isChannelSubscribed("UC_x5XG1OV2P6uZZ5FSM9Ttw"))
        assertTrue(vm.isChannelSubscribed("@mkbhd"))
        assertTrue(vm.isChannelSubscribed("http://m.youtube.com/@mkbhd/"))
        assertTrue(vm.isChannelSubscribed("https://youtube.com/other", channelName = "  marques brownlee "))
        assertFalse(vm.isChannelSubscribed("https://www.youtube.com/channel/UC_unknown", channelName = "Other Channel"))
    }

    @Test
    fun `PiP active frame always fills container full bleed regardless of stuck drag or collapse progress`() {
        val landscapePipBounds = PlayerGeometryBounds(
            watchX = 0f,
            watchY = 0f,
            watchWidth = 640f,
            watchHeight = 360f,
            miniX = 320f,
            miniY = 180f,
            miniWidth = 240f,
            miniHeight = 135f,
            containerWidth = 640f,
            containerHeight = 360f,
            miniCornerDp = 12f,
            isLandscapeContainer = true
        )

        // Even if fullscreenProgress was 0f (would normally render 72% shrink preview) or collapseProgress was 1f,
        // PiP must render edge-to-edge with 0 corner radius and 0 mini chrome.
        val fromZeroFp = PlayerTransitionMath.computeSurfaceFrame(
            collapseProgress = 0f,
            fullscreenProgress = 0f,
            bounds = landscapePipBounds,
            detailsSlideOffsetPx = 60f,
            isSettledMiniplayer = false,
            isPipActive = true
        )
        assertEquals(0f, fromZeroFp.x, 0.001f)
        assertEquals(0f, fromZeroFp.y, 0.001f)
        assertEquals(640f, fromZeroFp.width, 0.001f)
        assertEquals(360f, fromZeroFp.height, 0.001f)
        assertEquals(0f, fromZeroFp.cornerRadiusDp, 0.001f)
        assertEquals(0f, fromZeroFp.miniChromeAlpha, 0.001f)
        assertEquals(0f, fromZeroFp.backdropAlpha, 0.001f)

        val fromMiniplayer = PlayerTransitionMath.computeSurfaceFrame(
            collapseProgress = 1f,
            fullscreenProgress = 0f,
            bounds = landscapePipBounds,
            detailsSlideOffsetPx = 60f,
            isSettledMiniplayer = true,
            isPipActive = true
        )
        assertEquals(0f, fromMiniplayer.x, 0.001f)
        assertEquals(0f, fromMiniplayer.y, 0.001f)
        assertEquals(640f, fromMiniplayer.width, 0.001f)
        assertEquals(360f, fromMiniplayer.height, 0.001f)
        assertEquals(0f, fromMiniplayer.cornerRadiusDp, 0.001f)
        assertEquals(0f, fromMiniplayer.miniChromeAlpha, 0.001f)
    }

    @Test
    fun `snapToPipFullscreen cancels active drags and snaps controller to full bleed fullscreen`() = kotlinx.coroutines.runBlocking {
        val controller = PlayerTransitionController(
            scope = this,
            initialCollapse = 0.7f,
            initialFullscreen = 0f
        )
        controller.startFullscreenDrag(currentlyFullscreen = true)
        controller.dragFullscreenBy(deltaY = 120f, dragRangePx = 300f, isPortraitFullscreen = false)
        assertTrue(controller.isDraggingFullscreen)

        controller.snapToPipFullscreen()

        assertFalse(controller.isDraggingCollapse)
        assertFalse(controller.isDraggingFullscreen)
        assertEquals(0f, controller.currentCollapseProgress, 0.001f)
        assertEquals(1f, controller.currentFullscreenProgress, 0.001f)
    }
}
