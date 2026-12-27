package bk.launcher.lauso

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.view.MotionEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.PullToRefreshState
import top.yukonga.miuix.kmp.basic.RefreshState
import top.yukonga.miuix.kmp.utils.LocalOverScrollState

/** Removable, opt-in capture; input/frame callbacks copy values, never serialize or write files. */
internal object ScrollDiagnostics {
    private const val MAX_DURATION_MS = 30_000L
    private const val MAX_RECORDS = 20_000
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_JSON_BYTES = 24 * 1024 * 1024
    private const val MAX_TOUCH_POINTS = 4096
    private const val MAX_VISIBLE_ITEMS = 16
    private val lock = Any()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val writer by lazy {
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "LauSo-scroll-diagnostics").apply { isDaemon = true }
        }
    }
    private val sessions = MutableStateFlow<Session?>(null)
    private val bounds = mutableMapOf<String, LayoutCoordinates>()
    @Volatile private var focused = false
    @Volatile private var active: Session? = null
    @Volatile private var prepared = false
    private var initialized = false
    private var flushing = false
    private var pending: Request? = null

    private data class Request(val directory: File, val label: String, val durationMs: Long)
    private data class Clock(val uptimeMs: Long, val elapsedNs: Long, val wallMs: Long)
    private sealed interface Record { val bytes: Int }
    private data class Input(
        val arrival: Long, val action: Int, val actionIndex: Int, val downTime: Long,
        val times: LongArray, val ids: IntArray, val positions: FloatArray,
    ) : Record { override val bytes get() = 128 + times.size * 8 + ids.size * 4 + positions.size * 4 }
    private data class Frame(
        val uptime: Long, val frameTime: Long, var sampleNs: Long, val page: String,
        val index: Int, val offset: Int, val scrolling: Boolean, val forward: Boolean, val backward: Boolean,
        val viewportStart: Int, val viewportEnd: Int, val items: IntArray, val visibleCount: Int,
        val location: FloatArray?,
        val refreshState: Int, val refreshOffset: Float, val refreshProgress: Float,
        val pagerPage: Int, val pagerTarget: Int, val pagerOffset: Float, val pagerScrolling: Boolean,
        val overIdentity: Int, val overActive: Boolean,
    ) : Record { override val bytes get() = 256 + items.size * 4 }
    private data class NestedBoundary(
        val uptime: Long, val elapsed: Long, val layer: Int, val phase: Int, val source: Int,
        val availableX: Float, val availableY: Float, val consumedX: Float, val consumedY: Float,
    ) : Record { override val bytes get() = 128 }
    private data class SpringLifecycle(
        val uptime: Long, val elapsed: Long, val component: String, val event: String,
        val reason: String, val position: Float, val velocity: Float, val generation: Long,
    ) : Record { override val bytes get() = 160 + component.length * 2 + event.length * 2 + reason.length * 2 }
    private class Session(val request: Request, val start: Clock) {
        val records = ArrayList<Record>()
        var bytes = 0
        var dropped = 0
        @Volatile var full = false
        var timeout: Runnable? = null
    }

    fun isRecording(): Boolean = active != null

    fun captureState(): String = synchronized(lock) {
        when {
            !prepared -> "preparing"
            active != null -> "recording"
            pending != null -> "queued"
            flushing -> "writing"
            else -> "idle"
        }
    }

    fun initialize(context: Context) {
        synchronized(lock) {
            if (initialized) return
            initialized = true
        }
        writer.execute {
            try {
                val directory = File(context.filesDir, "scroll-diagnostics")
                if (!directory.isDirectory && !directory.mkdirs()) error("Diagnostic directory unavailable")
                for (name in listOf("recording.flag", "last.jsonl.tmp")) {
                    val file = File(directory, name)
                    if (file.exists() && !file.delete()) error("Stale diagnostic file unavailable")
                }
                prepared = true
            } catch (error: Exception) {
                synchronized(lock) { initialized = false }
                android.util.Log.w("ScrollDiagnostics", "Unable to initialize capture", error)
            }
        }
    }

    fun request(context: Context, duration: Long, label: String): Boolean {
        synchronized(lock) {
            if (!prepared || !DebugRuntime.enabled || !focused || active != null || pending != null
                || flushing || duration !in 1..MAX_DURATION_MS) return false
            pending = Request(File(context.filesDir, "scroll-diagnostics"), label,
                duration.coerceAtMost(MAX_DURATION_MS))
        }
        handler.post { startPending() }
        return true
    }

    fun onFocusChanged(hasFocus: Boolean) {
        focused = hasFocus
        if (hasFocus) startPending() else stop("focus_lost")
    }

    private fun startPending() {
        synchronized(lock) {
            if (!DebugRuntime.enabled || !focused || active != null) return
            val request = pending ?: return
            pending = null
            // Only this focused Activity owns the flag. IO output never recreates it.
            try {
                File(request.directory, "recording.flag").writeText(request.label)
            } catch (error: Exception) {
                android.util.Log.w("ScrollDiagnostics", "Unable to start capture", error)
                return
            }
            val session = Session(request, clock())
            val timeout = Runnable { if (active === session) stop("duration") }
            session.timeout = timeout
            active = session
            sessions.value = session
            handler.postDelayed(timeout, request.durationMs)
        }
    }

    fun stop(reason: String = "stop") {
        val session = synchronized(lock) {
            pending = null
            val current = active ?: return
            active = null
            flushing = true
            sessions.value = null
            current.timeout?.let(handler::removeCallbacks)
            try { File(current.request.directory, "recording.flag").delete() }
            catch (error: Exception) { android.util.Log.w("ScrollDiagnostics", "Unable to remove capture flag", error) }
            current
        }
        val end = clock()
        writer.execute {
            val temporary = File(session.request.directory, "last.jsonl.tmp")
            try {
                temporary.bufferedWriter().use { output ->
                    output.appendLine(boundary("start", session.start, session.request.label)
                        .put("schema", 3).put("durationMs", session.request.durationMs)
                        .put("pid", Process.myPid()).put("package", BuildConfig.APPLICATION_ID)
                        .put("version", BuildConfig.VERSION_NAME)
                        .put("intervention", "active frame and zero-consumption nested-scroll observers; primitive copies in callbacks")
                        .put("nestedScrollMeaning", "callback arguments at named boundaries; consumed is not an observer return or a private spring velocity")
                        .toString())
                    var bytes = 2048
                    var written = 0
                    for (record in session.records) {
                        val line = serialize(record).toString()
                        val size = line.toByteArray(Charsets.UTF_8).size + 1
                        if (bytes + size > MAX_JSON_BYTES - 2048) break
                        output.appendLine(line)
                        written++
                        bytes += size
                    }
                    val omitted = session.records.size - written
                    output.appendLine(boundary("end", end, session.request.label)
                        .put("reason", if (omitted > 0) "output_limit" else reason)
                        .put("records", written).put("droppedRecords", session.dropped + omitted).toString())
                }
                Os.rename(temporary.absolutePath, File(session.request.directory, "last.jsonl").absolutePath)
            } catch (error: Exception) {
                android.util.Log.w("ScrollDiagnostics", "Unable to write diagnostic sample", error)
            } finally {
                synchronized(lock) { flushing = false }
            }
        }
    }

    private fun clock() = Clock(SystemClock.uptimeMillis(), SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis())
    private fun boundary(type: String, clock: Clock, label: String) = JSONObject()
        .put("type", type).put("label", label).put("uptimeMs", clock.uptimeMs)
        .put("elapsedRealtimeNs", clock.elapsedNs).put("wallTimeMs", clock.wallMs)

    private fun append(session: Session, record: Record) {
        val stopForCapacity = synchronized(lock) {
            if (active !== session || !focused || session.full) return
            if (session.records.size >= MAX_RECORDS || session.bytes + record.bytes > MAX_BYTES) {
                session.dropped++
                session.full = true
                true
            } else {
                session.records += record
                session.bytes += record.bytes
                false
            }
        }
        // Never delete a file from dispatchTouchEvent, including on overflow.
        if (stopForCapacity) handler.post { if (active === session) stop("buffer_full") }
    }

    fun onTouch(event: MotionEvent) {
        if (!focused) return
        val session = active ?: return
        if (session.full) return
        val arrival = SystemClock.uptimeMillis()
        val pointers = event.pointerCount
        val samples = event.historySize + 1
        if (pointers.toLong() * samples > MAX_TOUCH_POINTS) {
            synchronized(lock) { session.full = true; session.dropped++ }
            handler.post { if (active === session) stop("buffer_full") }
            return
        }
        val ids = IntArray(pointers) { event.getPointerId(it) }
        val times = LongArray(samples)
        val positions = FloatArray(samples * pointers * 2)
        for (sample in 0 until samples) {
            val current = sample == samples - 1
            times[sample] = if (current) event.eventTime else event.getHistoricalEventTime(sample)
            for (pointer in 0 until pointers) {
                val index = (sample * pointers + pointer) * 2
                positions[index] = if (current) event.getX(pointer) else event.getHistoricalX(pointer, sample)
                positions[index + 1] = if (current) event.getY(pointer) else event.getHistoricalY(pointer, sample)
            }
        }
        append(session, Input(arrival, event.actionMasked, event.actionIndex, event.downTime, times, ids, positions))
    }

    /** Called by stable zero-consumption observers; closed sessions do not allocate records. */
    fun onNestedBoundary(layer: Int, phase: Int, source: Int,
        availableX: Float, availableY: Float, consumedX: Float, consumedY: Float) {
        if (!focused) return
        val session = active ?: return
        if (session.full) return
        if (layer < 0 || layer >= ScrollTraceLayer.entries.size || phase !in 0..3 || source !in 0..2
            || !availableX.isFinite() || !availableY.isFinite() || !consumedX.isFinite() || !consumedY.isFinite()) {
            val stopInvalid = synchronized(lock) {
                if (active !== session || session.full) false
                else { session.full = true; session.dropped++; true }
            }
            if (stopInvalid) handler.post { if (active === session) stop("invalid_nested_boundary") }
            return
        }
        append(session, NestedBoundary(SystemClock.uptimeMillis(), SystemClock.elapsedRealtimeNanos(),
            layer, phase, source, availableX, availableY, consumedX, consumedY))
    }

    /** Optional bridge from the app-owned spring; no lifecycle event is queued outside a capture. */
    fun onSpringEvent(component: String, event: String, reason: String,
        position: Float, velocity: Float, generation: Long) {
        if (!focused) return
        val session = active ?: return
        if (session.full) return
        if (component.length !in 1..64 || reason.length !in 1..96
            || (event != "start" && event != "cancel" && event != "settle")
            || !position.isFinite() || !velocity.isFinite() || generation < 0) {
            val stopInvalid = synchronized(lock) {
                if (active !== session || session.full) false
                else { session.full = true; session.dropped++; true }
            }
            if (stopInvalid) handler.post { if (active === session) stop("invalid_spring_lifecycle") }
            return
        }
        append(session, SpringLifecycle(SystemClock.uptimeMillis(), SystemClock.elapsedRealtimeNanos(),
            component, event, reason, position, velocity, generation))
    }

    /** Attach after external overscroll; read live coordinates on each active sampling frame. */
    fun Modifier.attachPageBounds(page: String): Modifier {
        return onGloballyPositioned { bounds[page] = it }
    }

    @Composable
    fun ObservePage(page: String, list: LazyListState, refresh: PullToRefreshState, pager: PagerState) {
        val overScroll = LocalOverScrollState.current
        val readout = remember(refresh, overScroll) {
            PageReadout(refresh, overScroll,
                { when (refresh.refreshState) {
                    RefreshState.Idle -> 0; RefreshState.Pulling -> 1; RefreshState.ThresholdReached -> 2
                    RefreshState.Refreshing -> 3; RefreshState.RefreshComplete -> 4
                } }, { refresh.dragOffset }, { refresh.fullDragProgress }, { overScroll.isOverScrollActive })
        }
        ObservePageValues(page, list, pager, readout)
    }

    @Composable
    fun ObservePage(page: String, list: LazyListState, refresh: bk.launcher.lauso.scroll.PullToRefreshState, pager: PagerState) {
        val overScroll = bk.launcher.lauso.scroll.LocalOverScrollState.current
        val readout = remember(refresh, overScroll) {
            PageReadout(refresh, overScroll,
                { when (refresh.refreshState) {
                    bk.launcher.lauso.scroll.RefreshState.Idle -> 0
                    bk.launcher.lauso.scroll.RefreshState.Pulling -> 1
                    bk.launcher.lauso.scroll.RefreshState.ThresholdReached -> 2
                    bk.launcher.lauso.scroll.RefreshState.Refreshing -> 3
                    bk.launcher.lauso.scroll.RefreshState.RefreshComplete -> 4
                } }, { refresh.dragOffset }, { refresh.fullDragProgress }, { overScroll.isOverScrollActive })
        }
        ObservePageValues(page, list, pager, readout)
    }

    private class PageReadout(val refresh: Any, val overScroll: Any,
        val state: () -> Int, val offset: () -> Float, val progress: () -> Float, val overActive: () -> Boolean)

    @Composable
    private fun ObservePageValues(page: String, list: LazyListState, pager: PagerState, readout: PageReadout) {
        DisposableEffect(page) { onDispose { bounds.remove(page) } }
        LaunchedEffect(page, list, readout, pager) {
            sessions.collectLatest { session ->
                if (session != null) while (isActive) {
                    withFrameNanos { frameTime ->
                        if (active === session && focused && !session.full) {
                            val started = System.nanoTime()
                            val uptime = SystemClock.uptimeMillis()
                            val info = list.layoutInfo
                            val visibleCount = info.visibleItemsInfo.size
                            val items = IntArray(minOf(visibleCount, MAX_VISIBLE_ITEMS) * 4)
                            for (index in 0 until minOf(visibleCount, MAX_VISIBLE_ITEMS)) {
                                val item = info.visibleItemsInfo[index]
                                items[index * 4] = item.index
                                items[index * 4 + 1] = item.key.hashCode() // Never persist a package or displayed text.
                                items[index * 4 + 2] = item.offset
                                items[index * 4 + 3] = item.size
                            }
                            val coordinates = bounds[page]?.takeIf { it.isAttached }
                            val position = coordinates?.positionInWindow()
                            val location = if (position != null && position.x.isFinite() && position.y.isFinite()) {
                                floatArrayOf(position.x, position.y, coordinates.size.width.toFloat(), coordinates.size.height.toFloat())
                            } else null
                            val state = readout.state()
                            val frame = Frame(uptime, frameTime, 0L, page,
                                list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, list.isScrollInProgress,
                                list.canScrollForward, list.canScrollBackward, info.viewportStartOffset, info.viewportEndOffset,
                                items, visibleCount, location, state, readout.offset(), readout.progress(),
                                pager.currentPage, pager.targetPage, pager.currentPageOffsetFraction, pager.isScrollInProgress,
                                System.identityHashCode(readout.overScroll), readout.overActive())
                            frame.sampleNs = System.nanoTime() - started
                            append(session, frame)
                        }
                    }
                }
            }
        }
    }

    /** All JSON conversion runs after capture has stopped, on the single IO writer. */
    private fun serialize(record: Record): JSONObject = when (record) {
        is Input -> {
            val samples = JSONArray()
            for (sample in record.times.indices) {
                val pointers = JSONArray()
                for (pointer in record.ids.indices) {
                    val index = (sample * record.ids.size + pointer) * 2
                    pointers.put(JSONObject().put("id", record.ids[pointer])
                        .put("x", record.positions[index]).put("y", record.positions[index + 1]))
                }
                samples.put(JSONObject().put("eventTimeMs", record.times[sample]).put("pointers", pointers))
            }
            JSONObject().put("type", "input").put("arrivalUptimeMs", record.arrival)
                .put("action", record.action).put("actionIndex", record.actionIndex).put("downTimeMs", record.downTime)
                .put("eventTimeMs", record.times.last()).put("samples", samples)
        }
        is Frame -> {
            val items = JSONArray()
            for (index in record.items.indices step 4) {
                items.put(JSONObject().put("index", record.items[index]).put("keyHash", record.items[index + 1])
                    .put("offset", record.items[index + 2]).put("size", record.items[index + 3]))
            }
            val location = record.location?.let {
                JSONObject().put("x", it[0]).put("y", it[1]).put("width", it[2]).put("height", it[3])
            } ?: JSONObject.NULL
            JSONObject().put("type", "frame").put("uptimeMs", record.uptime).put("frameTimeNs", record.frameTime)
                .put("sampleDurationNs", record.sampleNs).put("page", record.page)
                .put("index", record.index).put("offset", record.offset).put("isScrolling", record.scrolling)
                .put("canScrollForward", record.forward).put("canScrollBackward", record.backward)
                .put("viewportStart", record.viewportStart).put("viewportEnd", record.viewportEnd)
                .put("items", items).put("visibleItemsCount", record.visibleCount)
                .put("visibleItemsTruncated", record.visibleCount > MAX_VISIBLE_ITEMS).put("windowBounds", location)
                .put("refreshState", arrayOf("Idle", "Pulling", "ThresholdReached", "Refreshing", "RefreshComplete")[record.refreshState])
                .put("refreshOffset", record.refreshOffset).put("refreshProgress", record.refreshProgress)
                .put("pagerPage", record.pagerPage).put("pagerTarget", record.pagerTarget)
                .put("pagerOffset", record.pagerOffset).put("pagerScrolling", record.pagerScrolling)
                .put("overScrollIdentity", record.overIdentity).put("overScrollActive", record.overActive)
        }
        is NestedBoundary -> {
            val layer = ScrollTraceLayer.entries[record.layer]
            val post = record.phase == ScrollTracePhase.POST_SCROLL || record.phase == ScrollTracePhase.POST_FLING
            val scroll = record.phase == ScrollTracePhase.PRE_SCROLL || record.phase == ScrollTracePhase.POST_SCROLL
            JSONObject().put("type", "nested_scroll")
                .put("uptimeMs", record.uptime).put("elapsedRealtimeNs", record.elapsed)
                .put("layerId", layer.stableId).put("page", layer.page).put("position", layer.position)
                .put("callback", arrayOf("onPreScroll", "onPostScroll", "onPreFling", "onPostFling")[record.phase])
                .put("source", if (scroll) arrayOf("Unknown", "UserInput", "SideEffect")[record.source] else JSONObject.NULL)
                .put("unit", if (scroll) "px" else "px/s")
                .put("available", JSONObject().put("x", record.availableX).put("y", record.availableY))
                .put("consumed", if (post) JSONObject().put("x", record.consumedX).put("y", record.consumedY) else JSONObject.NULL)
        }
        is SpringLifecycle -> JSONObject().put("type", "spring_lifecycle")
            .put("uptimeMs", record.uptime).put("elapsedRealtimeNs", record.elapsed)
            .put("component", record.component).put("event", record.event).put("reason", record.reason)
            .put("position", record.position).put("velocity", record.velocity).put("generation", record.generation)
    }
}
