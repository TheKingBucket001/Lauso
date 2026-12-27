package bk.launcher.lauso.scroll

/** Optional bounded diagnostic bridge. No event is stored by the scroll components. */
fun interface ScrollTraceSink {
    fun onSpringEvent(component: String, event: String, reason: String,
        position: Float, velocity: Float, generation: Long)
}

internal fun ScrollTraceSink?.emit(component: String, event: String, reason: String,
    position: Float, velocity: Float, generation: Long) {
    if (this == null) return
    try { onSpringEvent(component, event, reason, position, velocity, generation) }
    catch (_: Exception) { /* Diagnostics cannot change scroll consumption or lifecycle. */ }
}
