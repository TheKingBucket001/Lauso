package bk.launcher.lauso

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** One-way delivery of confirmed repository snapshots. The remote copy is never read as storage. */
internal object ConfigurationDistribution {
    private const val TAG = "LauSo.Distribution"
    private const val MAX_RETRIES = 2
    private val initialized = AtomicBoolean()
    private val deliveryQueued = AtomicBoolean()
    private val pendingLock = Any()
    private var latestConfirmed: ModuleConfig? = null
    private val worker = ScheduledThreadPoolExecutor(1) { action ->
        Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            } catch (_: RuntimeException) {
                // A priority adjustment must not prevent configuration delivery.
            }
            action.run()
        }, "LauSo.ConfigPublish").apply { isDaemon = true }
    }.apply { setRemoveOnCancelPolicy(true) }

    // All fields below are owned by worker; callbacks only enqueue work.
    private var application: Context? = null
    private var activeService: XposedService? = null
    private var preferences: SharedPreferences? = null
    private var acceptedSnapshot: ModuleConfig? = null
    private var retry: ScheduledFuture<*>? = null
    private var unlockReceiver: BroadcastReceiver? = null
    private val deliveryWaiters = mutableListOf<DeliveryWaiter>()

    private class DeliveryWaiter(val snapshot: ModuleConfig) {
        val result = CompletableFuture<Boolean>()
        @Volatile var timeout: ScheduledFuture<*>? = null
    }

    /** Blocking IO-only wait. Cancellation removes this waiter without interrupting Binder work. */
    @Throws(InterruptedException::class)
    fun awaitDelivery(snapshot: ModuleConfig, timeoutMs: Long = 4000L): Boolean {
        if (timeoutMs <= 0L) return false
        val timeout = timeoutMs.coerceAtMost(4000L)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)
        val waiter = DeliveryWaiter(snapshot)
        try {
            worker.execute {
                if (waiter.result.isDone) return@execute
                if (hasDelivered(snapshot)) {
                    waiter.result.complete(true)
                    return@execute
                }
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) {
                    waiter.result.complete(false)
                    return@execute
                }
                deliveryWaiters.add(waiter)
                waiter.timeout = worker.schedule({ finishWaiter(waiter, false) },
                    remaining, TimeUnit.NANOSECONDS)
                if (waiter.result.isDone) {
                    discardWaiter(waiter)
                } else if (activeService != null && retry == null && !deliveryQueued.get()) {
                    // Explicit checks may retry a previously failed delivery, but never install
                    // the supplied snapshot as canonical data or create periodic polling.
                    deliver(MAX_RETRIES)
                }
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) return false
            return waiter.result.get(remaining, TimeUnit.NANOSECONDS)
        } catch (cancelled: InterruptedException) {
            waiter.result.cancel(false)
            throw cancelled
        } catch (_: TimeoutException) {
            return false
        } catch (failure: ExecutionException) {
            report("delivery_wait", failure)
            return false
        } catch (failure: RuntimeException) {
            report("delivery_wait", failure)
            return false
        } finally {
            waiter.result.cancel(false)
            waiter.timeout?.cancel(false)
            enqueue { discardWaiter(waiter) }
        }
    }

    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val app = context.applicationContext ?: context
        enqueue {
            application = app
            ConfigurationRepository.addConfirmedSnapshotListener(::offerConfirmed)
            try {
                // Cached service binders may synchronously call this listener. Even registration
                // stays off the main thread; no callback does disk or service work inline.
                XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                    override fun onServiceBind(service: XposedService) {
                        enqueue { bind(service) }
                    }

                    override fun onServiceDied(service: XposedService) {
                        enqueue {
                            if (activeService === service) {
                                cancelRetry()
                                activeService = null
                                preferences = null
                                acceptedSnapshot = null
                            }
                        }
                    }
                })
            } catch (failure: RuntimeException) {
                report("service_listener", failure)
            }
        }
    }

    private fun offerConfirmed(snapshot: ModuleConfig) {
        synchronized(pendingLock) {
            val previous = latestConfirmed
            if (previous != null && snapshot.revision < previous.revision) return
            latestConfirmed = snapshot
        }
        if (!deliveryQueued.compareAndSet(false, true)) return
        try {
            worker.execute {
                deliveryQueued.set(false)
                cancelRetry()
                deliver(MAX_RETRIES)
            }
        } catch (failure: RuntimeException) {
            deliveryQueued.set(false)
            report("delivery_queue", failure)
        }
    }

    private fun bind(service: XposedService) {
        try {
            if (service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L) return
        } catch (failure: RuntimeException) {
            report("service_capability", failure)
            return
        }
        if (activeService !== service) {
            cancelRetry()
            activeService = service
            preferences = null
            acceptedSnapshot = null
        }
        seedFromRepository()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // API 26-32 lacks the flags overload.
    private fun seedFromRepository() {
        val app = application ?: return
        try {
            val users = app.getSystemService(UserManager::class.java)
            if (users == null || !users.isUserUnlocked) {
                if (unlockReceiver == null) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            if (intent.action == Intent.ACTION_USER_UNLOCKED) {
                                enqueue { seedFromRepository() }
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= 33) {
                        app.registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED),
                            Context.RECEIVER_NOT_EXPORTED)
                    } else {
                        app.registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
                    }
                    unlockReceiver = receiver
                    // Close the gap between the first unlock check and receiver registration.
                    if (users?.isUserUnlocked == true) seedFromRepository()
                }
                return
            }
            unlockReceiver?.let { receiver ->
                app.unregisterReceiver(receiver)
                unlockReceiver = null
            }
            // read() publishes only a fully validated canonical snapshot. A failure does not
            // replace it with defaults, read remote data, or start a repeating wake-up loop.
            ConfigurationRepository.read(app)
        } catch (failure: RuntimeException) {
            report("canonical_seed", failure)
        } catch (failure: java.io.IOException) {
            report("canonical_seed", failure)
        }
    }

    private fun deliver(retriesRemaining: Int) {
        val service = activeService ?: return
        val snapshot = synchronized(pendingLock) { latestConfirmed } ?: return
        if (snapshot == acceptedSnapshot) {
            completeDeliveredWaiters()
            return
        }
        try {
            val remote = preferences ?: service.getRemotePreferences(
                ConfigurationContract.REMOTE_PREFERENCES_GROUP).also { preferences = it }
            val encoded = ModuleConfigCodec.encode(snapshot)
            // RemotePreferences changes its local map before Binder commit. Never consult that
            // map to infer acknowledgement, especially after commit() returned false.
            if (!remote.edit().putString(ConfigurationContract.REMOTE_SNAPSHOT_KEY, encoded).commit()) {
                acceptedSnapshot = null
                report("snapshot_commit", null)
                retryDelivery(service, snapshot, retriesRemaining)
                return
            }
            acceptedSnapshot = snapshot
            completeDeliveredWaiters()
        } catch (failure: RuntimeException) {
            acceptedSnapshot = null
            report("snapshot_commit", failure)
            retryDelivery(service, snapshot, retriesRemaining)
        }
    }

    private fun retryDelivery(service: XposedService, failed: ModuleConfig, retriesRemaining: Int) {
        if (activeService !== service || deliveryQueued.get()) return
        if (retriesRemaining <= 0) {
            deliveryWaiters.toList().filter { it.snapshot.revision <= failed.revision }
                .forEach { finishWaiter(it, false) }
            return
        }
        try {
            retry = worker.schedule({
                retry = null
                if (activeService === service) deliver(retriesRemaining - 1)
            }, 1000L, TimeUnit.MILLISECONDS)
        } catch (failure: RuntimeException) {
            report("delivery_retry", failure)
            deliveryWaiters.toList().filter { it.snapshot.revision <= failed.revision }
                .forEach { finishWaiter(it, false) }
        }
    }

    private fun hasDelivered(snapshot: ModuleConfig): Boolean {
        val accepted = acceptedSnapshot ?: return false
        return accepted == snapshot || accepted.revision > snapshot.revision
    }

    private fun completeDeliveredWaiters() {
        deliveryWaiters.toList().filter { hasDelivered(it.snapshot) }
            .forEach { finishWaiter(it, true) }
    }

    private fun finishWaiter(waiter: DeliveryWaiter, delivered: Boolean) {
        discardWaiter(waiter)
        waiter.result.complete(delivered)
    }

    private fun discardWaiter(waiter: DeliveryWaiter) {
        deliveryWaiters.remove(waiter)
        waiter.timeout?.cancel(false)
        waiter.timeout = null
    }

    private fun cancelRetry() {
        retry?.cancel(false)
        retry = null
    }

    private fun enqueue(action: () -> Unit) {
        try {
            worker.execute {
                try {
                    action()
                } catch (failure: Throwable) {
                    report("worker_action", failure)
                }
            }
        } catch (failure: RuntimeException) {
            report("worker_queue", failure)
        }
    }

    private fun report(operation: String, failure: Throwable?) {
        // Exception messages may contain supplied values; diagnostics record only their type.
        try {
            Log.w(TAG, "$operation failed${failure?.let { ":${it.javaClass.simpleName}" } ?: ""}")
        } catch (_: Throwable) {
            // Diagnostics never terminate delivery or interfere with repository publication.
        }
    }
}
