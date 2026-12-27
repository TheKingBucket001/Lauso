package bk.launcher.lauso;

/** Privileged debug controls use the same configuration and repository as the UI. */
public final class DebugControlContract {
    public static final String METHOD_CONFIGURE = "debug_configure";
    public static final String EXTRA_EXPECTED_REVISION = "expected_revision";
    public static final String EXTRA_CONFIG_JSON = ConfigurationContract.BUNDLE_CONFIG_JSON;
    public static final String EXTRA_ACCEPTED = "accepted";
    public static final String EXTRA_REASON = "reason";
    public static final String EXTRA_REVISION = "revision";

    private DebugControlContract() {
    }

    /** Launcher and unrelated apps never receive configuration write access. */
    public static boolean isControllerUid(int uid) {
        return uid == 0 || uid == 2000;
    }
}
