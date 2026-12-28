package bk.launcher.lauso.hook;

import bk.launcher.lauso.MenuStyle;

/** One bounded native capture decision per popup opening. Contains no image ownership. */
final class PopupRawSourceState {
    enum Route { NATIVE, RAW, HANDLED }

    private static final int MAX_EDGE = 4096;
    private static final long MAX_DESKTOP_PIXELS = 4_194_304L;
    private static final long MAX_BORROWED_BYTES = 24L * 1024L * 1024L;
    private boolean attempted;
    private boolean completed;
    private boolean ready;
    private boolean released;
    private String reason;

    PopupRawSourceState(boolean hookAvailable) {
        reason = hookAvailable ? "raw_not_requested" : "raw_hook_unavailable";
    }

    Route route(MenuStyle style, boolean disableBackdrop, int api, boolean current, boolean mainThread,
                boolean consumersExcluded, boolean nativeWorkspaceRepair, int width, int height) {
        if (released || style != MenuStyle.GLASS || api < 33 || !current || !mainThread) {
            return Route.NATIVE;
        }
        if (!disableBackdrop) {
            nativeFallback("native_backdrop_enabled");
            return Route.NATIVE;
        }
        // Never retry either the raw path or the original full-screen capture after starting.
        if (attempted) return Route.HANDLED;
        if (!consumersExcluded) {
            reason = "raw_consumers_not_excluded";
            return Route.NATIVE;
        }
        if (nativeWorkspaceRepair) {
            reason = "raw_native_workspace_repair";
            return Route.NATIVE;
        }
        if (!fitsDesktop(width, height)) {
            reason = "raw_source_limit";
            return Route.NATIVE;
        }
        attempted = true;
        reason = "raw_pending";
        return Route.RAW;
    }

    void nativeFallback(String value) {
        if (!attempted && !released) reason = value;
    }

    boolean complete(boolean supported, long wallpaperBytes, long desktopBytes) {
        if (!attempted || completed || released) return false;
        completed = true;
        if (!supported) reason = "raw_source_incomplete";
        else if (!fitsPair(wallpaperBytes, desktopBytes)) reason = "raw_source_limit";
        else {
            ready = true;
            reason = "ready";
        }
        return ready;
    }

    void fail(String value) {
        if (released) return;
        completed = true;
        ready = false;
        reason = value;
    }

    void release() {
        released = true;
        ready = false;
    }

    boolean attempted() { return attempted; }
    boolean ready() { return ready && !released; }
    String reason() { return reason; }

    static boolean needsNativeWorkspaceRepair(boolean workspacePresent, int layerType, boolean stackHardware) {
        // View.LAYER_TYPE_HARDWARE == 2. This mirrors the native loadBlurDragLayer precondition.
        return workspacePresent && layerType == 2 && stackHardware;
    }

    static boolean fitsDesktop(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_EDGE && height <= MAX_EDGE
                && (long) width * height <= MAX_DESKTOP_PIXELS;
    }

    static long retainedBytes(int width, int height, int allocationBytes) {
        if (!fitsDesktop(width, height) || allocationBytes <= 0) return -1L;
        // Allocation bytes cover wider formats/stride. Four bytes per pixel is the minimum
        // budget even if a driver reports less; this remains an estimate, not GPU accounting.
        return Math.max((long) width * height * 4L, allocationBytes);
    }

    static boolean fitsPair(long wallpaperBytes, long desktopBytes) {
        return wallpaperBytes > 0L && desktopBytes > 0L
                && wallpaperBytes <= MAX_BORROWED_BYTES
                && desktopBytes <= MAX_BORROWED_BYTES - wallpaperBytes;
    }
}
