package bk.launcher.lauso

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope

internal class BottomBarPointerCallbacks(
    val begin: (Long, Offset) -> Boolean,
    val arm: (Long, Offset) -> Boolean,
    val move: (Long, Offset) -> Unit,
    val release: (Long, Offset) -> Unit,
    val cancel: (String) -> Unit,
    val finish: () -> Unit,
    val valid: () -> Boolean,
)

private enum class BottomBarPressEnd { UP, CANCEL }

/**
 * Parent Initial-pass recognition preserves the children's selectable semantics. After ownership
 * is acquired (or poisoned), UP is consumed before a child can turn it into another click.
 */
internal suspend fun PointerInputScope.detectBottomBarDrag(
    callbacks: () -> BottomBarPointerCallbacks,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!callbacks().begin(down.id.value, down.position)) return@awaitEachGesture
        val pointer = down.id
        val origin = down.position
        var position = origin
        var poisoned = down.isConsumed || currentEvent.changes.count { it.pressed } != 1
        var owned = false
        var finished = false
        try {
            val early = if (poisoned) BottomBarPressEnd.CANCEL else {
                withTimeoutOrNull(BottomBarGesturePolicy.LONG_PRESS_TIMEOUT_MILLIS) {
                    var result: BottomBarPressEnd? = null
                    while (result == null) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == pointer }
                        result = when {
                            !callbacks().valid() -> BottomBarPressEnd.CANCEL
                            change == null || event.changes.any { it.isConsumed }
                                || event.changes.any { it.id != pointer && it.pressed } -> BottomBarPressEnd.CANCEL
                            !change.pressed -> BottomBarPressEnd.UP
                            (change.position - origin).getDistance() >
                                viewConfiguration.touchSlop * BottomBarGesturePolicy.TOUCH_SLOP_MULTIPLIER -> BottomBarPressEnd.CANCEL
                            else -> null
                        }
                        if (change != null) position = change.position
                    }
                    result
                }
            }
            if (early == BottomBarPressEnd.UP) {
                // Leave an ordinary short UP alone until the child's Main-pass click has run.
                awaitPointerEvent(PointerEventPass.Final)
                finished = true
                return@awaitEachGesture
            }
            if (early == null && callbacks().valid()
                && currentEvent.changes.count { it.pressed } == 1
                && currentEvent.changes.any { it.id == pointer && it.pressed }) {
                owned = callbacks().arm(pointer.value, position)
            }
            poisoned = !owned
            if (poisoned) callbacks().cancel("before_long_press")
            currentEvent.changes.forEach { it.consume() }

            while (currentEvent.changes.any { it.pressed }) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == pointer }
                // Compose cancellation produces an already-consumed synthetic UP. Inspect the
                // incoming flags before consuming ourselves; it must never become a selection.
                val invalid = change == null || event.changes.any { it.isConsumed }
                    || event.changes.any { it.id != pointer && it.pressed } || !callbacks().valid()
                if (invalid && !poisoned) {
                    poisoned = true
                    callbacks().cancel("pointer_cancelled")
                }
                event.changes.forEach { it.consume() }
                if (!poisoned && change != null) {
                    if (change.pressed) callbacks().move(pointer.value, change.position)
                    else callbacks().release(pointer.value, change.position)
                }
            }
            awaitPointerEvent(PointerEventPass.Final)
            finished = true
        } finally {
            if (finished) callbacks().finish()
            else {
                // Retain the poisoned latch across cancellation/restart until a fresh DOWN.
                // A finally block is never a confirmation path.
                callbacks().cancel("scope_cancelled")
            }
        }
    }
}
