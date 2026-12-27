package bk.launcher.lauso

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import bk.launcher.lauso.ui.glass.GlassSourceDiagnostics

/** Persistent permission for bounded diagnostics; detailed frame capture is always explicit. */
object DebugRuntime {
    private const val TAG = "LauSo.Debug"
    private const val FILE_LIMIT = 512 * 1024L
    private val lock = Any()
    private val modeLock = Mutex()
    private val lost = AtomicInteger()
    private val writer by lazy {
        ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(256), { task -> Thread(task, "LauSo-debug-log").apply { isDaemon = true } },
            { _, _ -> lost.incrementAndGet() })
    }
    @Volatile private var app: Application? = null
    @Volatile var enabled = false
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var revision = -1L
    private val state = linkedMapOf<String, String>()

    @JvmStatic
    fun initialize(context: Context) {
        ScrollDiagnostics.initialize(context)
        synchronized(lock) {
            if (app != null) return
            val application = context.applicationContext as? Application ?: return
            app = application
            scope.launch {
                ConfigurationRepository.current.collect { snapshot ->
                    if (snapshot != null) refreshMode(snapshot)
                }
            }
        }
        event("process_start", "version=${BuildConfig.VERSION_NAME};pid=${Process.myPid()}")
    }

    private fun refreshMode(snapshot: ModuleConfig) {
        synchronized(lock) {
            if (snapshot.revision < revision) return
            revision = snapshot.revision
            val next = snapshot.isDiagnosticsEnabled
            GlassSourceDiagnostics.setEnabled(next)
            if (enabled == next) return
            if (!next) event("debug_disabled", "revision=$revision")
            enabled = next
            if (next) event("debug_enabled", "revision=$revision")
            else ScrollDiagnostics.stop("debug_disabled")
        }
    }

    /** Only the five-tap UI calls this; command endpoints cannot enable themselves. */
    suspend fun toggle(context: Context): String = modeLock.withLock {
        initialize(context)
        val committed = withContext(Dispatchers.IO) {
            val previous = ConfigurationRepository.readForUpdate(context)
            ConfigurationRepository.update(context, previous.revision) {
                it.withDiagnostics(!it.isDiagnosticsEnabled)
            }
        }
        refreshMode(committed)
        if (committed.isDiagnosticsEnabled) "已开启调试模式" else "已关闭调试模式"
    }

    fun state(name: String, value: String) {
        synchronized(lock) { state[name.take(64)] = value.take(512) }
        event(name, value)
    }

    fun event(name: String, detail: String = "") {
        if (!enabled) return
        val context = app ?: return
        val elapsed = SystemClock.elapsedRealtimeNanos()
        val safeName = name.take(80)
        val safeDetail = detail.take(1024)
        writer.execute {
            try {
                val directory = File(context.filesDir, "debug")
                if (!directory.isDirectory && !directory.mkdirs()) return@execute
                val current = File(directory, "events.jsonl")
                if (current.length() >= FILE_LIMIT) {
                    val previous = File(directory, "events.previous.jsonl")
                    if (previous.exists() && !previous.delete()) return@execute
                    if (!current.renameTo(previous)) return@execute
                }
                val record = JSONObject().put("event", safeName).put("detail", safeDetail)
                    .put("elapsedRealtimeNs", elapsed).put("pid", Process.myPid())
                    .put("dropped", lost.getAndSet(0))
                current.appendText(record.toString() + "\n", Charsets.UTF_8)
                Log.d(TAG, "$safeName $safeDetail")
            } catch (error: Exception) {
                Log.w(TAG, "Cannot persist debug event", error)
            }
        }
    }

    /** Called only after ModuleStatusProvider validates the Binder caller. */
    @JvmStatic
    fun handleCommand(context: Context, method: String, extras: Bundle): Bundle {
        if (method == DebugControlContract.METHOD_CONFIGURE) return configure(context, extras)
        if (method == "debug_stop") {
            // Stopping already-authorized work must remain available when configuration IO fails.
            // The Provider has verified the caller; no permission or stored setting changes here.
            val result = synchronized(lock) {
                Bundle().apply {
                    putBoolean("enabled", enabled)
                    putInt("pid", Process.myPid())
                    putString("version", BuildConfig.VERSION_NAME)
                    if (revision >= 0L) putLong("revision", revision)
                }
            }
            // Acceptance means queued; the caller must observe capture_state before claiming idle.
            result.putBoolean("accepted", Handler(Looper.getMainLooper()).post {
                ScrollDiagnostics.stop("requested")
            })
            return result
        }
        initialize(context)
        val snapshot = try { ConfigurationRepository.read(context) }
        catch (error: Exception) {
            return Bundle().apply { putBoolean("accepted", false); putString("reason", "configuration_unavailable") }
        }
        refreshMode(snapshot)
        val result = Bundle().apply {
            putBoolean("enabled", enabled)
            putInt("pid", Process.myPid())
            putString("version", BuildConfig.VERSION_NAME)
            putLong("revision", snapshot.revision)
        }
        if (method == "debug_status") {
            result.putBoolean("accepted", true)
            result.putBoolean("recording", ScrollDiagnostics.isRecording())
            result.putString("capture_state", ScrollDiagnostics.captureState())
            return result
        }
        if (!enabled) return result.apply {
            putBoolean("accepted", false)
            putString("reason", "debug_disabled")
        }
        when (method) {
            "debug_snapshot" -> {
                val values = synchronized(lock) { JSONObject(state.toMap()).toString() }
                result.putLong("snapshot_uptime_ms", SystemClock.uptimeMillis())
                event("snapshot", values)
                result.putString("state", values)
                result.putString("glass_sources", GlassSourceDiagnostics.snapshot().toString())
                result.putString("config_json", ModuleConfigCodec.encode(snapshot))
                result.putString("directory", File(context.filesDir, "debug").absolutePath)
                result.putBoolean("accepted", true)
            }
            "debug_capture" -> {
                @Suppress("DEPRECATION")
                val durationValue = extras.get("duration_ms")
                @Suppress("DEPRECATION")
                val labelValue = extras.get("label")
                if ((extras.containsKey("duration_ms") && durationValue !is Int)
                    || (extras.containsKey("label") && labelValue !is String)) {
                    return result.apply { putBoolean("accepted", false); putString("reason", "invalid_arguments") }
                }
                val duration = ((durationValue as? Int) ?: 15000).toLong()
                val label = (labelValue as? String) ?: "scroll"
                if (duration !in 1..30000 || !label.matches(Regex("[A-Za-z0-9_-]{1,80}"))) {
                    return result.apply { putBoolean("accepted", false); putString("reason", "invalid_arguments") }
                }
                // Acceptance reserves a queued request, not a completed recording start.
                val accepted = ScrollDiagnostics.request(context, duration, label)
                result.putBoolean("accepted", accepted)
                if (!accepted) result.putString("reason", "no_focused_activity_or_capture_busy")
            }
            else -> result.putBoolean("accepted", false)
        }
        return result
    }

    private class DebugDisabledException : IllegalStateException()

    /** Validates the command before IO, then rechecks permission inside the repository transaction. */
    private fun configure(context: Context, extras: Bundle): Bundle {
        val input = try {
            if (extras.keySet() != setOf(DebugControlContract.EXTRA_EXPECTED_REVISION,
                    DebugControlContract.EXTRA_CONFIG_JSON)) {
                return configurationResult(false, "invalid_arguments")
            }
            @Suppress("DEPRECATION")
            val expected = extras.get(DebugControlContract.EXTRA_EXPECTED_REVISION)
            @Suppress("DEPRECATION")
            val json = extras.get(DebugControlContract.EXTRA_CONFIG_JSON)
            if (expected !is Long || expected < 0L || json !is String || json.isEmpty()
                || json.length > ConfigurationContract.MAX_CONFIG_BYTES) {
                return configurationResult(false, "invalid_arguments")
            }
            val requested = ModuleConfigCodec.decode(json)
            // A controller may never enable or disable diagnostics, including when already off.
            if (requested.revision != expected || !requested.isDiagnosticsEnabled) {
                return configurationResult(false, "invalid_arguments")
            }
            expected to requested
        } catch (_: Exception) {
            return configurationResult(false, "invalid_arguments")
        }

        return try {
            initialize(context)
            val current = ConfigurationRepository.readForUpdate(context)
            refreshMode(current)
            if (!current.isDiagnosticsEnabled) return configurationResult(false, "debug_disabled", current)
            val committed = ConfigurationRepository.update(context, input.first) { locked ->
                // The UI can turn diagnostics off after the read above. This check must be under
                // the same lock as revision validation and the atomic configuration commit.
                if (!locked.isDiagnosticsEnabled) throw DebugDisabledException()
                require(input.second.isDiagnosticsEnabled == locked.isDiagnosticsEnabled)
                input.second
            }
            refreshMode(committed)
            event("debug_configure", "revision=${committed.revision}")
            configurationResult(true, "configured", committed)
        } catch (_: StaleConfigurationException) {
            currentConfigurationResult(context, "revision_conflict")
        } catch (_: DebugDisabledException) {
            currentConfigurationResult(context, "debug_disabled")
        } catch (_: ConfigurationCommitUnconfirmedException) {
            configurationResult(false, "commit_unconfirmed")
        } catch (_: ConfigurationMigrationRequiredException) {
            configurationResult(false, "migration_required")
        } catch (_: ConfigurationWriteBlockedException) {
            configurationResult(false, "configuration_read_required")
        } catch (_: Exception) {
            configurationResult(false, "configuration_unavailable")
        }
    }

    /** A conflict is reported with a fresh snapshot; it is never retried as a write. */
    private fun currentConfigurationResult(context: Context, reason: String): Bundle = try {
        val current = ConfigurationRepository.read(context)
        refreshMode(current)
        configurationResult(false, if (current.isDiagnosticsEnabled) reason else "debug_disabled", current)
    } catch (_: Exception) {
        configurationResult(false, "configuration_unavailable")
    }

    private fun configurationResult(accepted: Boolean, reason: String, snapshot: ModuleConfig? = null) =
        Bundle().apply {
            putBoolean(DebugControlContract.EXTRA_ACCEPTED, accepted)
            putString(DebugControlContract.EXTRA_REASON, reason)
            if (snapshot != null) {
                putLong(DebugControlContract.EXTRA_REVISION, snapshot.revision)
                putString(DebugControlContract.EXTRA_CONFIG_JSON, ModuleConfigCodec.encode(snapshot))
            }
        }
}
