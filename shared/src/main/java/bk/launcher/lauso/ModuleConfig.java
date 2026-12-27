package bk.launcher.lauso;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** An immutable, validated snapshot. Only the repository assigns a new revision. */
public final class ModuleConfig {
    private final long revision;
    private final List<SloganRule> rules;
    private final Appearance appearance;
    private final Map<String, Boolean> menu;
    private final boolean diagnosticsEnabled;

    public ModuleConfig(long revision, List<SloganRule> rules, Appearance appearance,
                        Map<String, Boolean> menu, boolean diagnosticsEnabled) {
        if (revision < 0) throw new IllegalArgumentException("Negative configuration revision");
        if (rules == null || rules.size() > ConfigurationContract.MAX_RULES) {
            throw new IllegalArgumentException("Invalid rule list");
        }
        if (appearance == null || menu == null) {
            throw new IllegalArgumentException("Missing configuration section");
        }
        List<SloganRule> orderedRules = new ArrayList<>(rules);
        if (orderedRules.size() > ConfigurationContract.MAX_RULES) {
            throw new IllegalArgumentException("Too many rules");
        }
        Set<String> packages = new HashSet<>();
        for (SloganRule rule : orderedRules) {
            validateRule(rule);
            if (!packages.add(rule.getPackageName())) {
                throw new IllegalArgumentException("Duplicate rule package");
            }
        }
        orderedRules.sort(Comparator.comparing(SloganRule::getPackageName));
        if (menu.size() != ConfigurationContract.menuOptionIds().size()) {
            throw new IllegalArgumentException("Unknown or missing menu option");
        }
        Map<String, Boolean> orderedMenu = new LinkedHashMap<>();
        for (String option : ConfigurationContract.menuOptionIds()) {
            Boolean value = menu.get(option);
            if (value == null) throw new IllegalArgumentException("Missing menu option");
            orderedMenu.put(option, value);
        }
        this.revision = revision;
        this.rules = Collections.unmodifiableList(orderedRules);
        this.appearance = appearance;
        this.menu = Collections.unmodifiableMap(orderedMenu);
        this.diagnosticsEnabled = diagnosticsEnabled;
    }

    public static ModuleConfig defaults() {
        Map<String, Boolean> menu = new LinkedHashMap<>();
        for (String option : ConfigurationContract.menuOptionIds()) menu.put(option, false);
        return new ModuleConfig(0, Collections.emptyList(),
                new Appearance(MenuStyle.NATIVE, false, false, false), menu, false);
    }

    public int getSchemaVersion() { return ConfigurationContract.SCHEMA_VERSION; }
    public long getRevision() { return revision; }
    public List<SloganRule> getRules() { return rules; }
    public Appearance getAppearance() { return appearance; }
    public Map<String, Boolean> getMenu() { return menu; }
    public boolean isDiagnosticsEnabled() { return diagnosticsEnabled; }

    public boolean isMenuEnabled(String option) {
        if (!ConfigurationContract.isKnownMenuOption(option)) {
            throw new IllegalArgumentException("Unknown menu option");
        }
        return menu.get(option);
    }

    public boolean getBoolean(String key) {
        if (key == null) throw new IllegalArgumentException("Missing boolean key");
        switch (key) {
            case ConfigurationContract.KEY_COMPACT: return appearance.compact;
            case ConfigurationContract.KEY_VISUAL_COMFORT: return appearance.visualComfort;
            case ConfigurationContract.KEY_DISABLE_BACKDROP: return appearance.disableBackdrop;
            case ConfigurationContract.KEY_DIAGNOSTICS: return diagnosticsEnabled;
            default:
                if (key.startsWith(ConfigurationContract.MENU_KEY_PREFIX)) {
                    return isMenuEnabled(key.substring(ConfigurationContract.MENU_KEY_PREFIX.length()));
                }
                throw new IllegalArgumentException("Unknown boolean key");
        }
    }

    public ModuleConfig withRules(List<SloganRule> value) {
        return new ModuleConfig(revision, value, appearance, menu, diagnosticsEnabled);
    }

    public ModuleConfig withAppearance(Appearance value) {
        return new ModuleConfig(revision, rules, value, menu, diagnosticsEnabled);
    }

    public ModuleConfig withMenuStyle(MenuStyle value) {
        return withAppearance(new Appearance(value, appearance.compact,
                appearance.visualComfort, appearance.disableBackdrop));
    }

