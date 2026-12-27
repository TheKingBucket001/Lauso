package bk.launcher.lauso;

import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Asynchronous process-local client. Runtime readers only access the immutable snapshot. */
public final class ConfigurationClient {
    public interface Listener {
        /** Invoked on the configuration worker, including the current snapshot after registration. */
        void onSnapshotChanged(ModuleConfig snapshot);

        /** Invoked on the configuration worker; the last good snapshot remains available. */
        void onReadFailure(String operation, Throwable error);
    }

    public interface VerificationCallback {
        /** A successful result is freshly read and published, never a last-good cached value. */
        void onResult(ModuleConfig freshSnapshot, Throwable error);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean INITIALIZATION_REQUESTED = new AtomicBoolean();
    private static final AtomicBoolean REFRESH_QUEUED = new AtomicBoolean();
    private static final ScheduledThreadPoolExecutor WORKER = createWorker();
    private static volatile ModuleConfig snapshot = ModuleConfig.defaults();
    private static volatile boolean ready;

    // These fields are owned exclusively by WORKER.
    private static Context applicationContext;
    private static ContentObserver observer;
    private static ScheduledFuture<?> retry;
    private static ScheduledFuture<?> reconciliation;
    private static int retryAttempt;

    private ConfigurationClient() {
    }

    /** No Binder calls, locks, parsing, or lazy refresh on the runtime read path. */
    public static ModuleConfig snapshot() {
        return snapshot;
    }

    public static boolean isReady() {
        return ready;
    }

    /** Schedules initialization without waiting for the provider or the worker. */
    public static void initialize(Context context) {
        if (context == null || !INITIALIZATION_REQUESTED.compareAndSet(false, true)) return;
        try {
            WORKER.execute(() -> {
                try {
                    Context appContext = context.getApplicationContext();
                    applicationContext = appContext == null ? context : appContext;
                    requestRefresh();
                } catch (Throwable error) {
                    INITIALIZATION_REQUESTED.set(false);
                    notifyFailure("context.initialize", error);
                }
            });
        } catch (Throwable ignored) {
            INITIALIZATION_REQUESTED.set(false);
        }
    }

    public static void addListener(Listener listener) {
        if (listener == null) return;
        try {
            if (!LISTENERS.addIfAbsent(listener)) return;
            WORKER.execute(() -> notifySnapshot(listener, snapshot));
        } catch (Throwable ignored) {
            LISTENERS.remove(listener);
        }
    }

    public static void removeListener(Listener listener) {
        if (listener == null) return;
        try {
            LISTENERS.remove(listener);
        } catch (Throwable ignored) {
        }
    }

    /** Coalesces a burst into one queued read plus, at most, one read after an active read. */
    public static void requestRefresh() {
        if (!INITIALIZATION_REQUESTED.get() || !REFRESH_QUEUED.compareAndSet(false, true)) return;
        try {
            WORKER.execute(() -> {
                REFRESH_QUEUED.set(false);
                refreshOnWorker();
            });
        } catch (Throwable ignored) {
            REFRESH_QUEUED.set(false);
        }
    }

    /**
     * Explicit asynchronous verification. Runtime rendering must continue using snapshot().
     * The caller may cancel(false) to remove expired work before it starts. Cancellation must
     * not interrupt an in-flight provider call; its result still uses the normal callback guard.
     */
    public static ScheduledFuture<?> refreshForVerification(VerificationCallback callback) {
        if (callback == null) return null;
        try {
            return WORKER.schedule(() -> {
                ModuleConfig fresh = null;
                Throwable failure = null;
                try {
                    fresh = refreshOnWorker();
                    if (fresh == null) failure = new IllegalStateException("Fresh configuration unavailable");
                } catch (Throwable error) {
                    failure = error;
                }
                notifyVerification(callback, fresh, failure);
            }, 0L, TimeUnit.MILLISECONDS);
        } catch (Throwable error) {
            notifyVerification(callback, null, error);
            return null;
        }
    }

    private static void notifyVerification(
            VerificationCallback callback, ModuleConfig fresh, Throwable failure) {
        try {
            callback.onResult(fresh, failure);
        } catch (Throwable ignored) {
            // A verification client must not terminate the configuration worker.
        }
    }

