package bk.launcher.lauso.scroll

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Owns one spring. An invalidated generation can never publish a late frame or completion. */
internal class SpringMotion(
    private val position: () -> Float,
    private val onFrame: (Float) -> Unit,
    private val onSettle: () -> Unit,
    private val frameTimeNanos: () -> Long? = { null },
) {
    var trace: ScrollTraceSink? = null
    var component: String = "overscroll"
    private var job: Job? = null
    private var engine: SpringEngine? = null
    var generation: Long = 0
        private set
    val isRunning get() = job?.isActive == true
    val velocity get() = if (isRunning) engine?.velocity?.toFloat() ?: 0f else 0f

    fun cancel(reason: String) {
        val previous = job
        val oldVelocity = velocity
        generation++
        job = null
        previous?.cancel()
        if (previous?.isActive == true || previous?.isCancelled == true) {
            trace.emit(component, "cancel", reason, position(), oldVelocity, generation)
        }
    }

    fun start(scope: CoroutineScope, initialVelocity: Float, reason: String) {
        cancel("replace:$reason")
        val owner = ++generation
        val spring = SpringEngine()
        engine = spring
        val initialPosition = position()
        val initialTimeNanos = frameTimeNanos()
        trace.emit(component, "start", reason, initialPosition, initialVelocity, owner)
        val nextJob = scope.launch(start = CoroutineStart.LAZY) {
            spring.runSettleAnimation(initialPosition, initialVelocity = initialVelocity,
                onFrame = { if (generation == owner) onFrame(it) }, onSettle = {},
                startTimeNanos = initialTimeNanos)
            if (generation == owner && currentCoroutineContext().isActive) {
                job = null
                onSettle()
                trace.emit(component, "settle", reason, position(), spring.velocity.toFloat(), owner)
            }
        }
        job = nextJob
        nextJob.start()
    }
}

/** A release belongs to the pointer generation that ended it, never to a later DOWN. */
internal class ReleaseOwnership {
    enum class PostAction { IGNORE, PRESERVE, SETTLE, TRANSFER }
    var generation: Long = 0
        private set
    var pressed: Boolean = false
        private set
    private var preGeneration: Long? = null
    private var preSpringGeneration: Long? = null

    fun down() { generation++; pressed = true; preGeneration = null; preSpringGeneration = null }
    fun up() { pressed = false }
    fun beginPre(): Long? {
        if (pressed) return null
        preGeneration = generation
        preSpringGeneration = null
        return generation
    }
    fun current(owner: Long) = owner == generation && !pressed
    fun beginPost(): Long? = preGeneration?.takeIf(::current)
    fun preStarted(owner: Long) { if (current(owner)) preSpringGeneration = owner }
    fun hasPreSpring(owner: Long) = current(owner) && preSpringGeneration == owner
    fun hasPre(owner: Long) = preGeneration == owner
    fun postAction(owner: Long, residual: Float, running: Boolean): PostAction = when {
        !current(owner) || !hasPre(owner) -> PostAction.IGNORE
        residual != 0f -> PostAction.TRANSFER
        hasPreSpring(owner) || running -> PostAction.PRESERVE
        else -> PostAction.SETTLE
    }
    fun finish(owner: Long) { if (preGeneration == owner) preGeneration = null }
}
