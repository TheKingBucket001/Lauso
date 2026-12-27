package bk.launcher.lauso.hook;

import java.util.concurrent.atomic.AtomicLong;

import bk.launcher.lauso.MenuStyle;
import bk.launcher.lauso.ModuleConfig;
import bk.launcher.lauso.SloganRule;

/** One immutable configuration and one resource generation for a popup opening. */
final class PopupMaterialSession {
    private static final AtomicLong NEXT = new AtomicLong();
    private static volatile long publishedGeneration;
    private static volatile String publishedStatus =
            "session=0;configRevision=-1;requested=none;effective=none;backend=none;reason=no_menu";

    final long generation = NEXT.incrementAndGet();
    final ModuleConfig config;
    private boolean released;
    private String effective = "none";
    private String backend = "none";
    private String reason = "opening";

    PopupMaterialSession(ModuleConfig config) {
        if (config == null) throw new IllegalArgumentException("Missing popup snapshot");
        this.config = config;
        publish();
    }

    MenuStyle style() { return config.getAppearance().getMenuStyle(); }
    boolean compact() { return config.getAppearance().isCompact(); }
    boolean comfort() { return compact() && config.getAppearance().isVisualComfort(); }
    boolean disableBackdrop() { return config.getAppearance().isDisableBackdrop(); }
    boolean isActive() { return !released; }

    SloganRule findRule(String packageName) {
        for (SloganRule rule : config.getRules()) {
            if (rule.getPackageName().equals(packageName)) return rule;
        }
        return null;
    }

    void report(String nextEffective, String nextBackend, String nextReason) {
        if (released || (effective.equals(nextEffective) && backend.equals(nextBackend)
                && reason.equals(nextReason))) return;
        effective = nextEffective;
        backend = nextBackend;
        reason = nextReason;
        publish();
    }

    /** Returns false on a second release; a stale owner must not release its successor. */
    boolean release() {
        if (released) return false;
        released = true;
        effective = "none";
        backend = "none";
        reason = "closed";
        publish();
        return true;
    }

    private void publish() {
        final String status;
        synchronized (PopupMaterialSession.class) {
            if (generation < publishedGeneration) return;
            publishedGeneration = generation;
            publishedStatus = "session=" + generation + ";configRevision=" + config.getRevision()
                    + ";requested=" + style().getWireValue() + ";effective=" + effective
                    + ";backend=" + backend + ";reason=" + reason;
            status = publishedStatus;
        }
        // report() filters unchanged states; this is event-level, never a per-frame log.
        HookDiagnostics.event("popup_material", status);
    }

    /** Immutable event snapshot. No View traversal, IPC, user text or configuration reread. */
    static String snapshotStatus() { return publishedStatus; }
}