    public ModuleConfig withBoolean(String key, boolean value) {
        if (key == null) throw new IllegalArgumentException("Missing boolean key");
        switch (key) {
            case ConfigurationContract.KEY_COMPACT:
                return withAppearance(new Appearance(appearance.menuStyle, value,
                        appearance.visualComfort, appearance.disableBackdrop));
            case ConfigurationContract.KEY_VISUAL_COMFORT:
                return withAppearance(new Appearance(appearance.menuStyle, appearance.compact,
                        value, appearance.disableBackdrop));
            case ConfigurationContract.KEY_DISABLE_BACKDROP:
                return withAppearance(new Appearance(appearance.menuStyle, appearance.compact,
                        appearance.visualComfort, value));
            case ConfigurationContract.KEY_DIAGNOSTICS: return withDiagnostics(value);
            default:
                if (!key.startsWith(ConfigurationContract.MENU_KEY_PREFIX)) {
                    throw new IllegalArgumentException("Unknown boolean key");
                }
                String option = key.substring(ConfigurationContract.MENU_KEY_PREFIX.length());
                if (!ConfigurationContract.isKnownMenuOption(option)) {
                    throw new IllegalArgumentException("Unknown menu option");
                }
                Map<String, Boolean> updated = new LinkedHashMap<>(menu);
                updated.put(option, value);
                return new ModuleConfig(revision, rules, appearance, updated, diagnosticsEnabled);
        }
    }

    public ModuleConfig withDiagnostics(boolean value) {
        return new ModuleConfig(revision, rules, appearance, menu, value);
    }

    public ModuleConfig withRevision(long value) {
        return new ModuleConfig(value, rules, appearance, menu, diagnosticsEnabled);
    }

    static void validateRule(SloganRule rule) {
        if (rule == null || !isPackageName(rule.getPackageName())) {
            throw new IllegalArgumentException("Invalid rule package");
        }
        validateText(rule.getTitle(), ConfigurationContract.MAX_TITLE_LENGTH);
        validateText(rule.getSubtitle(), ConfigurationContract.MAX_SUBTITLE_LENGTH);
        validateText(rule.getToastMessage(), ConfigurationContract.MAX_TOAST_LENGTH);
        if (rule.getTitle().trim().isEmpty()) throw new IllegalArgumentException("Empty rule title");
    }

    private static boolean isPackageName(String value) {
        if (value == null || value.length() < 3 || !isAsciiLetter(value.charAt(0))) return false;
        boolean dotSeen = false;
        boolean segmentEmpty = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.') {
                if (segmentEmpty) return false;
                dotSeen = true;
                segmentEmpty = true;
            } else {
                if (!isAsciiLetter(c) && (c < '0' || c > '9') && c != '_') return false;
                segmentEmpty = false;
            }
        }
        return dotSeen && !segmentEmpty;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static void validateText(String value, int maxLength) {
        if (value == null || value.length() > maxLength || !isWellFormedUnicode(value)) {
            throw new IllegalArgumentException("Invalid rule text");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) {
                throw new IllegalArgumentException("Control character in rule text");
            }
        }
    }

    static boolean isWellFormedUnicode(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) {
                return false;
            }
        }
        return true;
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof ModuleConfig)) return false;
        ModuleConfig value = (ModuleConfig) other;
        return revision == value.revision && diagnosticsEnabled == value.diagnosticsEnabled
                && rules.equals(value.rules) && appearance.equals(value.appearance) && menu.equals(value.menu);
    }

    @Override public int hashCode() {
        return Objects.hash(revision, rules, appearance, menu, diagnosticsEnabled);
    }

    public static final class Appearance {
        private final MenuStyle menuStyle;
        private final boolean compact;
        private final boolean visualComfort;
        private final boolean disableBackdrop;

        public Appearance(MenuStyle menuStyle, boolean compact, boolean visualComfort, boolean disableBackdrop) {
            if (menuStyle == null) throw new IllegalArgumentException("Missing menu style");
            this.menuStyle = menuStyle;
            this.compact = compact;
            this.visualComfort = visualComfort;
            this.disableBackdrop = disableBackdrop;
        }

        public MenuStyle getMenuStyle() { return menuStyle; }
        public boolean isCompact() { return compact; }
        public boolean isVisualComfort() { return visualComfort; }
        public boolean isDisableBackdrop() { return disableBackdrop; }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Appearance)) return false;
            Appearance value = (Appearance) other;
            return menuStyle == value.menuStyle && compact == value.compact
                    && visualComfort == value.visualComfort && disableBackdrop == value.disableBackdrop;
        }

        @Override public int hashCode() {
            return Objects.hash(menuStyle, compact, visualComfort, disableBackdrop);
        }
    }
}
