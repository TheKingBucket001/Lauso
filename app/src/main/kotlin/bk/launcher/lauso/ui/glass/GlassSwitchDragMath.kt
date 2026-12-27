package bk.launcher.lauso.ui.glass

/** Pointer deltas are physical pixels; the thumb's offset and thresholds use logical dp. */
internal object GlassSwitchDragMath {
    internal fun dampedDeltaDp(deltaPx: Float, density: Float, rtl: Boolean): Float {
        require(density.isFinite() && density > 0f)
        val direction = if (rtl) -1f else 1f
        return deltaPx / density * direction / 2f
    }
}
