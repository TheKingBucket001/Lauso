package bk.launcher.lauso.hook;

import androidx.annotation.RequiresApi;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;

import java.lang.ref.WeakReference;

import bk.launcher.lauso.ControlGlassStyle;
import bk.launcher.lauso.GlassLensShader;

/** Local glass over borrowed native images. No screenshot, CPU readback or bitmap ownership. */
final class GlassPanelDrawable extends Drawable {
    private final PopupMaterialSession session;
    private final WeakReference<View> panel;
    private WeakReference<View> backdrop = new WeakReference<>(null);
    private final GradientDrawable fallback = new GradientDrawable();
    private final float density;
    private final float radiusPx;
    private final boolean dark;
    private final Matrix panelGlobal = new Matrix();
    private final Matrix backdropGlobal = new Matrix();
    private final Matrix wallpaperMatrix = new Matrix();
    private final Matrix desktopMatrix = new Matrix();
    private final float[] panelValues = new float[9];
    private final float[] backdropValues = new float[9];
    private final float[] previousPanel = new float[9];
    private final float[] previousBackdrop = new float[9];
    private final float[] inverse = new float[9];
    private final float[] scratch = new float[9];
    private final float[] mapped = new float[9];
    private Source wallpaper;
    private Source desktop;
    private Api33 renderer;
    private boolean dirty = true;
    private boolean geometryReady;
    private boolean renderFailed;
    private boolean released;
    private boolean hasColorFilter;
    private boolean rawSource;
    private int alpha = 255;
    private int previousWidth = -1;
    private int previousHeight = -1;
    private int sceneWidth;
    private int sceneHeight;
    private String sourceReason = "background_pending";
    private String readyReason = "ready";

    GlassPanelDrawable(View panel, PopupMaterialSession session, boolean dark, float radiusDp) {
        this.panel = new WeakReference<>(panel);
        this.session = session;
        this.dark = dark;
        density = panel.getResources().getDisplayMetrics().density;
        radiusPx = radiusDp * density;
        fallback.setColor(ControlGlassStyle.surface(dark));
        fallback.setCornerRadius(radiusDp * density);
        fallback.setStroke(Math.max(1, Math.round(ControlGlassStyle.RIM_WIDTH_DP * density)),
                withAlpha(ControlGlassStyle.rim(dark), ControlGlassStyle.rimAlpha(dark, 0)));
        reportFallback("background_pending");
    }

    /** Called only when binding, or from the native source-setter hooks. */
    void setSources(View owner, Drawable wallpaperDrawable, Drawable desktopDrawable,
                    boolean raw, String reason) {
        if (released) return;
        backdrop = new WeakReference<>(owner);
        rawSource = raw;
        readyReason = raw ? "ready" : reason;
        wallpaper = Source.borrow(wallpaperDrawable);
        desktop = Source.borrow(desktopDrawable);
        sourceReason = wallpaperDrawable == null || desktopDrawable == null ? "background_pending"
                : wallpaper == null || desktop == null ? "unsupported_background" : "ready";
        if (wallpaper != null && desktop != null
                && !PopupRawSourceState.fitsPair(sourceBytes(wallpaperDrawable), sourceBytes(desktopDrawable))) {
            wallpaper = null;
            desktop = null;
            sourceReason = "source_limit";
        }
        geometryReady = false;
        dirty = true;
        invalidateSelf();
    }

    void unavailable(String reason) {
        if (released) return;
        wallpaper = null;
        desktop = null;
        geometryReady = false;
        dirty = true;
        releaseRenderer();
        renderer = null;
        sourceReason = reason;
        reportFallback(reason);
        invalidateSelf();
    }

