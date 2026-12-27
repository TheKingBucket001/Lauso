package bk.launcher.lauso.hook;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import bk.launcher.lauso.ConfigurationClient;
import bk.launcher.lauso.ConfigurationContract;
import bk.launcher.lauso.ModuleConfig;

/** Opt-in diagnostics in the Launcher process. No user-authored text enters this logger. */
final class HookDiagnostics {
    private static final String TAG = "LauSo.Debug";
    private static final String MODULE_PACKAGE = "bk.launcher.lauso";
    private static final int MAX_LINES_PER_SECOND = 40;
    private static final int MAX_INSTALL_RESULTS = 32;
    private static final Object INSTALL_LOCK = new Object();
    private static final Object RATE_LOCK = new Object();
    private static final Map<String, String> INSTALL_RESULTS = new LinkedHashMap<>();
    private static final AtomicBoolean initializationScheduled = new AtomicBoolean();
    private static volatile boolean initialized;
    private static volatile boolean enabled;
    private static volatile Context applicationContext;
    private static volatile Handler handler;
    private static int apiVersion;
    private static long windowStart;
    private static int linesInWindow;
    private static int dropped;
    private static boolean flushScheduled;

    private HookDiagnostics() {
    }

    static void initializeFromPopup(Object popup) {
        if (initialized) return;
        try {
            if (popup instanceof View) initialize(((View) popup).getContext());
        } catch (Throwable ignored) {
        }
    }

    static void start(int version) {
        try {
            synchronized (INSTALL_LOCK) {
                apiVersion = version;
            }
            if (initialized || !initializationScheduled.compareAndSet(false, true)) return;
            Handler mainHandler = new Handler(Looper.getMainLooper());
            mainHandler.post(new Runnable() {
                private int attemptsRemaining = 20;

                @Override
                public void run() {
                    try {
                        if (!initialized) {
                            Class<?> activityThread = Class.forName("android.app.ActivityThread");
                            Object application = activityThread.getMethod("currentApplication").invoke(null);
                            if (application instanceof Context) initialize((Context) application);
                        }
                    } catch (Throwable ignored) {
                        // A missing Application at package-ready time is normal.
                    }
                    if (!initialized && --attemptsRemaining > 0) {
                        try {
                            mainHandler.postDelayed(this, 250L);
                        } catch (Throwable ignored) {
                            initializationScheduled.set(false);
                        }
                    } else {
                        initializationScheduled.set(false);
                    }
                }
            });
        } catch (Throwable ignored) {
            initializationScheduled.set(false);
        }
    }

    static void initialize(Context context) {
        if (initialized || context == null) return;
        try {
            synchronized (INSTALL_LOCK) {
                if (initialized) return;
                Context appContext = context.getApplicationContext();
                applicationContext = appContext == null ? context : appContext;
                handler = new Handler(Looper.getMainLooper());
                ConfigurationClient.addListener(new ConfigurationClient.Listener() {
                    @Override
                    public void onSnapshotChanged(ModuleConfig snapshot) {
                        applyConfiguration(snapshot);
                    }

                    @Override
                    public void onReadFailure(String operation, Throwable error) {
                        failure(operation, error);
                    }
                });
                ConfigurationClient.initialize(applicationContext);
                initialized = true;
            }
        } catch (Throwable ignored) {
            // Logging must never determine whether a Launcher hook succeeds.
        }
    }

    private static void applyConfiguration(ModuleConfig snapshot) {
        try {
            boolean next = snapshot.isDiagnosticsEnabled();
            boolean previous = enabled;
            enabled = next;
            if (next && !previous) {
                emitSnapshot();
            }
            if (next) write("event=configuration_loaded schema=" + ConfigurationContract.SCHEMA_VERSION
                    + " revision=" + snapshot.getRevision()
                    + " menu_style=" + snapshot.getAppearance().getMenuStyle().getWireValue());
        } catch (Throwable ignored) {
            // Keep the last valid diagnostic mode if a diagnostic callback itself fails.
        }
    }

    /** Installation runs once; retain bounded results so enabling later still explains startup. */
    static void installation(String hook, Throwable error) {
        try {
            String outcome = error == null ? "installed" : "failed error=" + errorType(error);
            synchronized (INSTALL_LOCK) {
                if (INSTALL_RESULTS.containsKey(hook) || INSTALL_RESULTS.size() < MAX_INSTALL_RESULTS) {
                    INSTALL_RESULTS.put(hook, outcome);
                }
            }
            if (enabled) write("event=hook_install hook=" + hook + " outcome=" + outcome);
        } catch (Throwable ignored) {
        }
    }