    private static ScheduledThreadPoolExecutor createWorker() {
        ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(() -> {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                } catch (Throwable ignored) {
                }
                task.run();
            }, "LauSo.Configuration");
            thread.setDaemon(true);
            return thread;
        });
        worker.setRemoveOnCancelPolicy(true);
        return worker;
    }

    private static ModuleConfig refreshOnWorker() {
        if (applicationContext == null) return null;
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        if (reconciliation != null) {
            reconciliation.cancel(false);
            reconciliation = null;
        }
        boolean observing = ensureObserver();
        String json;
        try {
            Bundle response = applicationContext.getContentResolver().call(
                    Uri.parse(ConfigurationContract.SNAPSHOT_URI),
                    ConfigurationContract.METHOD_READ_SNAPSHOT, null, null);
            if (response == null) throw new IllegalStateException("Missing configuration response");
            json = response.getString(ConfigurationContract.BUNDLE_CONFIG_JSON);
            if (json == null) throw new IllegalStateException("Missing configuration snapshot");
        } catch (Throwable error) {
            notifyFailure("snapshot.read", error);
            scheduleRetry();
            return null;
        }

        final ModuleConfig next;
        try {
            next = ModuleConfigCodec.decode(json);
            if (next == null) throw new IllegalStateException("Missing decoded configuration");
        } catch (Throwable error) {
            notifyFailure("snapshot.decode", error);
            scheduleRetry();
            return null;
        }

        // Only a fully validated immutable object can replace the current snapshot.
        boolean changed = !ready || !next.equals(snapshot);
        snapshot = next;
        ready = true;
        if (changed) {
            for (Listener listener : LISTENERS) notifySnapshot(listener, next);
        }
        if (observing) {
            retryAttempt = 0;
            scheduleReconciliation();
        } else {
            scheduleRetry();
        }
        return next;
    }

    private static boolean ensureObserver() {
        if (observer != null) return true;
        try {
            // Binder callbacks only enqueue work. Registration and all reads stay on WORKER.
            ContentObserver candidate = new ContentObserver(null) {
                @Override
                public void onChange(boolean selfChange) {
                    requestRefresh();
                }
            };
            applicationContext.getContentResolver().registerContentObserver(
                    Uri.parse(ConfigurationContract.SNAPSHOT_URI), false, candidate);
            observer = candidate;
            return true;
        } catch (Throwable error) {
            notifyFailure("observer.register", error);
            return false;
        }
    }

    private static void scheduleRetry() {
        if (REFRESH_QUEUED.get() || retry != null) return;
        long delay;
        switch (Math.min(retryAttempt++, 4)) {
            case 0: delay = 250L; break;
            case 1: delay = 1000L; break;
            case 2: delay = 5000L; break;
            case 3: delay = 15000L; break;
            default: delay = 30000L;
        }
        try {
            retry = WORKER.schedule(() -> {
                retry = null;
                requestRefresh();
            }, delay, TimeUnit.MILLISECONDS);
        } catch (Throwable error) {
            notifyFailure("snapshot.retry", error);
        }
    }

    /** A lost observer notification must not leave this process stale indefinitely. */
    private static void scheduleReconciliation() {
        if (REFRESH_QUEUED.get() || reconciliation != null) return;
        try {
            reconciliation = WORKER.schedule(() -> {
                reconciliation = null;
                requestRefresh();
            }, 60L, TimeUnit.SECONDS);
        } catch (Throwable error) {
            notifyFailure("snapshot.reconcile", error);
        }
    }

    private static void notifySnapshot(Listener listener, ModuleConfig next) {
        try {
            listener.onSnapshotChanged(next);
        } catch (Throwable ignored) {
            // A diagnostic listener cannot prevent another listener or snapshot publication.
        }
    }

    private static void notifyFailure(String operation, Throwable error) {
        for (Listener listener : LISTENERS) {
            try {
                listener.onReadFailure(operation, error);
            } catch (Throwable ignored) {
            }
        }
    }
}
