package ir.ahe.abbas.windowpaging.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Plain non-composable [Modifier] applying a jump-target highlight overlay during the draw phase.
 *
 * Uses a deferred [alphaProvider] lambda so animation frames invalidate only drawing without
 * triggering any composable recomposition or relayout.
 */
fun Modifier.windowJumpHighlight(
    color: Color,
    cornerRadius: Dp = 12.dp,
    alphaProvider: () -> Float,
): Modifier = drawBehind {
    val alpha = alphaProvider()
    if (alpha > 0f) {
        val radiusPx = cornerRadius.toPx()
        drawRoundRect(
            color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
        )
    }
}

/**
 * Animates a highlight alpha value for a jumped-to item and exposes a deferred getter lambda
 * suitable for [Modifier.windowJumpHighlight].
 */
@Composable
fun rememberJumpHighlightAlpha(
    isHighlighted: Boolean,
    maxAlpha: Float = 0.28f,
    fadeDurationMillis: Int = 450,
): () -> Float {
    val alpha by animateFloatAsState(
        targetValue = if (isHighlighted) maxAlpha else 0f,
        animationSpec = tween(durationMillis = fadeDurationMillis),
        label = "windowJumpHighlightAlpha",
    )
    return { alpha }
}