    static void event(String event, String details) {
        if (!enabled) return;
        try {
            write("event=" + event + (details.isEmpty() ? "" : " " + details));
        } catch (Throwable ignored) {
        }
    }

    static void failure(String operation, Throwable error) {
        if (!enabled) return;
        try {
            write("event=hook_error operation=" + operation + " error=" + errorType(error));
        } catch (Throwable ignored) {
        }
    }

    static void ruleMatch(String targetPackage, boolean matched) {
        if (!enabled) return;
        try {
            write("event=rule_match target=" + safeIdentifier(targetPackage) + " matched=" + matched);
        } catch (Throwable ignored) {
        }
    }

    static void menuClick(String targetPackage) {
        if (!enabled) return;
        try {
            write("event=menu_click target=" + safeIdentifier(targetPackage));
        } catch (Throwable ignored) {
        }
    }

    static void verification(boolean requestPresent, boolean accepted) {
        if (!enabled) return;
        try {
            write("event=verification request_present=" + requestPresent + " accepted=" + accepted
                    + " cached_revision=" + ConfigurationClient.snapshot().getRevision());
            write("event=popup_material_snapshot " + PopupMaterialSession.snapshotStatus());
        } catch (Throwable ignored) {
        }
    }

    private static void emitSnapshot() {
        try {
            event("debug_mode", "enabled=true");
            PackageInfo info = applicationContext.getPackageManager().getPackageInfo(MODULE_PACKAGE, 0);
            long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            write("event=module_version package=" + MODULE_PACKAGE + " version="
                    + safeIdentifier(info.versionName) + " code=" + code);
        } catch (Throwable error) {
            failure("module_version", error);
        }
        try {
            Map<String, String> snapshot;
            int version;
            synchronized (INSTALL_LOCK) {
                snapshot = new LinkedHashMap<>(INSTALL_RESULTS);
                version = apiVersion;
            }
            write("event=hook_snapshot api=" + version + " recorded=" + snapshot.size());
            write("event=popup_material_snapshot " + PopupMaterialSession.snapshotStatus());
            for (Map.Entry<String, String> result : snapshot.entrySet()) {
                write("event=hook_install hook=" + result.getKey() + " outcome=" + result.getValue());
            }
        } catch (Throwable ignored) {
        }
    }

    private static String errorType(Throwable error) {
        if (error == null) return "unknown";
        String type = error.getClass().getName();
        Throwable cause = error.getCause();
        return cause == null || cause == error ? type : type + ":" + cause.getClass().getName();
    }

    private static String safeIdentifier(String value) {
        if (value == null) return "unknown";
        String safe = value.replace('\n', '_').replace('\r', '_').replace(' ', '_');
        return safe.length() > 120 ? safe.substring(0, 120) : safe;
    }

    private static void write(String line) {
        if (!enabled) return;
        try {
            synchronized (RATE_LOCK) {
                if (!enabled) return;
                long now = SystemClock.uptimeMillis();
                if (now - windowStart >= 1000L) {
                    int previousDropped = dropped;
                    windowStart = now;
                    linesInWindow = 0;
                    dropped = 0;
                    if (previousDropped > 0) printLocked("event=rate_limit dropped=" + previousDropped);
                }
                if (linesInWindow < MAX_LINES_PER_SECOND) {
                    printLocked(line);
                } else {
                    if (dropped < Integer.MAX_VALUE) dropped++;
                    scheduleFlushLocked(now);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void printLocked(String line) {
        linesInWindow++;
        Log.i(TAG, line);
    }

    private static void scheduleFlushLocked(long now) {
        if (flushScheduled || handler == null) return;
        flushScheduled = handler.postDelayed(HookDiagnostics::flushDropped,
                Math.max(1L, 1000L - (now - windowStart)));
    }

    private static void flushDropped() {
        try {
            synchronized (RATE_LOCK) {
                flushScheduled = false;
                if (!enabled || dropped == 0) return;
                long now = SystemClock.uptimeMillis();
                if (now - windowStart < 1000L) {
                    scheduleFlushLocked(now);
                    return;
                }
                int previousDropped = dropped;
                windowStart = now;
                linesInWindow = 0;
                dropped = 0;
                printLocked("event=rate_limit dropped=" + previousDropped);
            }
        } catch (Throwable ignored) {
        }
    }
}
