package bk.launcher.lauso.hook;

/** Enabled glass label ink; native disabled colours are retained by the caller. */
final class GlassMenuTextStyle {
    private GlassMenuTextStyle() { }

    static int primary(boolean dark) { return dark ? 0xFFFFFFFF : 0xFF1B2638; }
    static int secondary(boolean dark) { return dark ? 0xFFFFFFFF : 0xFF273449; }
}
