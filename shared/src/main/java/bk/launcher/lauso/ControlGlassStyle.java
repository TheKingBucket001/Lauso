package bk.launcher.lauso;

/** Value-only material shared by the app controls and the Launcher menu. */
public final class ControlGlassStyle {
    public static final float EDGE_WIDTH_DP = 1.2f;
    public static final float INNER_WIDTH_DP = 1f;
    public static final float RIM_WIDTH_DP = 1f;
    public static final float LIGHT_HEIGHT_DP = 7f;
    public static final float EDGE_SHIFT_X_DP = 0.8f;
    public static final float EDGE_SHIFT_Y_DP = 0.5f;
    public static final float SOURCE_BLUR_DP = 16f;
    public static final float DESKTOP_MIX_ALPHA = 0.28f;

    public static final float COOL_X = 0.10f;
    public static final float COOL_Y = 0.10f;
    public static final float COOL_RADIUS = 0.58f;
    public static final float WARM_X = 0.94f;
    public static final float WARM_Y = 0.54f;
    public static final float WARM_RADIUS = 0.53f;
    public static final float ROSE_X = 0.10f;
    public static final float ROSE_Y = 0.92f;
    public static final float ROSE_RADIUS = 0.51f;

    private static final float[] RIM_STOPS = {0f, 0.26f, 0.55f, 0.78f, 1f};
    private static final float[] LIGHT_RIM_ALPHA = {0.96f, 0.38f, 0.32f, 0.55f, 0.88f};
    private static final float[] DARK_RIM_ALPHA = {0.62f, 0.22f, 0.50f, 0.34f, 0.58f};

    private ControlGlassStyle() { }

    public static int background(boolean dark) { return dark ? 0xFF121A29 : 0xFFF0F4FC; }
    public static int surface(boolean dark) { return dark ? 0xFF26324A : 0xFFF9FCFF; }
    public static int rim(boolean dark) { return dark ? 0xFFD6E9FF : 0xFFFFFFFF; }
    public static int ambient(boolean dark) { return dark ? 0xFF172136 : 0xFF7082A4; }
    public static int cool(boolean dark) { return dark ? 0xFF3F649A : 0xFF9BC4F3; }
    public static int warm(boolean dark) { return dark ? 0xFF705591 : 0xFFC6B0EC; }
    public static int rose(boolean dark) { return dark ? 0xFF955C80 : 0xFFF2BFCE; }

    public static float tintAlpha(boolean dark) { return dark ? 0.17f : 0.10f; }
    public static float coolAlpha(boolean dark) { return dark ? 0.66f : 0.70f; }
    public static float warmAlpha(boolean dark) { return dark ? 0.56f : 0.62f; }
    public static float roseAlpha(boolean dark) { return dark ? 0.42f : 0.56f; }
    public static float sceneLightAlpha(boolean dark) { return dark ? 0.025f : 0.14f; }
    public static float innerLightAlpha(boolean dark) { return dark ? 0.10f : 0.15f; }
    public static float innerShadeAlpha(boolean dark) { return dark ? 0.12f : 0.045f; }

    public static float rimStop(int index) { return RIM_STOPS[index]; }
    public static float rimAlpha(boolean dark, int index) {
        return (dark ? DARK_RIM_ALPHA : LIGHT_RIM_ALPHA)[index];
    }
}
