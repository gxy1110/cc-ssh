// Adapted from the SukiSU floating navigation implementation.
package dev.daji.designkit.ui.modifier

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.util.fastFirstOrNull

suspend fun PointerInputScope.inspectDragGestures(
    onDragStart: (down: PointerInputChange) -> Unit = {},
    onDragEnd: (change: PointerInputChange) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        var completed = false
        try {
            onDragStart(down)
            while (true) {
                // Keep ownership with the original finger. Android reports cancellation
                // as a consumed up, which must never commit a navigation change.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                val up = change.changedToUp()
                val delta = change.positionChangeIgnoreConsumed()
                if (delta != Offset.Zero) onDrag(change, delta)
                if (up) {
                    completed = true
                    onDragEnd(change)
                    break
                }
            }
        } finally {
            if (!completed) onDragCancel()
        }
    }
}
