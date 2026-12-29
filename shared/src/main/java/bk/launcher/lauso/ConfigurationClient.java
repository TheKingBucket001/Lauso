package bk.launcher.lauso;

import android.os.Process;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Asynchronous process-local client. Runtime readers only access the immutable snapshot. */
public final class ConfigurationClient {
    /** Supplies the framework's read-only distribution of a confirmed configuration document. */
    public interface Source {
        /**
         * Registers change notifications without starting the management application. A failed
         * registration must leave no listener behind, or a later attempt must be idempotent.
         */
        void subscribe(Runnable onChanged) throws Exception;

        /** Returns the complete schema document, or fails when no confirmed copy is available. */
        String read() throws Exception;
    }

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
    private static final AtomicBoolean REFRESH_SIGNALLED = new AtomicBoolean();
    private static final ScheduledThreadPoolExecutor WORKER = createWorker();
    private static volatile ModuleConfig snapshot = ModuleConfig.defaults();
    private static volatile boolean ready;

    // These fields are owned exclusively by WORKER.
    private static Source source;
    private static boolean subscribed;
    private static ScheduledFuture<?> retry;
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

    /** Installs one source for this process without waiting for registration or its first read. */
    public static void initialize(Source initialSource) {
        if (initialSource == null || !INITIALIZATION_REQUESTED.compareAndSet(false, true)) return;
        try {
            WORKER.execute(() -> {
                source = initialSource;
                requestRefresh();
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

    /** An external change starts a fresh, bounded attempt and coalesces notification bursts. */
    public static void requestRefresh() {
        queueRefresh(true);
    }

    private static void queueRefresh(boolean signalled) {
        if (!INITIALIZATION_REQUESTED.get()) return;
        if (signalled) REFRESH_SIGNALLED.set(true);
        if (!REFRESH_QUEUED.compareAndSet(false, true)) return;
        try {
            WORKER.execute(() -> {
                REFRESH_QUEUED.set(false);
                if (REFRESH_SIGNALLED.getAndSet(false)) retryAttempt = 0;
                refreshOnWorker();
            });
        } catch (Throwable ignored) {
            REFRESH_QUEUED.set(false);
        }
    }

    /**
     * Explicit asynchronous verification. Runtime rendering must continue using snapshot().
     * The caller may cancel(false) to remove expired work before it starts. Cancellation must
     * not interrupt an in-flight source read; its result still uses the normal callback guard.
     */
    public static ScheduledFuture<?> refreshForVerification(VerificationCallback callback) {
        if (callback == null) return null;
        try {
            return WORKER.schedule(() -> {
                ModuleConfig fresh = null;
                Throwable failure = null;
                try {
                    retryAttempt = 0;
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
        if (source == null) return null;
        if (retry != null) {
            retry.cancel(false);
            retry = null;
        }
        boolean observing = ensureSubscribed();
        String json;
        try {
            json = source.read();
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

        if (ready && next.getRevision() < snapshot.getRevision()) {
            notifyFailure("snapshot.stale", new IllegalStateException(
                    "Configuration revision regressed from " + snapshot.getRevision()
                            + " to " + next.getRevision()));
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
        } else {
            scheduleRetry();
        }
        return next;
    }

    private static boolean ensureSubscribed() {
        if (subscribed) return true;
        try {
            // Framework callbacks only enqueue work. Registration and reads stay on WORKER.
            source.subscribe(ConfigurationClient::requestRefresh);
            subscribed = true;
            return true;
        } catch (Throwable error) {
            notifyFailure("source.subscribe", error);
            return false;
        }
    }

    private static void scheduleRetry() {
        if (REFRESH_QUEUED.get() || retry != null || retryAttempt >= 4) return;
        long delay;
        switch (retryAttempt++) {
            case 0: delay = 250L; break;
            case 1: delay = 1000L; break;
            case 2: delay = 5000L; break;
            default: delay = 15000L;
        }
        try {
            retry = WORKER.schedule(() -> {
                retry = null;
                queueRefresh(false);
            }, delay, TimeUnit.MILLISECONDS);
        } catch (Throwable error) {
            notifyFailure("snapshot.retry", error);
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
