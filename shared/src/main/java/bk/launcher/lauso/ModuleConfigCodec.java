package bk.launcher.lauso;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Schema-only JSON codec. No previous keys, Base64 payloads or implicit field coercions. */
public final class ModuleConfigCodec {
    private ModuleConfigCodec() {
    }

    public static ModuleConfig decode(String json) {
        return decodeVersion(json, ConfigurationContract.SCHEMA_VERSION);
    }

    /** Only Repository storage migration may accept the previous persisted document. */
    public static ModuleConfig decodeVersion1ForMigration(String json) {
        return decodeVersion(json, 1);
    }

    /** Validates the raw envelope, including duplicate names, before storage version dispatch. */
    public static int storageSchemaVersion(String json) {
        JSONObject root = parseRoot(json);
        try {
            long version = integer(root.get("schemaVersion"), "schemaVersion");
            if (version != 1 && version != ConfigurationContract.SCHEMA_VERSION) {
                throw new IllegalArgumentException("Unsupported configuration schema");
            }
            return (int) version;
        } catch (JSONException error) {
            throw new IllegalArgumentException("Missing configuration schema", error);
        }
    }

    private static JSONObject parseRoot(String json) {
        validateEnvelope(json);
        new JsonSyntax(json).validate();
        try {
            JSONTokener tokener = new JSONTokener(json);
            Object decoded = tokener.nextValue();
            if (!(decoded instanceof JSONObject) || tokener.nextClean() != 0) {
                throw new IllegalArgumentException("Expected one configuration object");
            }
            return (JSONObject) decoded;
        } catch (JSONException error) {
            throw new IllegalArgumentException("Malformed configuration JSON", error);
        }
    }

    private static ModuleConfig decodeVersion(String json, int version) {
        JSONObject root = parseRoot(json);
        try {
            requireFields(root, "configuration", "schemaVersion", "revision", "rules",
                    "appearance", "menu", "diagnosticsEnabled");
            if (integer(root.get("schemaVersion"), "schemaVersion") != version) {
                throw new IllegalArgumentException("Unsupported configuration schema");
            }
            long revision = integer(root.get("revision"), "revision");
            if (revision < 0) throw new IllegalArgumentException("Negative configuration revision");

            Object rawRules = root.get("rules");
            if (!(rawRules instanceof JSONArray)) throw new IllegalArgumentException("Expected rules array");
            JSONArray ruleArray = (JSONArray) rawRules;
            if (ruleArray.length() > ConfigurationContract.MAX_RULES) {
                throw new IllegalArgumentException("Too many rules");
            }
            List<SloganRule> rules = new ArrayList<>();
            for (int i = 0; i < ruleArray.length(); i++) {
                JSONObject rule = object(ruleArray.get(i), "rule");
                requireFields(rule, "rule", "packageName", "title", "subtitle", "toastMessage");
                rules.add(new SloganRule(string(rule.get("packageName")), string(rule.get("title")),
                        string(rule.get("subtitle")), string(rule.get("toastMessage"))));
            }

            JSONObject appearance = object(root.get("appearance"), "appearance");
            String styleKey = version == 1 ? "panel" : "menuStyle";
            requireFields(appearance, "appearance", styleKey, "compact", "visualComfort", "disableBackdrop");
            MenuStyle style = version == 1
                    ? (bool(appearance.get("panel")) ? MenuStyle.TRANSLUCENT : MenuStyle.NATIVE)
                    : MenuStyle.fromWireValue(string(appearance.get("menuStyle")));
            ModuleConfig.Appearance appearanceValue = new ModuleConfig.Appearance(
                    style, bool(appearance.get("compact")),
                    bool(appearance.get("visualComfort")), bool(appearance.get("disableBackdrop")));
            JSONObject menu = object(root.get("menu"), "menu");
            requireFields(menu, "menu", ConfigurationContract.menuOptionIds().toArray(new String[0]));
            Map<String, Boolean> menuValue = new LinkedHashMap<>();
            for (String option : ConfigurationContract.menuOptionIds()) menuValue.put(option, bool(menu.get(option)));
            return new ModuleConfig(revision, rules, appearanceValue, menuValue,
                    bool(root.get("diagnosticsEnabled")));
        } catch (JSONException error) {
            throw new IllegalArgumentException("Malformed configuration JSON", error);
        }
    }

    /** Writes fields and rules in a fixed order, independent of JSONObject's map implementation. */
    public static String encode(ModuleConfig config) {
        if (config == null) throw new IllegalArgumentException("Missing configuration");
        StringBuilder json = new StringBuilder(512);
        json.append("{\"schemaVersion\":").append(ConfigurationContract.SCHEMA_VERSION)
                .append(",\"revision\":").append(config.getRevision()).append(",\"rules\":[");
        boolean first = true;
        for (SloganRule rule : config.getRules()) {
            if (!first) json.append(',');
            first = false;
            json.append("{\"packageName\":").append(JSONObject.quote(rule.getPackageName()))
                    .append(",\"title\":").append(JSONObject.quote(rule.getTitle()))
                    .append(",\"subtitle\":").append(JSONObject.quote(rule.getSubtitle()))
                    .append(",\"toastMessage\":").append(JSONObject.quote(rule.getToastMessage())).append('}');
        }
        ModuleConfig.Appearance appearance = config.getAppearance();
        json.append("],\"appearance\":{\"menuStyle\":").append(JSONObject.quote(appearance.getMenuStyle().getWireValue()))
                .append(",\"compact\":").append(appearance.isCompact())
                .append(",\"visualComfort\":").append(appearance.isVisualComfort())
                .append(",\"disableBackdrop\":").append(appearance.isDisableBackdrop())
                .append("},\"menu\":{");
        first = true;
        for (String option : ConfigurationContract.menuOptionIds()) {
            if (!first) json.append(',');
            first = false;
            json.append(JSONObject.quote(option)).append(':').append(config.isMenuEnabled(option));
        }
        json.append("},\"diagnosticsEnabled\":").append(config.isDiagnosticsEnabled()).append('}');
        String encoded = json.toString();
        validateEnvelope(encoded);
        return encoded;
    }

