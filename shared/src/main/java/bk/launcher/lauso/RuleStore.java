package bk.launcher.lauso;

import android.content.Context;

import java.util.List;
import java.util.regex.Pattern;

/** Rule validation for the editor and immutable snapshot access for Launcher hooks. */
public final class RuleStore {
    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\x00-\\x1F\\x7F-\\x9F]+");

    private RuleStore() {
    }

    public static List<SloganRule> read(Context context) {
        return ConfigurationClient.snapshot().getRules();
    }

    public static SloganRule find(Context context, String packageName) {
        if (packageName == null) return null;
        for (SloganRule rule : read(context)) {
            if (packageName.equals(rule.getPackageName())) return rule;
        }
        return null;
    }

    public static boolean isValid(String packageName, String title, String subtitle, String toastMessage) {
        if (packageName == null || title == null || subtitle == null || toastMessage == null) return false;
        try {
            ModuleConfig.validateRule(new SloganRule(packageName, title, subtitle, toastMessage));
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static String cleanTitle(String value) { return cleanText(value); }
    public static String cleanSubtitle(String value) { return cleanText(value); }
    public static String cleanToastMessage(String value) { return cleanText(value); }

    private static String cleanText(String value) {
        if (value == null) return "";
        return CONTROL_CHARACTERS.matcher(value).replaceAll(" ").trim();
    }

    public static int maxTitleLength() { return ConfigurationContract.MAX_TITLE_LENGTH; }
    public static int maxSubtitleLength() { return ConfigurationContract.MAX_SUBTITLE_LENGTH; }
    public static int maxToastLength() { return ConfigurationContract.MAX_TOAST_LENGTH; }
    public static int maxRules() { return ConfigurationContract.MAX_RULES; }
}
