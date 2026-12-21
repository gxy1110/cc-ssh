// Adapted from the SukiSU floating navigation implementation.
package dev.daji.designkit.ui.animation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import dev.daji.designkit.ui.modifier.inspectDragGestures
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    private val reducedMotion: Boolean = false,
    val canDrag: (Offset) -> Boolean = { true },
    val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: DampedDragAnimation.() -> Unit,
    val onDragCancelled: DampedDragAnimation.() -> Unit = onDragStopped,
    val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
) {

    private val valueAnimationSpec =
        spring(1f, 1000f, visibilityThreshold)
    private val pressProgressAnimationSpec =
        spring(1f, 1000f, 0.001f)
    private val scaleXAnimationSpec =
        spring(0.6f, 250f, 0.001f)
    private val scaleYAnimationSpec =
        spring(0.7f, 250f, 0.001f)

    private val valueAnimation =
        Animatable(initialValue, visibilityThreshold)
    private val pressProgressAnimation =
        Animatable(0f, 0.001f)
    private val scaleXAnimation =
        Animatable(initialScale, 0.001f)
    private val scaleYAnimation =
        Animatable(initialScale, 0.001f)

    private var pressJob: Job? = null
    private var releaseJob: Job? = null

    val value: Float get() = valueAnimation.value
    val targetValue: Float get() = valueAnimation.targetValue
    val pressProgress: Float get() = pressProgressAnimation.value
    val scaleX: Float get() = scaleXAnimation.value
    val scaleY: Float get() = scaleYAnimation.value
    // The spring already computes velocity in tabs/second. Re-sampling positions with
    // a second clock causes spikes on interrupted drags and leaves a stale final value.
    val velocity: Float
        get() = valueAnimation.velocity / (valueRange.endInclusive - valueRange.start).coerceAtLeast(1f)
    var isDragging = false
        private set

    val modifier: Modifier = Modifier.pointerInput(this) {
        inspectDragGestures(
            onDragStart = { down ->
                down.consume()
                isDragging = true
                onDragStarted(down.position)
                press()
            },
            onDragEnd = {
                it.consume()
                isDragging = false
                onDragStopped()
                release()
            },
            onDragCancel = {
                isDragging = false
                onDragCancelled()
                release()
            }
        ) { change, dragAmount ->
            change.consume()
            val position = change.position
            val previousPosition = change.previousPosition

            val isInside = canDrag(position)
            val wasInside = canDrag(previousPosition)

            if (isInside && wasInside) {
                onDrag(size, dragAmount)
            }
        }
    }

    fun press() {
        if (reducedMotion) return
        releaseJob?.cancel()
        pressJob?.cancel()
        pressJob = animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, scaleYAnimationSpec) }
        }
    }

    fun release() {
        if (reducedMotion) return
        releaseJob?.cancel()
        releaseJob = animationScope.launch {
            withFrameNanos { }
            val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
            snapshotFlow { abs(value - targetValue) }.first { it <= threshold }
            launch { pressProgressAnimation.animateTo(0f, pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, scaleYAnimationSpec) }
        }
    }

    fun updateValue(value: Float) {
        val targetValue = value.coerceIn(valueRange)
        animationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (reducedMotion) valueAnimation.snapTo(targetValue)
            else valueAnimation.animateTo(targetValue, valueAnimationSpec)
        }
    }

    fun animateToValue(value: Float) {
        press()
        updateValue(value)
        release()
    }

    /** A pager already animates its offset. A second spring would trail the finger. */
    suspend fun followPage(value: Float) {
        if (!isDragging) valueAnimation.snapTo(value.coerceIn(valueRange))
    }
}
