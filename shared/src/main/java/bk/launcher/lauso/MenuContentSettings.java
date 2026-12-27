package bk.launcher.lauso;

import java.util.List;

/** Fixed menu option IDs and runtime reads from the validated configuration snapshot. */
public final class MenuContentSettings {
    public static final String DISABLE_LONG_PRESS_MENU = ConfigurationContract.DISABLE_LONG_PRESS_MENU;
    public static final String HIDE_DEEP_SHORTCUTS = ConfigurationContract.HIDE_DEEP_SHORTCUTS;
    public static final String HIDE_PRIVACY_LOCK = ConfigurationContract.HIDE_PRIVACY_LOCK;
    public static final String HIDE_CLOSE_PRIVACY_LOCK = ConfigurationContract.HIDE_CLOSE_PRIVACY_LOCK;
    public static final String HIDE_APP_INFO = ConfigurationContract.HIDE_APP_INFO;
    public static final String HIDE_APP_UNINSTALL = ConfigurationContract.HIDE_APP_UNINSTALL;
    public static final String HIDE_APP_SHARE = ConfigurationContract.HIDE_APP_SHARE;
    public static final String HIDE_APP_EDIT = ConfigurationContract.HIDE_APP_EDIT;
    public static final String HIDE_SERVICE_CARD = ConfigurationContract.HIDE_SERVICE_CARD;

    private MenuContentSettings() {
    }

    public static List<String> allOptions() {
        return ConfigurationContract.menuOptionIds();
    }

    public static boolean isKnown(String option) {
        return ConfigurationContract.isKnownMenuOption(option);
    }

    public static boolean read(String option) {
        return isKnown(option) && ConfigurationClient.snapshot().isMenuEnabled(option);
    }
}
