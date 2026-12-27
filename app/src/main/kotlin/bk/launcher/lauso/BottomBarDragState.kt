package bk.launcher.lauso

/** Preview activation is deliberately quicker than the platform context-menu long press. */
internal object BottomBarGesturePolicy {
    const val LONG_PRESS_TIMEOUT_MILLIS = 250L
    const val TOUCH_SLOP_MULTIPLIER = 1.5f
}

/** Transient pointer state. It never changes a page or stores application configuration. */
internal class BottomBarDragState(private val itemCount: Int) {
    enum class Phase { IDLE, PENDING, PREVIEW, OUTSIDE, CANCELLED }
    data class Selection(val gestureId: Long, val index: Int)

    init { require(itemCount >= 2) }

    var phase = Phase.IDLE
        private set
    var gestureId = 0L
        private set
    var pointerId: Long? = null
        private set
    var previewIndex: Int? = null
        private set
    var position = 0f
        private set
    var lastReason = "idle"
        private set
    var commitCount = 0L
        private set
    var armCount = 0L
        private set
    private var width = 0f
    private var height = 0f
    private var rtl = false
    private var horizontalSlop = 0f
    private var verticalSlop = 0f

    val pointerDown get() = pointerId != null
    val armed get() = phase == Phase.PREVIEW || phase == Phase.OUTSIDE
    val blocksClick get() = armed || phase == Phase.CANCELLED

    /** A geometry change invalidates a held pointer rather than reinterpreting its coordinates. */
    fun updateBounds(width: Float, height: Float, rtl: Boolean,
        horizontalSlop: Float = 0f, verticalSlop: Float = 0f): Boolean {
        require(width.isFinite() && height.isFinite() && width >= 0 && height >= 0)
        require(horizontalSlop.isFinite() && verticalSlop.isFinite() && horizontalSlop >= 0 && verticalSlop >= 0)
        val changed = this.width != width || this.height != height || this.rtl != rtl
            || this.horizontalSlop != horizontalSlop || this.verticalSlop != verticalSlop
        if (changed && pointerDown) cancel("geometry")
        this.width = width
        this.height = height
        this.rtl = rtl
        this.horizontalSlop = horizontalSlop
        this.verticalSlop = verticalSlop
        return changed
    }

    fun indexAt(x: Float, y: Float): Int? {
        if (!x.isFinite() || !y.isFinite() || width <= 0f || height <= 0f
            || x < 0f || x >= width || y < 0f || y >= height) return null
        val physical = (x / width * itemCount).toInt().coerceIn(0, itemCount - 1)
        return if (rtl) itemCount - 1 - physical else physical
    }

    /** A held drag may drift around the bar; its preview and final UP share this hit test. */
    fun dragIndexAt(x: Float, y: Float): Int? {
        if (!x.isFinite() || !y.isFinite() || width <= 0f || height <= 0f
            || x < -horizontalSlop || x >= width + horizontalSlop
            || y < -verticalSlop || y >= height + verticalSlop) return null
        val physical = (x / width * itemCount).toInt().coerceIn(0, itemCount - 1)
        return if (rtl) itemCount - 1 - physical else physical
    }

    private fun positionAt(x: Float): Float {
        val physical = (x / width * itemCount - 0.5f).coerceIn(0f, (itemCount - 1).toFloat())
        return if (rtl) itemCount - 1 - physical else physical
    }

    fun begin(id: Long, x: Float, y: Float): Boolean {
        if (indexAt(x, y) == null) return false
        gestureId++
        pointerId = id
        previewIndex = null
        phase = Phase.PENDING
        lastReason = "down"
        return true
    }

    fun arm(id: Long, x: Float, y: Float): Boolean {
        if (pointerId != id || phase != Phase.PENDING || dragIndexAt(x, y) == null) return false
        phase = Phase.PREVIEW
        armCount++
        lastReason = "long_press"
        updatePreview(x, y)
        return true
    }

    fun move(id: Long, x: Float, y: Float): Boolean {
        if (pointerId != id || !armed) return false
        if (!x.isFinite() || !y.isFinite()) { cancel("invalid_position"); return false }
        updatePreview(x, y)
        return true
    }

    private fun updatePreview(x: Float, y: Float) {
        previewIndex = dragIndexAt(x, y)
        position = positionAt(x)
        phase = if (previewIndex == null) Phase.OUTSIDE else Phase.PREVIEW
    }

    /** Raw UP coordinates are checked again; a clipped visual position is never a hit test. */
    fun release(id: Long, x: Float, y: Float, selectedIndex: Int): Selection? {
        if (pointerId != id || !armed) return null
        val target = dragIndexAt(x, y)
        if (x.isFinite() && y.isFinite()) position = positionAt(x)
        val selection = if (target != null && target != selectedIndex) {
            commitCount++
            Selection(gestureId, target)
        } else null
        lastReason = when {
            target == null -> "outside"
            target == selectedIndex -> "same_page"
            else -> "commit"
        }
        pointerId = null
        previewIndex = null
        phase = Phase.IDLE
        return selection
    }

    /** Remains poisoned until all pointers finish, including after focus or geometry changes. */
    fun cancel(reason: String) {
        if (!pointerDown) return
        phase = Phase.CANCELLED
        previewIndex = null
        lastReason = reason
    }

    fun finish() {
        pointerId = null
        previewIndex = null
        phase = Phase.IDLE
    }
}

/** Ownership token for asynchronous visual completion; stale coroutines cannot finish a new drag. */
internal class BottomBarHandoff {
    private var generation = 0L
    fun begin(): Long = ++generation
    fun owns(token: Long): Boolean = token > 0L && token == generation
}
