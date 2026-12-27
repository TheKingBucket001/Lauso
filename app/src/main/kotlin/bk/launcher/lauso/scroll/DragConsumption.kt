package bk.launcher.lauso.scroll

import kotlin.math.abs
import kotlin.math.sign

/** Returning visible stretch consumes pixels, not an inverse of a saturated damping curve. */
internal object DragConsumption {
    data class Release(val position: Float, val consumed: Float)

    fun release(position: Float, delta: Float): Release {
        if (position == 0f || delta == 0f || sign(position) == sign(delta)) {
            return Release(position, 0f)
        }
        return if (abs(delta) >= abs(position)) {
            Release(0f, -position)
        } else {
            Release(position + delta, delta)
        }
    }
}