    /** Uses cached bindings and reusable matrices; never reflects or discovers a View tree. */
    void syncGeometry() {
        if (released || Build.VERSION.SDK_INT < 33 || wallpaper == null || desktop == null
                || wallpaper.bitmap.isRecycled() || desktop.bitmap.isRecycled()) return;
        View target = panel.get();
        View background = backdrop.get();
        if (target == null || background == null || !target.isAttachedToWindow()
                || !background.isAttachedToWindow() || target.getRootView() != background.getRootView()) {
            geometryReady = false;
            return;
        }
        panelGlobal.reset();
        backdropGlobal.reset();
        target.transformMatrixToGlobal(panelGlobal);
        background.transformMatrixToGlobal(backdropGlobal);
        panelGlobal.getValues(panelValues);
        backdropGlobal.getValues(backdropValues);
        Rect bounds = getBounds();
        int backgroundWidth = background.getWidth();
        int backgroundHeight = background.getHeight();
        boolean changed = !geometryReady || previousWidth != bounds.width()
                || previousHeight != bounds.height()
                || sceneWidth != backgroundWidth || sceneHeight != backgroundHeight
                || !GlassRenderGeometry.same(panelValues, previousPanel)
                || !GlassRenderGeometry.same(backdropValues, previousBackdrop);
        if (!changed) return;
        geometryReady = backgroundWidth > 0 && backgroundHeight > 0
                && map(wallpaper, wallpaperMatrix) && map(desktop, desktopMatrix);
        if (geometryReady) {
            sceneWidth = backgroundWidth;
            sceneHeight = backgroundHeight;
            System.arraycopy(panelValues, 0, previousPanel, 0, 9);
            System.arraycopy(backdropValues, 0, previousBackdrop, 0, 9);
            previousWidth = bounds.width();
            previousHeight = bounds.height();
        }
        dirty = true;
        invalidateSelf();
    }

    private boolean map(Source source, Matrix out) {
        if (!GlassRenderGeometry.bitmapToPanel(panelValues, backdropValues,
                source.bitmap.getWidth(), source.bitmap.getHeight(),
                source.bounds.left, source.bounds.top, source.bounds.right, source.bounds.bottom,
                inverse, scratch, mapped)) return false;
        out.setValues(mapped);
        return true;
    }

