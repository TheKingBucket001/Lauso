package bk.launcher.lauso;

/** A single requested menu material. Wire values are stable and never use enum ordinals. */
public enum MenuStyle {
    NATIVE("native"),
    TRANSLUCENT("translucent"),
    GLASS("glass");

    private final String wireValue;

    MenuStyle(String wireValue) { this.wireValue = wireValue; }

    public String getWireValue() { return wireValue; }

    public static MenuStyle fromWireValue(String value) {
        for (MenuStyle style : values()) if (style.wireValue.equals(value)) return style;
        throw new IllegalArgumentException("Unknown menu style");
    }
}
