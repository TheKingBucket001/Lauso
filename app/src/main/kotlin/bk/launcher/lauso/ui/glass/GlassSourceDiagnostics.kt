package bk.launcher.lauso.ui.glass

import org.json.JSONArray
import org.json.JSONObject

internal enum class GlassSourceReason {
    Attached, Drawing, Recorded, Stopped, NoConsumers, SourceChanged, EnvironmentChanged,
    Reset, Detached, Failed, Reentrant, UnsupportedApi, SoftwareCanvas, SizeBudget, NoContext,
}

/** Fixed-size current-source counters. No frames, bitmaps, callbacks, or event history are retained. */
internal class GlassSourceDiagnosticRegistry(private val capacity: Int = 8) {
    internal data class Snapshot(
        val id: Long,
        val sharedBlur: Boolean,
        val draws: Long,
        val records: Long,
        val releases: Long,
        val consumers: Int,
        val ready: Boolean,
        val positioned: Boolean,
        val viewBound: Boolean,
        val lastReason: GlassSourceReason,
        val lastErrorClass: String?,
    )

    private class Entry(val id: Long, var sharedBlur: Boolean) {
        var draws = 0L
        var records = 0L
        var releases = 0L
        var consumers = 0
        var ready = false
        var positioned = false
        var viewBound = false
        var lastReason = GlassSourceReason.Attached
        var lastErrorClass: String? = null
    }

    private val lock = Any()
    private val entries = LinkedHashMap<Any, Entry>()
    private var nextId = 0L
    private var enabled = false

    internal fun setEnabled(value: Boolean) = synchronized(lock) {
        if (enabled == value) return@synchronized
        enabled = value
        for (entry in entries.values) {
            entry.draws = 0L
            entry.records = 0L
            entry.releases = 0L
            entry.lastReason = GlassSourceReason.Attached
            entry.lastErrorClass = null
        }
    }

    internal fun attach(owner: Any, sharedBlur: Boolean) = synchronized(lock) {
        if (!entries.containsKey(owner) && entries.size < capacity) {
            nextId = increment(nextId)
            entries[owner] = Entry(nextId, sharedBlur)
        }
    }

    internal fun detach(owner: Any) = synchronized(lock) { entries.remove(owner); Unit }

    internal fun status(owner: Any, sharedBlur: Boolean, consumers: Int, ready: Boolean,
                        positioned: Boolean, viewBound: Boolean) = synchronized(lock) {
        val entry = entries[owner] ?: return@synchronized
        entry.sharedBlur = sharedBlur
        entry.consumers = consumers
        entry.ready = ready
        entry.positioned = positioned
        entry.viewBound = viewBound
    }

    internal fun draw(owner: Any, reason: GlassSourceReason) = synchronized(lock) {
        if (!enabled) return@synchronized
        val entry = entries[owner] ?: return@synchronized
        entry.draws = increment(entry.draws)
        entry.lastReason = reason
    }

    internal fun record(owner: Any) = synchronized(lock) {
        if (!enabled) return@synchronized
        val entry = entries[owner] ?: return@synchronized
        entry.records = increment(entry.records)
        entry.lastReason = GlassSourceReason.Recorded
        entry.lastErrorClass = null
    }

    internal fun release(owner: Any, releasedLayer: Boolean, reason: GlassSourceReason,
                         errorClass: String? = null) = synchronized(lock) {
        if (!enabled) return@synchronized
        val entry = entries[owner] ?: return@synchronized
        if (releasedLayer) entry.releases = increment(entry.releases)
        entry.lastReason = reason
        if (errorClass != null) entry.lastErrorClass = errorClass.take(160)
    }

    internal fun snapshot(): List<Snapshot> = synchronized(lock) {
        if (!enabled) return@synchronized emptyList()
        entries.values.map { entry ->
            Snapshot(entry.id, entry.sharedBlur, entry.draws, entry.records, entry.releases,
                entry.consumers, entry.ready, entry.positioned, entry.viewBound,
                entry.lastReason, entry.lastErrorClass)
        }
    }

    private fun increment(value: Long): Long = if (value == Long.MAX_VALUE) value else value + 1L
}

/** Read only from the existing permission-gated debug snapshot; JSON is built only on demand. */
internal object GlassSourceDiagnostics {
    private val registry = GlassSourceDiagnosticRegistry()

    internal fun setEnabled(value: Boolean) = registry.setEnabled(value)
    internal fun attach(owner: Any, sharedBlur: Boolean) = registry.attach(owner, sharedBlur)
    internal fun detach(owner: Any) = registry.detach(owner)
    internal fun status(owner: Any, sharedBlur: Boolean, consumers: Int, ready: Boolean,
                        positioned: Boolean, viewBound: Boolean) =
        registry.status(owner, sharedBlur, consumers, ready, positioned, viewBound)
    internal fun draw(owner: Any, reason: GlassSourceReason) = registry.draw(owner, reason)
    internal fun record(owner: Any) = registry.record(owner)
    internal fun release(owner: Any, releasedLayer: Boolean, reason: GlassSourceReason,
                         errorClass: String? = null) = registry.release(owner, releasedLayer, reason, errorClass)

    internal fun snapshot(): JSONArray = JSONArray().apply {
        for (entry in registry.snapshot()) {
            put(JSONObject().put("id", entry.id)
                .put("kind", if (entry.sharedBlur) "scene" else "content")
                .put("draws", entry.draws).put("records", entry.records).put("releases", entry.releases)
                .put("consumers", entry.consumers).put("ready", entry.ready)
                .put("positioned", entry.positioned).put("view_bound", entry.viewBound)
                .put("last_reason", entry.lastReason.name)
                .put("last_error_class", entry.lastErrorClass ?: JSONObject.NULL))
        }
    }
}