    @Override public void draw(Canvas canvas) {
        if (released || !session.isActive()) return;
        String unavailable = null;
        if (Build.VERSION.SDK_INT < 33) unavailable = "api_below_33";
        else if (!canvas.isHardwareAccelerated()) unavailable = "software_canvas";
        else if (wallpaper == null || desktop == null) unavailable = sourceReason;
        else if (wallpaper.bitmap.isRecycled() || desktop.bitmap.isRecycled()) unavailable = "background_recycled";
        else if (hasColorFilter) unavailable = "unsupported_color_filter";
        else if (renderFailed) unavailable = "render_failed";
        if (unavailable == null) {
            syncGeometry();
            if (!geometryReady) unavailable = "geometry_pending";
        }
        Rect bounds = getBounds();
        int padding = GlassRenderGeometry.samplingPadding(density);
        if (unavailable == null && !GlassRenderGeometry.fitsRenderTarget(bounds.width(), bounds.height(), padding)) {
            unavailable = "render_target_limit";
        }
        if (Build.VERSION.SDK_INT >= 33 && unavailable == null) {
            try {
                if (renderer == null) renderer = new Api33();
                renderer.draw(canvas, bounds, padding, density, radiusPx, dark, alpha, dirty, rawSource,
                        wallpaper, desktop, wallpaperMatrix, desktopMatrix);
                dirty = false;
                session.report(renderer.lensReady ? "glass" : "translucent",
                        renderer.lensReady ? (rawSource ? "lens_native_raw" : "lens_native_blurred")
                                : "lens_blur_fallback",
                        renderer.lensReady ? readyReason : "lens_unavailable");
                return;
            } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
                renderFailed = true;
                releaseRenderer();
                renderer = null;
                unavailable = "render_failed";
            }
        }
        releaseRenderer();
        renderer = null;
        dirty = true;
        reportFallback(unavailable);
        fallback.setBounds(bounds);
        fallback.draw(canvas);
    }

    private void reportFallback(String reason) {
        session.report("translucent", "readable_fallback", reason);
    }

    @Override protected void onBoundsChange(Rect bounds) { dirty = true; geometryReady = false; }
    @Override public void setAlpha(int value) { alpha = Math.max(0, Math.min(255, value)); fallback.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter value) { hasColorFilter = value != null; fallback.setColorFilter(value); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    void release() {
        if (released) return;
        released = true;
        releaseRenderer();
        renderer = null;
        wallpaper = null;
        desktop = null;
        panel.clear();
        backdrop.clear();
        setCallback(null);
    }

    private void releaseRenderer() {
        if (Build.VERSION.SDK_INT >= 33 && renderer != null) {
            try { renderer.release(); }
            catch (RuntimeException | LinkageError ignored) { /* No native image is ours to reclaim. */ }
        }
    }

    static long sourceBytes(Drawable drawable) {
        BitmapDrawable image = Source.supportedImage(drawable);
        if (image == null) return -1L;
        Bitmap bitmap = image.getBitmap();
        return PopupRawSourceState.retainedBytes(bitmap.getWidth(), bitmap.getHeight(), bitmap.getAllocationByteCount());
    }

    static String sourceSize(Drawable drawable) {
        BitmapDrawable image = Source.supportedImage(drawable);
        return image == null ? "unavailable" : image.getBitmap().getWidth() + "x" + image.getBitmap().getHeight();
    }

    private static int withAlpha(int color, float alpha) {
        return (color & 0x00FFFFFF) | (Math.round((color >>> 24) * alpha) << 24);
    }

    private static final class Source {
        final Bitmap bitmap;
        final Rect bounds;
        final Paint paint;
        final BitmapShader clamped;

        private Source(BitmapDrawable source) {
            bitmap = source.getBitmap();
            bounds = new Rect(source.getBounds());
            paint = new Paint(source.getPaint());
            paint.setFilterBitmap(true);
            clamped = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            paint.setShader(clamped);
        }

        static BitmapDrawable supportedImage(Drawable source) {
            if (!(source instanceof BitmapDrawable)) return null;
            BitmapDrawable image = (BitmapDrawable) source;
            Bitmap bitmap = image.getBitmap();
            if (bitmap == null || bitmap.isRecycled() || image.getBounds().isEmpty()
                    || image.getGravity() != Gravity.FILL || image.getTileModeX() != null
                    || image.getTileModeY() != null) return null;
            return image;
        }

        static Source borrow(Drawable source) {
            BitmapDrawable image = supportedImage(source);
            return image == null || sourceBytes(source) <= 0 ? null : new Source(image);
        }

        void draw(Canvas canvas, Matrix matrix, float left, float top, float right, float bottom) {
            // Clamp source texels at the screen boundary, including the padded blur area.
            // The shader and Paint are ours; neither the native Drawable nor its Bitmap changes.
            clamped.setLocalMatrix(matrix);
            canvas.drawRect(left, top, right, bottom, paint);
        }
    }

    /** Shared Control edge optics over a Launcher-specific native backdrop mix. */
    @RequiresApi(33)
    private static final class Api33 {
        private final RenderNode sceneNode = new RenderNode("LauSo Control scene");
        private final RenderNode nativeNode = new RenderNode("LauSo native desktop group");
        private final RenderNode panelNode = new RenderNode("LauSo Control panel");
        private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cool = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint warm = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rose = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sceneLight = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerLight = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerShade = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outline = new Path();
        private final Path edge = new Path();
        private final Path inner = new Path();
        private int effectWidth = -1;
        private int effectHeight = -1;
        private boolean effectRaw;
        private boolean lensReady;
        private int sceneWidthKey = -1;
        private int sceneHeightKey = -1;
        private boolean sceneDarkKey;
        private int shapeWidth = -1;
        private int shapeHeight = -1;

        Api33() {
            sceneNode.setClipToBounds(true);
            nativeNode.setClipToBounds(true);
            panelNode.setClipToBounds(true);
            // Real desktop remains the foundation; the local light field is a restrained reflection.
            nativeNode.setAlpha(MenuGlassComposition.NATIVE_ALPHA);
            sceneNode.setAlpha(MenuGlassComposition.SCENE_OVERLAY_ALPHA);
        }

        private void prepareScene(int width, int height, boolean dark) {
            if (sceneWidthKey == width && sceneHeightKey == height && sceneDarkKey == dark) return;
            sceneWidthKey = width;
            sceneHeightKey = height;
            sceneDarkKey = dark;
            float radius = Math.max(width, height);
            background.setColor(ControlGlassStyle.background(dark));
            cool.setShader(radial(ControlGlassStyle.cool(dark), ControlGlassStyle.coolAlpha(dark),
                    width * ControlGlassStyle.COOL_X, height * ControlGlassStyle.COOL_Y,
                    radius * ControlGlassStyle.COOL_RADIUS));
            warm.setShader(radial(ControlGlassStyle.warm(dark), ControlGlassStyle.warmAlpha(dark),
                    width * ControlGlassStyle.WARM_X, height * ControlGlassStyle.WARM_Y,
                    radius * ControlGlassStyle.WARM_RADIUS));
            rose.setShader(radial(ControlGlassStyle.rose(dark), ControlGlassStyle.roseAlpha(dark),
                    width * ControlGlassStyle.ROSE_X, height * ControlGlassStyle.ROSE_Y,
                    radius * ControlGlassStyle.ROSE_RADIUS));
            sceneLight.setShader(new LinearGradient(0f, 0f, width, height * 0.8f,
                    withAlpha(ControlGlassStyle.rim(dark), ControlGlassStyle.sceneLightAlpha(dark)),
                    withAlpha(ControlGlassStyle.rim(dark), 0f), Shader.TileMode.CLAMP));
        }

        private static Shader radial(int color, float alpha, float x, float y, float radius) {
            return new RadialGradient(x, y, radius, withAlpha(color, alpha), withAlpha(color, 0f),
                    Shader.TileMode.CLAMP);
        }

        private void prepareShape(int width, int height, float radius, float density, boolean dark) {
            if (shapeWidth == width && shapeHeight == height) return;
            shapeWidth = width;
            shapeHeight = height;
            outline.reset();
            outline.addRoundRect(0f, 0f, width, height, radius, radius, Path.Direction.CW);
            float edgeWidth = Math.min(ControlGlassStyle.EDGE_WIDTH_DP * density, Math.min(width, height) / 4f);
            edge.reset();
            edge.setFillType(Path.FillType.EVEN_ODD);
            edge.addPath(outline);
            insetRoundRect(edge, width, height, radius, edgeWidth);
            inner.reset();
            inner.setFillType(Path.FillType.EVEN_ODD);
            insetRoundRect(inner, width, height, radius, edgeWidth);
            insetRoundRect(inner, width, height, radius, Math.min(
                    edgeWidth + ControlGlassStyle.INNER_WIDTH_DP * density, Math.min(width, height) / 3f));

            tint.setColor(withAlpha(ControlGlassStyle.surface(dark), MenuGlassComposition.tintAlpha(dark)));
            innerLight.setShader(new LinearGradient(0f, 0f, 0f,
                    Math.min(ControlGlassStyle.LIGHT_HEIGHT_DP * density, height),
                    withAlpha(ControlGlassStyle.rim(dark), ControlGlassStyle.innerLightAlpha(dark)),
                    withAlpha(ControlGlassStyle.rim(dark), 0f), Shader.TileMode.CLAMP));
            innerShade.setShader(new LinearGradient(0f, 0f, 0f, height,
                    new int[]{withAlpha(ControlGlassStyle.ambient(dark), 0f),
                            withAlpha(ControlGlassStyle.ambient(dark), 0f),
                            withAlpha(ControlGlassStyle.ambient(dark), ControlGlassStyle.innerShadeAlpha(dark))},
                    new float[]{0f, 0.64f, 1f}, Shader.TileMode.CLAMP));
            int[] colors = new int[5];
            float[] positions = new float[5];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = withAlpha(i == 2 ? ControlGlassStyle.ambient(dark) : ControlGlassStyle.rim(dark),
                        ControlGlassStyle.rimAlpha(dark, i));
                positions[i] = ControlGlassStyle.rimStop(i);
            }
            rim.setShader(new LinearGradient(0f, 0f, width, height, colors, positions, Shader.TileMode.CLAMP));
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(ControlGlassStyle.RIM_WIDTH_DP * density);
        }

        private static void insetRoundRect(Path path, int width, int height, float radius, float inset) {
            float r = Math.max(0f, radius - inset);
            path.addRoundRect(inset, inset, width - inset, height - inset, r, r, Path.Direction.CW);
        }

        void draw(Canvas canvas, Rect bounds, int padding, float density, float radiusPx, boolean dark, int alpha,
                  boolean dirty, boolean raw, Source wallpaper, Source desktop,
                  Matrix wallpaperMatrix, Matrix desktopMatrix) {
            // HWUI may discard display lists while source and geometry caches stay unchanged.
            if (dirty || !sceneNode.hasDisplayList() || !nativeNode.hasDisplayList()
                    || !panelNode.hasDisplayList()) {
                int width = bounds.width() + 2 * padding;
                int height = bounds.height() + 2 * padding;
                sceneNode.setPosition(0, 0, width, height);
                nativeNode.setPosition(0, 0, width, height);
                panelNode.setPosition(0, 0, bounds.width(), bounds.height());
                if (effectWidth != width || effectHeight != height || effectRaw != raw) {
                    prepareEffect(bounds.width(), bounds.height(), padding, density, radiusPx, raw);
                    effectWidth = width;
                    effectHeight = height;
                    effectRaw = raw;
                }
                boolean sceneChanged = sceneWidthKey != bounds.width() || sceneHeightKey != bounds.height()
                        || sceneDarkKey != dark;
                prepareScene(bounds.width(), bounds.height(), dark);
                prepareShape(bounds.width(), bounds.height(), radiusPx, density, dark);
                if (sceneChanged || !sceneNode.hasDisplayList()) {
                    recordScene(bounds.width(), bounds.height(), padding, width, height);
                }
                recordNative(bounds, padding, width, height, wallpaper, desktop, wallpaperMatrix, desktopMatrix);
                recordPanel(bounds.width(), bounds.height(), padding, density);
            }
            panelNode.setAlpha(alpha / 255f);
            int saved = canvas.save();
            try {
                canvas.translate(bounds.left, bounds.top);
                canvas.drawRenderNode(panelNode);
            } finally {
                canvas.restoreToCount(saved);
            }
        }

        private void prepareEffect(int width, int height, int padding, float density, float radius, boolean raw) {
            RenderEffect blur = raw ? RenderEffect.createBlurEffect(GlassRenderGeometry.rawBlurRadius(density),
                    GlassRenderGeometry.rawBlurRadius(density), Shader.TileMode.CLAMP) : null;
            try {
                RuntimeShader shader = new RuntimeShader(GlassLensShader.MENU_SOURCE);
                shader.setFloatUniform("extent", width, height);
                shader.setFloatUniform("inset", padding);
                shader.setFloatUniform("cornerRadii", radius, radius, radius, radius);
                float bevel = MenuGlassComposition.bevelRadius(width, height, density);
                shader.setFloatUniform("bevel", bevel);
                shader.setFloatUniform("refractAmount", MenuGlassComposition.refractionAmount(bevel, density));
                shader.setFloatUniform("dispersion", MenuGlassComposition.DISPERSION);
                RenderEffect lens = RenderEffect.createRuntimeShaderEffect(shader, "content");
                nativeNode.setRenderEffect(blur == null ? lens : RenderEffect.createChainEffect(lens, blur));
                lensReady = true;
            } catch (RuntimeException | LinkageError failure) {
                nativeNode.setRenderEffect(blur);
                lensReady = false;
            }
        }

        private void recordScene(int panelWidth, int panelHeight, int padding, int width, int height) {
            RecordingCanvas recording = sceneNode.beginRecording(width, height);
            try {
                recording.translate(padding, padding);
                float l = -padding, t = -padding;
                float r = panelWidth + padding, b = panelHeight + padding;
                recording.drawRect(l, t, r, b, background);
                recording.drawRect(l, t, r, b, cool);
                recording.drawRect(l, t, r, b, warm);
                recording.drawRect(l, t, r, b, rose);
                recording.drawRect(l, t, r, b, sceneLight);
            } finally {
                sceneNode.endRecording();
            }
        }

        private void recordNative(Rect bounds, int padding, int width, int height,
                                  Source wallpaper, Source desktop, Matrix wallpaperMatrix, Matrix desktopMatrix) {
            RecordingCanvas recording = nativeNode.beginRecording(width, height);
            try {
                recording.translate(padding - bounds.left, padding - bounds.top);
                float l = bounds.left - padding, t = bounds.top - padding;
                float r = bounds.right + padding, b = bounds.bottom + padding;
                wallpaper.draw(recording, wallpaperMatrix, l, t, r, b);
                desktop.draw(recording, desktopMatrix, l, t, r, b);
                recording.translate(bounds.left - padding, bounds.top - padding);
                recording.drawRenderNode(sceneNode);
            } finally {
                nativeNode.endRecording();
            }
        }

        private void drawBackdrop(Canvas canvas, int padding) {
            int saved = canvas.save();
            try {
                canvas.translate(-padding, -padding);
                canvas.drawRenderNode(nativeNode);
            } finally {
                canvas.restoreToCount(saved);
            }
        }

        private void recordPanel(int width, int height, int padding, float density) {
            RecordingCanvas recording = panelNode.beginRecording(width, height);
            try {
                int clipped = recording.save();
                try {
                    recording.clipPath(outline);
                    drawBackdrop(recording, padding);
                    int shifted = recording.save();
                    try {
                        recording.clipPath(edge);
                        recording.translate(ControlGlassStyle.EDGE_SHIFT_X_DP * density,
                                ControlGlassStyle.EDGE_SHIFT_Y_DP * density);
                        drawBackdrop(recording, padding);
                    } finally {
                        recording.restoreToCount(shifted);
                    }
                    recording.drawRect(0f, 0f, width, height, tint);
                    recording.drawPath(inner, innerLight);
                    recording.drawPath(inner, innerShade);
                } finally {
                    recording.restoreToCount(clipped);
                }
                recording.drawPath(outline, rim);
            } finally {
                panelNode.endRecording();
            }
        }

        void release() {
            panelNode.discardDisplayList();
            nativeNode.setRenderEffect(null);
            nativeNode.discardDisplayList();
            sceneNode.setRenderEffect(null);
            sceneNode.discardDisplayList();
        }
    }
}
