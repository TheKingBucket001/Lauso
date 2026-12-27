package bk.launcher.lauso.hook;

import bk.launcher.lauso.ControlGlassStyle;

/** Allocation-free projective mapping from borrowed bitmap pixels into panel coordinates. */
final class GlassRenderGeometry {
    private GlassRenderGeometry() { }

    static boolean bitmapToPanel(float[] panelGlobal, float[] backdropGlobal,
                                 int bitmapWidth, int bitmapHeight,
                                 float left, float top, float right, float bottom,
                                 float[] inverse, float[] scratch, float[] out) {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 || !(right > left) || !(bottom > top)
                || !invert(panelGlobal, inverse)) return false;
        float sx = (right - left) / bitmapWidth;
        float sy = (bottom - top) / bitmapHeight;
        // backdropGlobal * translate(bounds.left, bounds.top) * scale(bounds / bitmap).
        scratch[0] = backdropGlobal[0] * sx;
        scratch[1] = backdropGlobal[1] * sy;
        scratch[2] = backdropGlobal[0] * left + backdropGlobal[1] * top + backdropGlobal[2];
        scratch[3] = backdropGlobal[3] * sx;
        scratch[4] = backdropGlobal[4] * sy;
        scratch[5] = backdropGlobal[3] * left + backdropGlobal[4] * top + backdropGlobal[5];
        scratch[6] = backdropGlobal[6] * sx;
        scratch[7] = backdropGlobal[7] * sy;
        scratch[8] = backdropGlobal[6] * left + backdropGlobal[7] * top + backdropGlobal[8];
        multiply(inverse, scratch, out);
        return finite(out);
    }

    static boolean invert(float[] m, float[] out) {
        if (!finite(m)) return false;
        double a = m[0], b = m[1], c = m[2], d = m[3], e = m[4], f = m[5];
        double g = m[6], h = m[7], i = m[8];
        double determinant = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1.0e-9) return false;
        out[0] = (float) ((e * i - f * h) / determinant);
        out[1] = (float) ((c * h - b * i) / determinant);
        out[2] = (float) ((b * f - c * e) / determinant);
        out[3] = (float) ((f * g - d * i) / determinant);
        out[4] = (float) ((a * i - c * g) / determinant);
        out[5] = (float) ((c * d - a * f) / determinant);
        out[6] = (float) ((d * h - e * g) / determinant);
        out[7] = (float) ((b * g - a * h) / determinant);
        out[8] = (float) ((a * e - b * d) / determinant);
        return finite(out);
    }

    private static void multiply(float[] a, float[] b, float[] out) {
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                out[row * 3 + col] = a[row * 3] * b[col]
                        + a[row * 3 + 1] * b[3 + col] + a[row * 3 + 2] * b[6 + col];
            }
        }
    }

    static boolean finite(float[] values) {
        if (values == null || values.length != 9) return false;
        for (float value : values) if (!Float.isFinite(value)) return false;
        return true;
    }

    static boolean same(float[] a, float[] b) {
        for (int index = 0; index < 9; index++) {
            if (Float.floatToIntBits(a[index]) != Float.floatToIntBits(b[index])) return false;
        }
        return true;
    }

    static boolean fitsRenderTarget(int width, int height, int padding) {
        long w = (long) width + 2L * padding;
        long h = (long) height + 2L * padding;
        return width > 0 && height > 0 && padding >= 0 && w <= 4096 && h <= 4096
                // Two padded source nodes and a possible alpha layer for the final panel.
                // Keep their nominal RGBA pixel footprints within the former single-node cap.
                && 2L * w * h + (long) width * height <= 8_388_608L;
    }

    static float rawBlurRadius(float density) { return MenuGlassComposition.BLUR_DP * density; }

    static int samplingPadding(float density) {
        // Blur support plus the largest dispersed lens lookup and the retained rim translation.
        float shift = Math.max(Math.abs(ControlGlassStyle.EDGE_SHIFT_X_DP),
                Math.abs(ControlGlassStyle.EDGE_SHIFT_Y_DP)) * density;
        float lens = MenuGlassComposition.REFRACT_DP * (1f + MenuGlassComposition.DISPERSION) * density;
        return Math.max(2, (int) Math.ceil(3f * rawBlurRadius(density) + lens + shift));
    }
}
