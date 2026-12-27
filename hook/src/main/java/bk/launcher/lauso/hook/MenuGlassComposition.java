package bk.launcher.lauso.hook;

import bk.launcher.lauso.ControlGlassStyle;

/** Launcher-only mixing; app controls keep their independent scene-backed material. */
final class MenuGlassComposition {
    static final float NATIVE_ALPHA = 1f;
    static final float SCENE_OVERLAY_ALPHA = 0.12f;
    static final float BLUR_DP = 4.2f;
    static final float BEVEL_DP = 12f;
    static final float REFRACT_DP = 6f;
    static final float DISPERSION = 0.16f;

    private MenuGlassComposition() { }

    static float bevelRadius(int width, int height, float density) {
        return Math.min(BEVEL_DP * density, Math.min(width, height) * 0.46f);
    }

    static float refractionAmount(float actualBevel, float density) {
        // Includes the changing RGB spread: its maximal slope stays below 0.9.
        return Math.min(REFRACT_DP * density, actualBevel * 0.60f / (1f + DISPERSION));
    }

    // A uniform Control glass face carries contrast without drawing around individual glyphs or icons.
    static float tintAlpha(boolean dark) { return ControlGlassStyle.tintAlpha(dark); }
}
