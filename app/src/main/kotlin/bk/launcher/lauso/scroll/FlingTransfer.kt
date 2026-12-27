package bk.launcher.lauso.scroll

import kotlin.math.sign

/** Original 0.9.4 allocation in input coordinates; callers convert to visible spring velocity. */
internal object FlingTransfer {
    fun pre(offset: Float, available: Float): Float =
        if (sign(available) != sign(offset)) available / 2.13333f else available

    fun post(available: Float): Float = available / 1.53333f
}
