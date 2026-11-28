package com.videhub.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Computes a guaranteed safe bottom padding for ModalBottomSheet content.
 * On many Android devices (especially 3-button navigation bars with enableEdgeToEdge),
 * ModalBottomSheet's internal DialogWindow reports 0 for WindowInsets.navigationBars,
 * causing sheet content to render behind the < O ||| navigation bar buttons.
 * This helper reads both Compose WindowInsets and root WindowInsetsCompat navigation bar insets
 * with a minimum 48.dp clearance so sheet content never renders behind system navigation bars.
 */
@Composable
fun rememberSafeBottomSheetPadding(extraBottom: Dp = 16.dp): Dp {
    val view = LocalView.current
    val density = LocalDensity.current

    val navBarPx = WindowInsets.navigationBars.getBottom(density)
    val gesturesPx = WindowInsets.systemGestures.getBottom(density)
    val tappablePx = WindowInsets.tappableElement.getBottom(density)
    val composeInsetDp = with(density) {
        maxOf(navBarPx, gesturesPx, tappablePx).toDp()
    }

    val systemNavBarDp = remember(view, density) {
        val rootInsets = ViewCompat.getRootWindowInsets(view)
        val navBottomPx = rootInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        if (navBottomPx > 0) {
            with(density) { navBottomPx.toDp() }
        } else {
            48.dp
        }
    }

    return maxOf(composeInsetDp, systemNavBarDp, 48.dp) + extraBottom
}

@Composable
fun Modifier.safeBottomSheetPadding(extraBottom: Dp = 16.dp): Modifier {
    val bottomPadding = rememberSafeBottomSheetPadding(extraBottom = extraBottom)
    return this
        .imePadding()
        .padding(bottom = bottomPadding)
}
