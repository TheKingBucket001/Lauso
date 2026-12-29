package bk.launcher.lauso;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** The only configuration schema shared by the management app and Launcher. */
public final class ConfigurationContract {
    public static final String AUTHORITY = "bk.launcher.lauso.config";
    public static final String METHOD_READ_SNAPSHOT = "read_snapshot";
    public static final String SNAPSHOT_URI = "content://" + AUTHORITY + "/snapshot";
    public static final String BUNDLE_CONFIG_JSON = "config_json";
    // A read-only distribution copy. Repository storage remains the only writable authority.
    public static final String REMOTE_PREFERENCES_GROUP = "confirmed_configuration_v2";
    public static final String REMOTE_SNAPSHOT_KEY = "snapshot";
    public static final int SCHEMA_VERSION = 2;
    public static final int MAX_CONFIG_BYTES = 128 * 1024;
    public static final int MAX_RULES = 64;
    public static final int MAX_TITLE_LENGTH = 72;
    public static final int MAX_SUBTITLE_LENGTH = 88;
    public static final int MAX_TOAST_LENGTH = 120;

    public static final String KEY_MENU_STYLE = "appearance.menuStyle";
    public static final String KEY_COMPACT = "appearance.compact";
    public static final String KEY_VISUAL_COMFORT = "appearance.visualComfort";
    public static final String KEY_DISABLE_BACKDROP = "appearance.disableBackdrop";
    public static final String KEY_DIAGNOSTICS = "diagnosticsEnabled";
    public static final String MENU_KEY_PREFIX = "menu.";

    public static final String DISABLE_LONG_PRESS_MENU = "disable_long_press_menu";
    public static final String HIDE_DEEP_SHORTCUTS = "hide_long_press_deep_shortcuts";
    public static final String HIDE_PRIVACY_LOCK = "hide_long_press_privacy_lock";
    public static final String HIDE_CLOSE_PRIVACY_LOCK = "hide_long_press_close_privacy_lock";
    public static final String HIDE_APP_INFO = "hide_long_press_app_info";
    public static final String HIDE_APP_UNINSTALL = "hide_long_press_app_uninstall";
    public static final String HIDE_APP_SHARE = "hide_long_press_app_share";
    public static final String HIDE_APP_EDIT = "hide_long_press_app_edit";
    public static final String HIDE_SERVICE_CARD = "hide_long_press_service_card";

    private static final List<String> MENU_OPTIONS = Collections.unmodifiableList(Arrays.asList(
            DISABLE_LONG_PRESS_MENU, HIDE_DEEP_SHORTCUTS, HIDE_PRIVACY_LOCK,
            HIDE_CLOSE_PRIVACY_LOCK, HIDE_APP_INFO, HIDE_APP_UNINSTALL,
            HIDE_APP_SHARE, HIDE_APP_EDIT, HIDE_SERVICE_CARD));

    private ConfigurationContract() {
    }

    public static List<String> menuOptionIds() {
        return MENU_OPTIONS;
    }

    public static boolean isKnownMenuOption(String option) {
        return MENU_OPTIONS.contains(option);
    }

    public static String menuBooleanKey(String option) {
        if (!isKnownMenuOption(option)) throw new IllegalArgumentException("Unknown menu option");
        return MENU_KEY_PREFIX + option;
    }
}
