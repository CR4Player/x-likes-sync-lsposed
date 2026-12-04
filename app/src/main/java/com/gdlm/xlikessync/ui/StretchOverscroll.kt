@file:OptIn(ExperimentalFoundationApi::class)

package com.gdlm.xlikessync.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sign

/**
 * Replaces the rubber band that Miuix installs for every scrollable with a much tighter one.
 *
 * Miuix lets the content travel up to a third of the screen height, so yanking a short list drags
 * the whole card grid far enough to look like the page itself moved. Here the pull is still
 * animated — the page visibly reacts to the gesture — but the travel saturates at
 * [MAX_STRETCH_DP] and nothing scrolls past its own bounds.
 *
 * Must be placed *inside* `MiuixTheme`, which is what installs the default factory.
 */
@Composable
internal fun NoRubberBandOverscroll(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOverscrollFactory provides StretchOverscrollFactory) {
        content()
    }
}

/** How far the content may travel, in dp. */
private val MAX_STRETCH_DP = 14.dp

private object StretchOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = StretchOverscrollEffect()

    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = 1
}

private class StretchOverscrollEffect : OverscrollEffect {
    /** Current displacement of the content, in px. */
    var offset = 0f
        private set

    private var limit = 14f
    private var lastPlacedOffset = 0f
    private var rawY = 0f

    internal var requestPlacement: (() -> Unit)? = null

    override val node: DelegatableNode = StretchOverscrollNode(this)

    override val isInProgress: Boolean
        get() = abs(offset) > 0.5f

    internal fun attach(density: androidx.compose.ui.unit.Density) {
        limit = with(density) { MAX_STRETCH_DP.toPx() }
    }

    internal fun detach() {
        requestPlacement = null
        reset()
    }

    internal fun reset() {
        rawY = 0f
        applyOffset(0f)
    }

    private fun applyOffset(value: Float) {
        offset = value
        val rounded = round(value)
        if (rounded != lastPlacedOffset) {
            lastPlacedOffset = rounded
            requestPlacement?.invoke()
        }
    }

    /**
     * Maps an unbounded drag distance onto a displacement that saturates at [limit].
     *
     * The curve reaches [limit] exactly when the finger has travelled [limit] as well, then flattens
     * out, so the first few pixels feel linear like any other scroll and a hard yank never pulls the
     * page further than the resting position plus a hair.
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
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                // A vertical-only stretch: the pull that reaches this node is the one the list
                // could not consume, and the page above always scrolls vertically.
                translationY = round(effect.offset)
                clip = true
            }
        }
    }
}