    private static void validateEnvelope(String json) {
        if (json == null || json.isEmpty() || json.length() > ConfigurationContract.MAX_CONFIG_BYTES
                || !ModuleConfig.isWellFormedUnicode(json)
                || json.getBytes(StandardCharsets.UTF_8).length > ConfigurationContract.MAX_CONFIG_BYTES) {
            throw new IllegalArgumentException("Invalid or oversized configuration JSON");
        }
    }

    /** Strict JSON scan before JSONObject can erase duplicate (including escaped) member names. */
    private static final class JsonSyntax {
        private final String source;
        private int position;

        JsonSyntax(String source) { this.source = source; }

        void validate() {
            value(0);
            space();
            if (position != source.length()) invalid();
        }

        private void value(int depth) {
            space();
            if (position == source.length()) invalid();
            char c = source.charAt(position);
            if (c == '{' || c == '[') {
                if (depth >= 8) throw new IllegalArgumentException("Configuration JSON is too deeply nested");
                position++;
                space();
                char end = c == '{' ? '}' : ']';
                if (take(end)) return;
                Set<String> names = c == '{' ? new HashSet<>() : null;
                do {
                    if (names != null) {
                        space();
                        String name = string();
                        if (!names.add(name)) throw new IllegalArgumentException("Duplicate JSON key: " + name);
                        space();
                        if (!take(':')) invalid();
                    }
                    value(depth + 1);
                    space();
                    if (take(end)) return;
                    if (!take(',')) invalid();
                } while (position < source.length());
                invalid();
            } else if (c == '"') string();
            else if (c == 't') literal("true");
            else if (c == 'f') literal("false");
            else if (c == 'n') literal("null");
            else number();
        }

        private String string() {
            if (!take('"')) invalid();
            StringBuilder result = new StringBuilder();
            while (position < source.length()) {
                char c = source.charAt(position++);
                if (c == '"') {
                    String value = result.toString();
                    if (!ModuleConfig.isWellFormedUnicode(value)) invalid();
                    return value;
                }
                if (c < 0x20) invalid();
                if (c == '\\') {
                    if (position == source.length()) invalid();
                    char escape = source.charAt(position++);
                    switch (escape) {
                        case '"': case '\\': case '/': c = escape; break;
                        case 'b': c = '\b'; break;
                        case 'f': c = '\f'; break;
                        case 'n': c = '\n'; break;
                        case 'r': c = '\r'; break;
                        case 't': c = '\t'; break;
                        case 'u':
                            int decoded = 0;
                            for (int i = 0; i < 4; i++) {
                                if (position == source.length()) invalid();
                                char digit = source.charAt(position++);
                                int hex = digit >= '0' && digit <= '9' ? digit - '0'
                                        : digit >= 'a' && digit <= 'f' ? digit - 'a' + 10
                                        : digit >= 'A' && digit <= 'F' ? digit - 'A' + 10 : -1;
                                if (hex < 0) invalid();
                                decoded = decoded * 16 + hex;
                            }
                            c = (char) decoded;
                            break;
                        default: invalid();
                    }
                }
                result.append(c);
            }
            invalid();
            return "";
        }

        private void number() {
            take('-');
            if (!take('0')) {
                if (position == source.length() || source.charAt(position) < '1' || source.charAt(position) > '9') invalid();
                while (digit()) position++;
            }
            if (take('.')) {
                if (!digit()) invalid();
                while (digit()) position++;
            }
            if (take('e') || take('E')) {
                if (!take('+')) take('-');
                if (!digit()) invalid();
                while (digit()) position++;
            }
        }

        private boolean digit() {
            return position < source.length() && source.charAt(position) >= '0' && source.charAt(position) <= '9';
        }

        private void literal(String value) {
            if (!source.startsWith(value, position)) invalid();
            position += value.length();
        }

        private boolean take(char c) {
            if (position >= source.length() || source.charAt(position) != c) return false;
            position++;
            return true;
        }

        private void space() {
            while (position < source.length()) {
                char c = source.charAt(position);
                if (c != ' ' && c != '\t' && c != '\n' && c != '\r') return;
                position++;
            }
        }

        private void invalid() { throw new IllegalArgumentException("Malformed configuration JSON at " + position); }
    }

    private static void requireFields(JSONObject object, String section, String... fields) {
        if (object.length() != fields.length) {
            throw new IllegalArgumentException("Unknown or missing fields in " + section);
        }
        for (String field : fields) {
            if (!object.has(field)) throw new IllegalArgumentException("Unknown or missing fields in " + section);
        }
    }

    private static JSONObject object(Object value, String name) {
        if (!(value instanceof JSONObject)) throw new IllegalArgumentException("Expected object: " + name);
        return (JSONObject) value;
    }

    private static String string(Object value) {
        if (!(value instanceof String)) throw new IllegalArgumentException("Expected string field");
        return (String) value;
    }

    private static boolean bool(Object value) {
        if (!(value instanceof Boolean)) throw new IllegalArgumentException("Expected boolean field");
        return (Boolean) value;
    }

    private static long integer(Object value, String name) {
        if (!(value instanceof Integer) && !(value instanceof Long)) {
            throw new IllegalArgumentException("Expected integer: " + name);
        }
        return ((Number) value).longValue();
    }
}
