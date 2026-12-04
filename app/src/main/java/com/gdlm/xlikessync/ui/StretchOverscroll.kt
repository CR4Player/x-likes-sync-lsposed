@file:OptIn(ExperimentalFoundationApi::class)

package com.gdlm.xlikessync.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sign

/**
 * Swaps the rubber band Miuix installs for every scrollable with one that the page answers by
 * *stretching* instead of by sliding.
 *
 * Miuix lets the content travel up to a third of the screen as a rigid translation, so yanking a
 * short list drags the whole card grid far enough to look like the page came loose, and a gap opens
 * above it. Here nothing leaves its place and nothing scrolls past its own bounds: the leftover pull
 * becomes a vertical scale of the entire page, anchored on the edge being pulled, which is what every
 * system sheet and every iOS screen does. The stretch is capped at [MAX_STRETCH_RATIO] of the content
 * height so a hard yank cannot distort the layout beyond recognition.
 *
 * The scale is applied by this wrapper rather than by the scrollable, because a scrollable only spans
 * its own box: scaling that box would stretch the list inside a fixed frame while the tab bar and the
 * top bar stayed at their size. One shared [pull] value therefore drives the whole subtree, and each
 * scrollable reports into it. Only one of them can be dragged at a time.
 *
 * Must be placed *inside* `MiuixTheme`, which is what installs the default factory.
 */
@Composable
internal fun NoRubberBandOverscroll(content: @Composable () -> Unit) {
    val pull = remember { mutableFloatStateOf(0f) }
    val factory = remember(pull) {
        object : OverscrollFactory {
            override fun createOverscrollEffect(): OverscrollEffect =
                StretchOverscrollEffect { value -> pull.floatValue = value }

            override fun equals(other: Any?): Boolean = this === other

            override fun hashCode(): Int = 1
        }
    }
    CompositionLocalProvider(LocalOverscrollFactory provides factory) {
        Box(
            Modifier.graphicsLayer {
                val dy = round(pull.floatValue)
                val height = size.height
                if (dy != 0f && height > 0f) {
                    scaleY = (height + dy) / height
                    transformOrigin = TransformOrigin(0.5f, if (dy > 0f) 0f else 1f)
                } else {
                    scaleY = 1f
                }
            },
        ) {
            content()
        }
    }
}

/** How much the page may stretch, as a fraction of the content height. */
private const val MAX_STRETCH_RATIO = 0.06f

/** Floor for short pages, so the gesture still reads on a screenful of one card. */
private val MIN_STRETCH_DP = 36.dp

/** Ceiling for tall pages, where a proportional limit would be a visible, ugly wobble. */
private val MAX_STRETCH_DP = 110.dp

private class StretchOverscrollEffect(
    private val report: (Float) -> Unit,
) : OverscrollEffect {
    /** Current stretch of the page, in px. Positive pulls the top edge, negative the bottom one. */
    var offset = 0f
        private set

    private var minLimit = 120f
    private var maxLimit = 360f
    private var limit = 120f
    private var rawY = 0f

    internal var requestPlacement: (() -> Unit)? = null

    override val node: DelegatableNode = StretchOverscrollNode(this)

    override val isInProgress: Boolean
        get() = abs(offset) > 0.5f

    internal fun attach(density: Density) {
        with(density) {
            minLimit = MIN_STRETCH_DP.toPx()
            maxLimit = MAX_STRETCH_DP.toPx()
        }
        limit = minLimit
    }

    internal fun detach() {
        requestPlacement = null
        reset()
    }

    /** Keeps the stretch proportional to what is actually on screen. */
    internal fun updateContentHeight(px: Int) {
        if (px <= 0) {
            return
        }
        val byRatio = px * MAX_STRETCH_RATIO
        limit = byRatio.coerceIn(minLimit, maxLimit)
        // A shorter page after a rotation cannot keep dragging further than its new limit. This runs
        // during measure, so the value is applied directly instead of asking for a new placement.
        if (abs(offset) > limit) {
            offset = sign(offset) * limit
            report(offset)
        }
    }

    internal fun reset() {
        rawY = 0f
        applyOffset(0f)
    }

    private fun applyOffset(value: Float) {
        if (value == offset) {
            return
        }
        offset = value
        report(value)
        requestPlacement?.invoke()
    }

    /**
     * Maps an unbounded drag distance onto a stretch that saturates at [limit].
     *
     * The curve reaches [limit] exactly when the finger has travelled [limit] as well, then flattens
     * out, so the first few pixels feel linear like any other scroll and a hard yank never distorts
     * the page further than the cap.
     */
    private fun damped(raw: Float): Float {
        if (raw == 0f) return 0f
        val t = abs(raw) / limit
        val eased = (t / (1f + t) * 2f).coerceAtMost(1f)
        return sign(raw) * limit * eased
    }

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        val consumed = performScroll(delta)
        if (source != NestedScrollSource.UserInput) return consumed

        val remaining = delta - consumed
        if (remaining.y != 0f) {
            rawY += remaining.y
            applyOffset(damped(rawY))
        } else if (rawY != 0f) {
            // The list started moving again, so the pull it could not take is gone.
            rawY = 0f
            applyOffset(0f)
        }
        // Claim the vertical leftover -- it belongs to the page, not to whatever scrolls next --
        // and hand the horizontal part back untouched so paging still works.
        return Offset(consumed.x, delta.y)
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        if (rawY == 0f && abs(offset) < 0.5f) {
            performFling(velocity)
            return
        }
        rawY = 0f
        if (abs(offset) >= 0.5f) {
            animate(
                initialValue = offset,
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { value, _ -> applyOffset(value) }
        }
        applyOffset(0f)
    }
}

private class StretchOverscrollNode(
    private val effect: StretchOverscrollEffect,
) : Modifier.Node(),
    CompositionLocalConsumerModifierNode,
    LayoutModifierNode {
    override fun onAttach() {
        super.onAttach()
        effect.attach(currentValueOf(LocalDensity))
        effect.requestPlacement = { invalidatePlacement() }
    }

    override fun onDetach() {
        effect.detach()
        super.onDetach()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        // The node exists only to learn the density and the height the stretch is proportional to;
        // the scale itself is applied by NoRubberBandOverscroll around the whole page.
        val placeable = measurable.measure(constraints)
        effect.updateContentHeight(placeable.height)
        return layout(placeable.width, placeable.height) {
            placeable.place(0, 0)
        }
    }
}
