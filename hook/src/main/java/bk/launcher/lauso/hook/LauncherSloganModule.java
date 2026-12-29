package bk.launcher.lauso.hook;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.view.InputEvent;
import android.view.InputDevice;
import android.view.KeyEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Constructor;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.WeakHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import bk.launcher.lauso.ConfigurationClient;
import bk.launcher.lauso.ConfigurationContract;
import bk.launcher.lauso.ModuleConfig;
import bk.launcher.lauso.MenuContentSettings;
import bk.launcher.lauso.MenuStyle;
import bk.launcher.lauso.SloganRule;
import bk.launcher.lauso.VerificationContract;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;

public final class LauncherSloganModule extends XposedModule {
    private static final String TAG = "LauncherSlogan";
    private static final String LAUNCHER_PACKAGE = VerificationContract.LAUNCHER_PACKAGE;
    private static final String POPUP_CLASS =
            "com.android.launcher3.popup.OplusPopupContainerWithArrow";
    private static final String ROW_TAG = "bk.launcher.lauso.row";
    // The normal-menu row is laid out once before opening. Retain each native row's original
    // margin so the slogan may absorb its preceding divider reserve without moving the panel.
    private static final WeakHashMap<View, Integer> NORMAL_NATIVE_TOP_MARGINS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> COMPACT_NATIVE_GROUP_TOP_MARGINS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> COMPACT_HIDDEN_VISIBILITIES =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> ORIGINAL_CONTAINER_BACKGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Float> ORIGINAL_CONTAINER_ELEVATIONS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> ORIGINAL_CONTAINER_CLIP =
            new WeakHashMap<>();
    private static final WeakHashMap<View, ViewOutlineProvider> ORIGINAL_CONTAINER_OUTLINES =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> ORIGINAL_ROW_BACKGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> ORIGINAL_ROW_FOREGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<TextView, ColorStateList> ORIGINAL_GLASS_TEXT_COLORS = new WeakHashMap<>();
    private static final WeakHashMap<TextView, ColorStateList> APPLIED_GLASS_TEXT_COLORS = new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> APPLIED_ROW_FOREGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> APPLIED_ROW_RIPPLE_TOP_INSETS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Integer> APPLIED_ROW_RIPPLE_COLORS =
            new WeakHashMap<>();
    // ColorOS wraps the interactive rows in white structural containers (for example
    // system_shortcut_icons). They must be transparent when the outer panel becomes glass,
    // otherwise each wrapper paints a long rectangular white block over the surface.
    private static final WeakHashMap<View, Drawable> ORIGINAL_STRUCTURAL_BACKGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Float> ORIGINAL_STRUCTURAL_ELEVATIONS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> APPLIED_PANEL_BACKGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Long> APPLIED_PANEL_COLOR_KEYS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, PopupMaterialGuard> MATERIAL_PRE_DRAW_GUARDS =
            new WeakHashMap<>();
    private static final WeakHashMap<Object, Float> ORIGINAL_BLUR_ALPHA =
            new WeakHashMap<>();
    private static final WeakHashMap<Object, PopupMaterialBinding> POPUP_MATERIAL_SESSIONS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, WeakReference<PopupMaterialBinding>> BORROWED_BLUR_OWNERS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, WeakReference<PopupMaterialBinding>> BACKDROP_CONTROLLERS =
            new WeakHashMap<>();
    private static final ThreadLocal<PopupMaterialBinding> OPENING_MATERIAL = new ThreadLocal<>();
    private static boolean glassSourceHooksReady;
    private static boolean glassRawSourceHookReady;
    // Compact geometry can be finalized more than once for the same popup instance. Keep the
    // native row's baseline values so the bottom inset is applied exactly once.
    private static final WeakHashMap<View, Integer> COMPACT_NATIVE_ORIGINAL_HEIGHTS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Float> COMPACT_NATIVE_ORIGINAL_ICON_TRANSLATIONS =
            new WeakHashMap<>();
    // Measured against the supplied iPhone context-menu reference, not the ColorOS template.
    private static final int IPHONE_MENU_WIDTH_DP = 160;
    private static final int IPHONE_SINGLE_ROW_DP = 32;
    private static final float IPHONE_TEXT_SP = 11f;
    private static final int IPHONE_SLOGAN_TOP_PADDING_DP = 6;
    private static final int IPHONE_SLOGAN_BOTTOM_PADDING_DP = 5;
    // The native row's CENTER_VERTICAL gravity aligns view boxes. On the target ColorOS font
    // the visible glyph center is 2-5px lower than its icon, so only the text is optically
    // raised by one density-independent pixel. Icons and hit bounds remain native.
    private static final int IPHONE_NATIVE_TEXT_OPTICAL_RAISE_DP = 1;
    // Visual comfort retains 65% of the slogan-to-native text gap, i.e. a 35% reduction.
    // It never changes the slogan font, wrapping, or upper optical padding.
    private static final float VISUAL_COMFORT_GAP_SCALE = 0.65f;
    private static final float VISUAL_COMFORT_RASTER_EDGE_ALLOWANCE_DP = 1.5f;
    private static final int IPHONE_NATIVE_VERTICAL_PADDING_DP = 6;
    // ColorOS regular rows use a much taller optical rhythm than the compact surface.
    // These values are derived from the native row text-gap baseline on the target launcher.
    private static final int NORMAL_SLOGAN_TOP_PADDING_DP = 18;
    private static final int NORMAL_SLOGAN_BOTTOM_PADDING_DP = 14;
    private static final int IPHONE_TEXT_START_DP = 39;
    // The icon consumes the left optical gutter. A smaller trailing inset centers
    // the icon-plus-wrapped-text group inside the panel without moving the shared
    // system icon column.
    private static final int IPHONE_TEXT_END_DP = 16;
    private static final int IPHONE_SYSTEM_ICON_DP = 19;
    private static final int IPHONE_ICON_START_DP = 16;
    // Keep the 19dp icon slot aligned with native rows while making only the marker smaller.
    private static final int SLOGAN_MARKER_INSET_DP = 5;
    private static final int IPHONE_OUTER_VERTICAL_INSET_DP = 2;
    private static final int IPHONE_PANEL_RADIUS_DP = 20;
    private static final ViewOutlineProvider PANEL_OUTLINE = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                    dp(view.getContext(), IPHONE_PANEL_RADIUS_DP));
        }
    };
    // Apple-style glass keeps the background recognizable but mutes busy icon colors enough
    // for the foreground menu to remain legible without a full-screen blur.
    private static final int IPHONE_PANEL_FILL_ALPHA = 246;
    private static final int IPHONE_PANEL_FILL_ALPHA_LOW = 234;
    private static final int IPHONE_PANEL_BORDER_ALPHA = 176;
    private static final int IPHONE_PANEL_BORDER_DP = 2;
    // White-on-white feedback is almost invisible on the translucent white panel. A pale blue
    // tint keeps the pressed rectangle readable without the heavy gray-blue look of a dark tint.
    private static final int IPHONE_ROW_RIPPLE_ALPHA = 96;
    private static final int IPHONE_ROW_RIPPLE_RED = 150;
    private static final int IPHONE_ROW_RIPPLE_GREEN = 202;
    private static final int IPHONE_ROW_RIPPLE_BLUE = 240;
    // Oplus can restore its native structural drawable while it finishes opening the popup.
    // Guard only the opening window; a permanent listener would put work on every Launcher frame.
    private static final long MATERIAL_GUARD_DURATION_MS = 220L;

    private final AtomicBoolean hookInstalled = new AtomicBoolean(false);
    private final AtomicBoolean verificationReceiverInstalled = new AtomicBoolean(false);
    private final AtomicBoolean verificationReceiverRegistrationScheduled = new AtomicBoolean(false);

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!LAUNCHER_PACKAGE.equals(param.getPackageName()) || !hookInstalled.compareAndSet(false, true)) {
            return;
        }

        int apiVersion = getApiVersion();
        HookDiagnostics.start(apiVersion);
        if (apiVersion < 101) {
            HookDiagnostics.installation("core.api", new UnsupportedOperationException());
            log(Log.ERROR, TAG, "Modern API < 101; no hook installed");
            return;
        }

        ConfigurationClient.initialize(new FrameworkConfigurationSource(
                () -> getRemotePreferences(ConfigurationContract.REMOTE_PREFERENCES_GROUP)));

        final Class<?> popupClass;
        HookHandle reorderHook = null;
        try {
            popupClass = Class.forName(POPUP_CLASS, false, param.getClassLoader());
            Method reorderAndShow = popupClass.getDeclaredMethod("reorderAndShow", int.class);
            Method orientAboutObject = popupClass.getMethod("orientAboutObject");
            reorderHook = hook(reorderAndShow).intercept(chain -> {
                Object popup = chain.getThisObject();
                PopupMaterialBinding material = beginPopupMaterialSession(popup);
                HookDiagnostics.initializeFromPopup(popup);
                HookDiagnostics.event("menu_open", "");
                try {
                    addSloganRow(popup);
                } catch (Throwable error) {
                    HookDiagnostics.failure("menu.add_row", error);
                    log(Log.ERROR, TAG, "Unable to add Launcher menu row", error);
                }
                PopupMaterialBinding previousOpening = OPENING_MATERIAL.get();
                OPENING_MATERIAL.set(material);
                try {
                    return chain.proceed();
                } catch (Throwable error) {
                    clearPopupMaterialState(popup, material);
                    throw error;
                } finally {
                    if (previousOpening == null) OPENING_MATERIAL.remove();
                    else OPENING_MATERIAL.set(previousOpening);
                }
            });
            hook(orientAboutObject).intercept(chain -> {
                Object popup = chain.getThisObject();
                if (popupClass.isInstance(popup)) {
                    try {
                        // Oplus measures the popup here and uses that result immediately
                        // afterwards to construct the open animator. The slogan row must
                        // already have its final height, rather than requesting a relayout
                        // after the animator has captured the popup geometry.
                        finalizeSloganGeometryBeforeOrient(popup);
                    } catch (Throwable error) {
                        HookDiagnostics.failure("menu.pre_measure", error);
                        log(Log.WARN, TAG, "Unable to prepare slogan before popup measurement", error);
                    }
                }
                Object result = chain.proceed();
                if (popupClass.isInstance(popup)) {
                    try {
                        recordSloganGeometry(popup, "after_orient");
                    } catch (Throwable error) {
                        HookDiagnostics.failure("menu.post_measure", error);
                        log(Log.WARN, TAG, "Unable to observe measured slogan geometry", error);
                    }
                }
                return result;
            });
        } catch (Throwable error) {
            boolean rolledBack = true;
            if (reorderHook != null) {
                try {
                    reorderHook.unhook();
                } catch (Throwable rollbackError) {
                    rolledBack = false;
                    HookDiagnostics.installation("core.rollback", rollbackError);
                    log(Log.ERROR, TAG,
                            "Unable to roll back partial geometry hook; duplicate installation blocked",
                            rollbackError);
                }
            }
            if (rolledBack) hookInstalled.set(false);
            HookDiagnostics.installation("core.geometry", error);
            log(Log.ERROR, TAG, "Launcher geometry hook installation failed", error);
            return;
        }

        HookDiagnostics.installation("core.geometry", null);
        installGlassSourceHooks(param.getClassLoader());
        installOptionalPopupMaterialHooks(popupClass);
        installMenuContentHooks(param.getClassLoader());
        installLauncherVerificationReceiver(param.getClassLoader());
        log(Log.INFO, TAG, "Hook installed for " + POPUP_CLASS + ".reorderAndShow(int)");
    }

    /** Optional material hooks must never block the core pre-measure geometry hook. */
    private void installOptionalPopupMaterialHooks(Class<?> popupClass) {
        installPopupBackdropAnimationHook(popupClass.getClassLoader());
        installPopupDragHook(popupClass);
        try {
            Method onCreateOpenAnimation = popupClass.getDeclaredMethod(
                    "onCreateOpenAnimation", AnimatorSet.class);
            hook(onCreateOpenAnimation).intercept(chain -> {
                Object popup = chain.getThisObject();
                PopupMaterialBinding material = materialSession(popup);
                try {
                    stabilizePopupMaterial(popup);
                } catch (Throwable error) {
                    HookDiagnostics.failure("material.prepare_open", error);
                    log(Log.WARN, TAG, "Unable to prepare popup material", error);
                }
                Object result;
                try {
                    result = chain.proceed();
                } catch (Throwable error) {
                    clearPopupMaterialState(popup, material);
                    throw error;
                }
                try {
                    // ColorOS rebuilds the native row backgrounds while creating the animator.
                    // Apply the glass surface again after that rebuild, otherwise the restored
                    // system selector paints rectangular white row blocks over the panel.
                    stabilizePopupMaterial(popup);
                    // Oplus starts this AnimatorSet only after this callback returns. Rebuild
                    // the first divider only when the LauSo row created that boundary.
                    restoreNormalNativeDividersBeforeOpenAnimation(popup);
                    armPopupMaterialGuard(popup);
                } catch (Throwable error) {
                    HookDiagnostics.failure("material.restore_divider", error);
                    log(Log.WARN, TAG, "Unable to restore regular-menu divider", error);
                }
                return result;
            });
            HookDiagnostics.installation("material.open", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("material.open", error);
            log(Log.WARN, TAG, "Open material hook unavailable", error);
        }

        try {
            Method onCreateCloseAnimation = popupClass.getDeclaredMethod(
                    "onCreateCloseAnimation", AnimatorSet.class);
            hook(onCreateCloseAnimation).intercept(chain -> {
                Object popup = chain.getThisObject();
                beginPopupMaterialClose(popup);
                PopupMaterialBinding material = POPUP_MATERIAL_SESSIONS.get(popup);
                try {
                    // getOpenCloseAnimator(false, ...) restores popup_container_background
                    // immediately before this callback. Restore the chosen panel before the
                    // first close-animation frame is scheduled.
                    if (material != null) stabilizePopupMaterial(popup);
                } catch (Throwable error) {
                    HookDiagnostics.failure("material.prepare_close", error);
                    log(Log.WARN, TAG, "Unable to keep popup material during close", error);
                }
                Object closeAnimation = chain.getArg(0);
                Object result;
                try {
                    result = chain.proceed();
                } catch (Throwable error) {
                    // No close animation will own cleanup when the native builder fails.
                    clearPopupMaterialState(popup, material);
                    throw error;
                }
                schedulePopupMaterialCleanup(popup, closeAnimation, material);
                return result;
            });
            HookDiagnostics.installation("material.close", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("material.close", error);
            log(Log.WARN, TAG, "Close material hook unavailable", error);
        }

        // A parameterless late closeComplete cannot identify the opening it belongs to.
        // Cleanup is owned by the captured animator generation and the panel detach listener.
        HookDiagnostics.installation("material.cleanup", null);
    }

    private void installPopupDragHook(Class<?> popupClass) {
        try {
            ClassLoader loader = popupClass.getClassLoader();
            Class<?> dragObject = Class.forName(
                    "com.android.launcher3.DropTarget$DragObject", false, loader);
            Class<?> dragOptions = Class.forName(
                    "com.android.launcher3.dragndrop.DragOptions", false, loader);
            hook(popupClass.getDeclaredMethod("onDragStart", dragObject, dragOptions))
                    .intercept(chain -> {
                        beginPopupMaterialClose(chain.getThisObject());
                        return chain.proceed();
                    });
            HookDiagnostics.installation("material.drag", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("material.drag", error);
            log(Log.WARN, TAG, "Drag material hook unavailable", error);
        }
    }

    private void installPopupBackdropAnimationHook(ClassLoader loader) {
        try {
            Class<?> blurClass = Class.forName(
                    "com.android.launcher3.popup.PopupBlurView", false, loader);
            hook(blurClass.getDeclaredMethod("createBlurAnim", boolean.class)).intercept(chain -> {
                // Keep the native blur-service and animator lifecycle, including its close
                // callbacks. Only the visual alpha is suppressed for our current owner.
                Object animation = chain.proceed();
                try {
                    constrainPopupBackdropAnimation(chain.getThisObject(), animation);
                } catch (RuntimeException | LinkageError error) {
                    HookDiagnostics.failure("material.backdrop_animation", error);
                    log(Log.WARN, TAG, "Unable to constrain popup backdrop animation", error);
                }
                return animation;
            });
            HookDiagnostics.installation("material.backdrop_animation", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("material.backdrop_animation", error);
            log(Log.WARN, TAG, "Backdrop animation hook unavailable", error);
        }
    }

    private static void beginPopupMaterialClose(Object popup) {
        PopupMaterialBinding binding = POPUP_MATERIAL_SESSIONS.get(popup);
        if (binding != null && binding.isCurrent()) binding.closing = true;
    }

    private static void constrainPopupBackdropAnimation(Object value, Object animation) {
        if (!(value instanceof View) || !(animation instanceof ObjectAnimator)) return;
        View backdrop = (View) value;
        WeakReference<PopupMaterialBinding> owner = BACKDROP_CONTROLLERS.get(backdrop);
        PopupMaterialBinding binding = owner == null ? null : owner.get();
        if (binding == null || !binding.isCurrent() || !binding.hidesBackdrop()
                || binding.controlledBackdrop.get() != backdrop) return;
        ((ObjectAnimator) animation).setFloatValues(0f, 0f);
        backdrop.setAlpha(0f);
    }

    private void installGlassSourceHooks(ClassLoader loader) {
        HookHandle wallpaperHook = null;
        HookHandle dragLayerHook = null;
        try {
            Class<?> type = Class.forName("com.android.launcher3.popup.PopupBlurView", false, loader);
            wallpaperHook = hook(type.getDeclaredMethod("setWallpaperDrawable", Drawable.class))
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        refreshBorrowedSource(chain.getThisObject());
                        return result;
                    });
            dragLayerHook = hook(type.getDeclaredMethod("setDragLayerDrawable", Drawable.class)).intercept(chain -> {
                Object result = chain.proceed();
                refreshBorrowedSource(chain.getThisObject());
                return result;
            });
            glassSourceHooksReady = true;
            HookDiagnostics.installation("glass.sources", null);
            installRawSourceHook(loader, type);
        } catch (Throwable error) {
            glassSourceHooksReady = false;
            Throwable dragLayerRollbackFailure = null;
            Throwable wallpaperRollbackFailure = null;
            try {
                if (dragLayerHook != null) dragLayerHook.unhook();
            } catch (Throwable rollbackFailure) {
                dragLayerRollbackFailure = rollbackFailure;
            }
            try {
                if (wallpaperHook != null) wallpaperHook.unhook();
            } catch (Throwable rollbackFailure) {
                wallpaperRollbackFailure = rollbackFailure;
            }
            if (dragLayerRollbackFailure != null && dragLayerRollbackFailure != error) {
                error.addSuppressed(dragLayerRollbackFailure);
            }
            if (wallpaperRollbackFailure != null && wallpaperRollbackFailure != error) {
                error.addSuppressed(wallpaperRollbackFailure);
            }
            HookDiagnostics.installation("glass.sources", error);
        }
    }

    private void installRawSourceHook(ClassLoader loader, Class<?> blurType) {
        try {
            Class<?> launcherType = Class.forName("com.android.launcher.Launcher", false, loader);
            Class<?> helperType = Class.forName("com.android.launcher3.popup.PopupBlurHelper", false, loader);
            Method noBlur = helperType.getDeclaredMethod("loadPopupNoBlurBg", launcherType, blurType);
            Method dragLayerGetter = launcherType.getMethod("getDragLayer");
            Method workspaceGetter = launcherType.getMethod("getWorkspace");
            Class<?> stackType = Class.forName("com.android.launcher3.stack.view.StackExternalAnimationHelper", false, loader);
            Field stackInstance = stackType.getField("INSTANCE");
            Method stackHardwareGetter = stackType.getMethod("getWorkspaceSetLayerTypeHardware");
            hook(helperType.getDeclaredMethod("loadPopupBlurBg", launcherType, blurType)).intercept(chain -> {
                PopupMaterialBinding binding = OPENING_MATERIAL.get();
                if (binding == null || !binding.isCurrent() || binding.session.style() != MenuStyle.GLASS
                        || Build.VERSION.SDK_INT < 33 || Looper.myLooper() != Looper.getMainLooper()
                        || !(chain.getArg(1) instanceof View)) return chain.proceed();
                if (!binding.session.disableBackdrop()) {
                    // This View is also the visible full-screen backdrop. Keep its native
                    // blurred sources when the user has not disabled that backdrop.
                    binding.rawSource.nativeFallback("native_backdrop_enabled");
                    return chain.proceed();
                }
                View nativeBlur = (View) chain.getArg(1);
                if (binding.rawSource.attempted()) {
                    if (binding.rawSourceOwner.get() != nativeBlur) binding.rawSource.fail("raw_owner_changed");
                    return null;
                }
                final Object nativeDesktop;
                final boolean nativeWorkspaceRepair;
                try {
                    nativeDesktop = dragLayerGetter.invoke(chain.getArg(0));
                    Object nativeWorkspace = workspaceGetter.invoke(chain.getArg(0));
                    int layerType = nativeWorkspace instanceof View
                            ? ((View) nativeWorkspace).getLayerType() : View.LAYER_TYPE_NONE;
                    boolean stackHardware = layerType == View.LAYER_TYPE_HARDWARE
                            && Boolean.TRUE.equals(stackHardwareGetter.invoke(stackInstance.get(null)));
                    nativeWorkspaceRepair = PopupRawSourceState.needsNativeWorkspaceRepair(
                            nativeWorkspace instanceof View, layerType, stackHardware);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    binding.rawSource.nativeFallback("raw_preflight_failed");
                    HookDiagnostics.failure("glass.raw_preflight", failure);
                    return chain.proceed();
                }
                if (!(nativeDesktop instanceof View)) {
                    binding.rawSource.nativeFallback("raw_desktop_unavailable");
                    return chain.proceed();
                }
                View desktop = (View) nativeDesktop;
                Object popup = binding.popup.get();
                boolean excluded = popup instanceof View && ((View) popup).getParent() == null
                        && !((View) popup).isAttachedToWindow() && ((View) popup).getVisibility() == View.INVISIBLE
                        && nativeBlur.getParent() == null && !nativeBlur.isAttachedToWindow();
                PopupRawSourceState.Route route = binding.rawSource.route(binding.session.style(),
                        binding.session.disableBackdrop(),
                        Build.VERSION.SDK_INT, binding.isCurrent(), true, excluded, nativeWorkspaceRepair,
                        desktop.getWidth(), desktop.getHeight());
                if (route == PopupRawSourceState.Route.NATIVE) return chain.proceed();
                if (route == PopupRawSourceState.Route.HANDLED) {
                    if (binding.rawSourceOwner.get() != nativeBlur) binding.rawSource.fail("raw_owner_changed");
                    return null;
                }
                binding.rawSourceOwner = new WeakReference<>(nativeBlur);
                try {
                    // The native helper owns its one capture and both BitmapDrawables. Its
                    // sources are produced before either consumer is added to the drag layer.
                    noBlur.invoke(chain.getThisObject(), chain.getArg(0), nativeBlur);
                    binding.completeRawSource(nativeBlur);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError | OutOfMemoryError failure) {
                    binding.rawSource.fail("raw_capture_failed");
                    HookDiagnostics.failure("glass.raw_capture", failure);
                }
                // A partial native invocation may already have captured the desktop. Retrying
                // the original helper would capture again; keep the readable local fallback.
                return null;
            });
            glassRawSourceHookReady = true;
            HookDiagnostics.installation("glass.raw_source", null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            glassRawSourceHookReady = false;
            HookDiagnostics.installation("glass.raw_source", failure);
        }
    }

    private static void refreshBorrowedSource(Object value) {
        if (!(value instanceof View)) return;
        View source = (View) value;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            source.post(() -> refreshBorrowedSource(source));
            return;
        }
        WeakReference<PopupMaterialBinding> reference = BORROWED_BLUR_OWNERS.get(source);
        PopupMaterialBinding binding = reference == null ? null : reference.get();
        if (binding != null && binding.isCurrent()) {
            try {
                binding.refreshSource(source);
            } catch (RuntimeException | LinkageError | OutOfMemoryError failure) {
                if (binding.glass != null) binding.glass.unavailable("source_read_failed");
                HookDiagnostics.failure("glass.source_update", failure);
            }
        }
    }

    /** Installs only the documented ColorOS menu visibility hooks in the Launcher process. */
    private void installMenuContentHooks(ClassLoader classLoader) {
        final String shortcutBase = "com.android.launcher3.popup.OplusBaseSystemShortcut$";
        installExtraVisibilityHook(classLoader, shortcutBase + "PrivacyLock",
                MenuContentSettings.HIDE_PRIVACY_LOCK);
        installExtraVisibilityHook(classLoader, shortcutBase + "ClosePrivacyLock",
                MenuContentSettings.HIDE_CLOSE_PRIVACY_LOCK);
        installExtraVisibilityHook(classLoader, shortcutBase + "OplusAppInfo",
                MenuContentSettings.HIDE_APP_INFO);
        installExtraVisibilityHook(classLoader, shortcutBase + "AppUninstall",
                MenuContentSettings.HIDE_APP_UNINSTALL);
        installExtraVisibilityHook(classLoader, shortcutBase + "AppShare",
                MenuContentSettings.HIDE_APP_SHARE);
        installExtraVisibilityHook(classLoader, shortcutBase + "AppEdit",
                MenuContentSettings.HIDE_APP_EDIT);
        installExtraVisibilityHook(classLoader, shortcutBase + "CardAdd",
                MenuContentSettings.HIDE_SERVICE_CARD);
        installMoreFlatteningHooks(classLoader, shortcutBase);
        installDeepShortcutHooks(classLoader);
    }

    private void installExtraVisibilityHook(ClassLoader classLoader, String className, String option) {
        try {
            Class<?> shortcutClass = Class.forName(className, false, classLoader);
            Method isEnabled = shortcutClass.getDeclaredMethod("isEnabled");
            hook(isEnabled).intercept(chain -> {
                if (MenuContentSettings.read(option)) {
                    return false;
                }
                return chain.proceed();
            });
            HookDiagnostics.installation("visibility." + className, null);
        } catch (Throwable error) {
            HookDiagnostics.installation("visibility." + className, error);
            log(Log.WARN, TAG, "Menu visibility hook unavailable for " + className, error);
        }
    }

    private void installMoreFlatteningHooks(ClassLoader classLoader, String shortcutBase) {
        try {
            Class<?> moreClass = Class.forName(shortcutBase + "MordFunctions", false, classLoader);
            Method isEnabled = moreClass.getDeclaredMethod("isEnabled");
            hook(isEnabled).intercept(chain -> {
                if (MenuContentSettings.read(MenuContentSettings.DISABLE_LONG_PRESS_MENU)) {
                    return false;
                }
                return chain.proceed();
            });
            HookDiagnostics.installation("more.visibility", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("more.visibility", error);
            log(Log.WARN, TAG, "More-functions visibility hook unavailable", error);
        }

        // ColorOS suppresses direct entries whenever a deep shortcut exists unless the
        // shortcut instance is marked as a more-menu item. Reusing that native flag lets
        // the existing container place the entries without deleting views after layout.
        final String[] directEntries = {
                "PrivacyLock",
                "ClosePrivacyLock",
                "OplusAppInfo",
                "AppShare",
                "AppEdit",
        };
        Class<?> activityClass;
        Class<?> itemInfoClass;
        try {
            activityClass = Class.forName(
                    "com.android.launcher3.BaseDraggingActivity", false, classLoader);
            itemInfoClass = Class.forName(
                    "com.android.launcher3.model.data.ItemInfo", false, classLoader);
        } catch (Throwable error) {
            HookDiagnostics.installation("more.constructor_types", error);
            log(Log.WARN, TAG, "More-functions constructor types unavailable", error);
            return;
        }
        for (String entry : directEntries) {
            installMoreFlatteningConstructorHook(
                    classLoader, shortcutBase, activityClass, itemInfoClass, entry);
        }
    }

    private void installMoreFlatteningConstructorHook(
            ClassLoader classLoader,
            String shortcutBase,
            Class<?> activityClass,
            Class<?> itemInfoClass,
            String entry) {
        String className = shortcutBase + entry;
        try {
            Class<?> entryClass = Class.forName(className, false, classLoader);
            Constructor<?> constructor = entryClass.getDeclaredConstructor(
                    activityClass, itemInfoClass, View.class);
            hook(constructor).intercept(chain -> {
                Object result = chain.proceed();
                Object shortcut = chain.getThisObject();
                if (MenuContentSettings.read(MenuContentSettings.DISABLE_LONG_PRESS_MENU)) {
                    writeField(shortcut, "mMoreShortcut", true);
                }
                return result;
            });
            HookDiagnostics.installation("more.flatten." + entry, null);
        } catch (Throwable error) {
            HookDiagnostics.installation("more.flatten." + entry, error);
            log(Log.WARN, TAG,
                    "More-functions flattening hook unavailable for " + className, error);
        }
    }

    private void installDeepShortcutHooks(ClassLoader classLoader) {
        final Class<?> itemInfoClass;
        try {
            itemInfoClass = Class.forName(
                    "com.android.launcher3.model.data.ItemInfo", false, classLoader);
        } catch (Throwable error) {
            HookDiagnostics.installation("deep_shortcuts.item_type", error);
            log(Log.WARN, TAG, "Deep-shortcut item type unavailable", error);
            return;
        }

        try {
            Class<?> providerClass = Class.forName(
                    "com.android.launcher3.popup.PopupDataProvider", false, classLoader);
            try {
                Method countForItem = providerClass.getDeclaredMethod(
                        "getShortcutCountForItem", itemInfoClass);
                hook(countForItem).intercept(chain -> hideDeepShortcuts()
                        ? 0 : chain.proceed());
                HookDiagnostics.installation("deep_shortcuts.item_count", null);
            } catch (Throwable error) {
                HookDiagnostics.installation("deep_shortcuts.item_count", error);
                log(Log.WARN, TAG,
                        "Deep-shortcut item-count hook unavailable", error);
            }
            try {
                Method countForContext = providerClass.getDeclaredMethod(
                        "getShortcutCountForItem", Context.class, itemInfoClass);
                hook(countForContext).intercept(chain -> hideDeepShortcuts()
                        ? 0 : chain.proceed());
                HookDiagnostics.installation("deep_shortcuts.context_count", null);
            } catch (Throwable error) {
                HookDiagnostics.installation("deep_shortcuts.context_count", error);
                log(Log.WARN, TAG,
                        "Deep-shortcut context-count hook unavailable", error);
            }
        } catch (Throwable error) {
            HookDiagnostics.installation("deep_shortcuts.provider", error);
            log(Log.WARN, TAG, "Deep-shortcut provider unavailable", error);
        }

        try {
            Class<?> populatorClass = Class.forName(
                    "com.android.launcher3.popup.PopupPopulator", false, classLoader);
            Method shortcutList = populatorClass.getDeclaredMethod(
                    "getShortcutInfoList", Context.class, itemInfoClass);
            hook(shortcutList).intercept(chain -> hideDeepShortcuts()
                    ? Collections.emptyList() : chain.proceed());
            HookDiagnostics.installation("deep_shortcuts.list", null);
        } catch (Throwable error) {
            HookDiagnostics.installation("deep_shortcuts.list", error);
            log(Log.WARN, TAG, "Deep-shortcut list hook unavailable", error);
        }
    }

    private static boolean hideDeepShortcuts() {
        return MenuContentSettings.read(MenuContentSettings.HIDE_DEEP_SHORTCUTS);
    }

    private static Context popupContext(Object popup) {
        if (!(popup instanceof View)) {
            throw new IllegalStateException("Launcher popup is not a View");
        }
        Context context = ((View) popup).getContext();
        if (context == null) {
            throw new IllegalStateException("Launcher popup has no Context");
        }
        return context;
    }

    private void addSloganRow(Object popup) throws Exception {
        View longPressedView = (View) readField(popup, "mLongPressedView");
        String targetPackage = longPressedView == null ? null : targetPackage(longPressedView.getTag());
        if (targetPackage == null) {
            HookDiagnostics.event("menu_skip", "reason=missing_target");
            return;
        }

        ViewGroup shortcuts = (ViewGroup) readField(popup, "mPopupShortcutContainer");
        if (shortcuts == null || shortcuts.findViewWithTag(ROW_TAG) != null) {
            HookDiagnostics.event("menu_skip", shortcuts == null
                    ? "reason=missing_container" : "reason=row_exists");
            return;
        }

        Context context = shortcuts.getContext();
        HookDiagnostics.initialize(context);
        PopupMaterialBinding opening = materialSession(popup);
        SloganRule rule = opening.session.findRule(targetPackage);
        HookDiagnostics.ruleMatch(targetPackage, rule != null);
        if (rule == null) {
            return;
        }
        int layoutId = context.getResources().getIdentifier(
                "oplus_deep_shortcut", "layout", LAUNCHER_PACKAGE);
        int textId = context.getResources().getIdentifier(
                "bubble_text", "id", LAUNCHER_PACKAGE);
        int iconId = context.getResources().getIdentifier("icon", "id", LAUNCHER_PACKAGE);
        if (layoutId == 0 || textId == 0 || iconId == 0) {
            HookDiagnostics.event("menu_skip", "reason=missing_resource");
            log(Log.WARN, TAG, "Launcher menu resource IDs were not found");
            return;
        }

        View row = LayoutInflater.from(context).inflate(layoutId, shortcuts, false);
        TextView text = row.findViewById(textId);
        View icon = row.findViewById(iconId);
        if (text == null || icon == null) {
            HookDiagnostics.event("menu_skip", "reason=missing_row_views");
            log(Log.WARN, TAG, "Launcher menu row did not contain text or icon");
            return;
        }

        boolean compact = opening.session.compact();
        configureMenuText(text, rule, compact, opening.session.style() == MenuStyle.GLASS);
        // The title and subtitle are semantic fields. Allow them to wrap completely,
        // then derive the row height from the measured text instead of truncating it.
        text.setMaxLines(Integer.MAX_VALUE);
        text.setEllipsize(null);
        text.setSingleLine(false);
        text.setHorizontallyScrolling(false);
        text.setMinLines(1);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(0f, 1f);
        text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        // The ColorOS row template inflates bubble_text as MATCH_PARENT because system
        // rows are fixed-height. A slogan row is content-height, so retain only the
        // actual text block and center that block in the row.
        ViewGroup.LayoutParams textParams = text.getLayoutParams();
        if (textParams != null) {
            textParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (textParams instanceof FrameLayout.LayoutParams) {
                ((FrameLayout.LayoutParams) textParams).gravity =
                        Gravity.START | Gravity.CENTER_VERTICAL;
            }
            text.setLayoutParams(textParams);
        }
        text.setContentDescription(contentDescription(rule));
        // Keep this slot on the same horizontal centerline as Launcher's system icons.
        // The compact pass gives every icon the same 19dp slot; this inset then makes
        // the custom marker deliberately smaller without shifting it to the right.
        icon.setBackground(smallCircle(context, menuPrimaryColor(context), SLOGAN_MARKER_INSET_DP));
        // The custom row is the first item, so its own top divider would be above the
        // slogan. The boundary belongs to the first native system row below it.
        setDividerVisible(row, false);

        row.setTag(ROW_TAG);
        row.setContentDescription(contentDescription(rule));
        row.setOnClickListener(clicked -> {
            HookDiagnostics.menuClick(targetPackage);
            // Let ColorOS consume the same Back event as a normal user cancellation. The
            // native path owns the stretch/drag animation and clears its private overlays;
            // manually hiding those views leaves the smaller white resize ring behind.
            boolean backInjected = injectFastBackKey();
            HookDiagnostics.event("click_route", backInjected
                    ? "route=back_injected" : "route=close_fallback");
            if (!backInjected) {
                closePopup(popup);
            } else {
                // A few firmware builds accept the injected event but keep this popup alive
                // for one frame. Close only the Launcher popup as a local fallback; the Back
                // event itself has already been delivered to the currently focused window.
                View fallbackAnchor = popup instanceof View ? (View) popup : longPressedView;
                if (fallbackAnchor != null) {
                    fallbackAnchor.postDelayed(() -> {
                        if (opening.isCurrent() && isPopupStillVisible(popup)) {
                            HookDiagnostics.event("click_route", "route=delayed_close_fallback");
                            closePopup(popup);
                        }
                    }, 48L);
                }
            }
            String message = rule.getToastMessage();
            if (!message.isEmpty()) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
                HookDiagnostics.event("click_feedback", "toast_shown=true");
            }
        });
        shortcuts.addView(row, 0);
        HookDiagnostics.event("menu_row_added", compact ? "compact=true" : "compact=false");
    }

    private static void applyPanelBackground(Object popup, PopupMaterialBinding binding) {
        Object value = readFieldUnchecked(popup, "mAllPopupShortcutContainer");
        if (!(value instanceof View)) return;
        View container = (View) value;
        binding.bindPanel(container);
        if (binding.session.style() == MenuStyle.NATIVE) {
            removePopupMaterialGuard(container);
            restorePanelBackground(container);
            binding.session.report("native", "native", "selected");
            return;
        }
        if (!ORIGINAL_CONTAINER_BACKGROUNDS.containsKey(container)) {
            ORIGINAL_CONTAINER_BACKGROUNDS.put(container, container.getBackground());
            ORIGINAL_CONTAINER_ELEVATIONS.put(container, container.getElevation());
            ORIGINAL_CONTAINER_CLIP.put(container, container.getClipToOutline());
            ORIGINAL_CONTAINER_OUTLINES.put(container, container.getOutlineProvider());
        }
        if (binding.session.style() == MenuStyle.GLASS) {
            binding.installGlass(container);
        } else {
            applyTranslucentPanelBackground(container);
            binding.bindPanel(container);
            binding.session.report("translucent", "gradient", "selected");
        }
        container.setClipToOutline(true);
        if (container.getOutlineProvider() != PANEL_OUTLINE) {
            container.setOutlineProvider(PANEL_OUTLINE);
        }
        // ArrowPopup already owns the outer 2dp elevation. Adding another elevated inner panel
        // makes its shadow double and expand visibly while ColorOS scales the popup open/closed.
        container.setElevation(0f);
        if (container instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) container;
            makeStructuralContainersTransparent(group, container.getContext());
            makeShortcutRowsTransparent(group, container.getContext(), binding.session.compact(),
                    binding.session.comfort(), binding.session.style() == MenuStyle.GLASS);
        }
    }

    private static void applyTranslucentPanelBackground(View container) {
        Context context = container.getContext();
        boolean dark = isDarkMenu(context);
        int base = dark ? launcherColor(context, "coui_color_surface_top", Color.rgb(34, 36, 40))
                : Color.WHITE;
        long colorKey = ((dark ? 1L : 0L) << 32) | (base & 0xffffffffL);
        Drawable applied = APPLIED_PANEL_BACKGROUNDS.get(container);
        Long appliedKey = APPLIED_PANEL_COLOR_KEYS.get(container);
        if (applied == null || appliedKey == null || appliedKey != colorKey) {
            GradientDrawable material = new GradientDrawable();
            material.setShape(GradientDrawable.RECTANGLE);
            // Keep the home screen sharp by default. The alpha lets the wallpaper tint the
            // surface slightly, matching the iOS material without a full-screen blur layer.
            material.setColors(dark ? new int[]{
                    Color.argb(236, Color.red(base), Color.green(base), Color.blue(base)),
                    Color.argb(224, Math.max(0, Color.red(base) - 4),
                            Math.max(0, Color.green(base) - 4), Math.max(0, Color.blue(base) - 2)),
                    Color.argb(236, Color.red(base), Color.green(base), Color.blue(base)),
            } : new int[]{
                    Color.argb(IPHONE_PANEL_FILL_ALPHA, 255, 255, 255),
                    Color.argb(IPHONE_PANEL_FILL_ALPHA_LOW, 246, 249, 255),
                    Color.argb(IPHONE_PANEL_FILL_ALPHA, 255, 255, 255),
            });
            material.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            // A restrained white edge catches the glass highlight without creating another
            // opaque panel or changing the hit bounds of any menu row.
            material.setStroke(dp(container.getContext(), IPHONE_PANEL_BORDER_DP),
                    Color.argb(dark ? 44 : IPHONE_PANEL_BORDER_ALPHA, 255, 255, 255));
            material.setCornerRadius(dp(container.getContext(), IPHONE_PANEL_RADIUS_DP));
            applied = material;
            APPLIED_PANEL_BACKGROUNDS.put(container, applied);
            APPLIED_PANEL_COLOR_KEYS.put(container, colorKey);
        }
        if (container.getBackground() != applied) {
            container.setBackground(applied);
        }
    }

    /**
     * Restores and releases saved state in one tree walk. Drawable callbacks and outline
     * providers can point back to their View, so weak keys alone do not release that state.
     */
    private static void restorePanelBackground(View view) {
        CleanupFailures failures = new CleanupFailures();
        restorePanelBackground(view, failures);
        failures.throwIfAny();
    }

    private static void restorePanelBackground(View view, CleanupFailures failures) {
        if (view instanceof TextView) failures.run(() -> restoreNativeGlassText((TextView) view));
        if (ORIGINAL_CONTAINER_BACKGROUNDS.containsKey(view)) {
            failures.run(() -> view.setBackground(ORIGINAL_CONTAINER_BACKGROUNDS.get(view)));
            failures.run(() -> view.setElevation(ORIGINAL_CONTAINER_ELEVATIONS.getOrDefault(view, 0f)));
            failures.run(() -> view.setClipToOutline(ORIGINAL_CONTAINER_CLIP.getOrDefault(view, false)));
            failures.run(() -> view.setOutlineProvider(ORIGINAL_CONTAINER_OUTLINES.get(view)));
        }
        if (ORIGINAL_STRUCTURAL_BACKGROUNDS.containsKey(view)) {
            failures.run(() -> view.setBackground(ORIGINAL_STRUCTURAL_BACKGROUNDS.get(view)));
        }
        if (ORIGINAL_STRUCTURAL_ELEVATIONS.containsKey(view)) {
            failures.run(() -> view.setElevation(ORIGINAL_STRUCTURAL_ELEVATIONS.get(view)));
        }
        if (ORIGINAL_ROW_BACKGROUNDS.containsKey(view)) {
            failures.run(() -> view.setBackground(ORIGINAL_ROW_BACKGROUNDS.get(view)));
            failures.run(() -> view.setForeground(ORIGINAL_ROW_FOREGROUNDS.get(view)));
        }
        ORIGINAL_CONTAINER_BACKGROUNDS.remove(view);
        ORIGINAL_CONTAINER_ELEVATIONS.remove(view);
        ORIGINAL_CONTAINER_CLIP.remove(view);
        ORIGINAL_CONTAINER_OUTLINES.remove(view);
        ORIGINAL_ROW_BACKGROUNDS.remove(view);
        ORIGINAL_ROW_FOREGROUNDS.remove(view);
        APPLIED_ROW_FOREGROUNDS.remove(view);
        APPLIED_ROW_RIPPLE_TOP_INSETS.remove(view);
        APPLIED_ROW_RIPPLE_COLORS.remove(view);
        ORIGINAL_STRUCTURAL_BACKGROUNDS.remove(view);
        ORIGINAL_STRUCTURAL_ELEVATIONS.remove(view);
        APPLIED_PANEL_BACKGROUNDS.remove(view);
        APPLIED_PANEL_COLOR_KEYS.remove(view);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            final int childIndex = index;
            failures.run(() -> restorePanelBackground(group.getChildAt(childIndex), failures));
        }
    }

    @FunctionalInterface
    private interface CleanupStep {
        void run() throws Exception;
    }

    /** Cleanup completes independent steps before reporting the original failure. */
    private static final class CleanupFailures {
        private Throwable first;

        void run(CleanupStep step) {
            try {
                step.run();
            } catch (Throwable failure) {
                if (first == null) first = failure;
                else if (first != failure) first.addSuppressed(failure);
            }
        }

        void throwIfAny() {
            if (first instanceof RuntimeException) throw (RuntimeException) first;
            if (first instanceof Error) throw (Error) first;
            if (first != null) throw new IllegalStateException("Unable to restore popup material", first);
        }

        void report(String operation) {
            if (first == null) return;
            // These callbacks run inside native listener dispatch/removal. Reporting must
            // not prevent the next native listener or the caller's finish() from running.
            try {
                HookDiagnostics.failure(operation, first);
                Log.w(TAG, "Unable to restore popup material: " + operation, first);
            } catch (Throwable ignored) {
                // Diagnostics are best-effort at the framework callback boundary.
            }
        }
    }

    private static void schedulePopupMaterialCleanup(
            Object popup, Object animationArg, PopupMaterialBinding binding) {
        if (binding != null && binding.isCurrent()) binding.closing = true;
        if (!(animationArg instanceof AnimatorSet) || binding == null) {
            return;
        }
        AnimatorSet closeAnimation = (AnimatorSet) animationArg;
        closeAnimation.addListener(new Animator.AnimatorListener() {
            @Override
            public void onAnimationStart(Animator animation) {
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                CleanupFailures failures = new CleanupFailures();
                failures.run(() -> clearPopupMaterialState(popup, binding));
                failures.run(() -> animation.removeListener(this));
                failures.report("material.close_cleanup");
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                // Animator guarantees onAnimationEnd after cancellation. Keep the material
                // intact during cancellation itself in case the popup is reopened immediately.
            }

            @Override
            public void onAnimationRepeat(Animator animation) {
            }
        });
    }

    private static void clearPopupMaterialState(Object popup) {
        clearPopupMaterialState(popup, POPUP_MATERIAL_SESSIONS.get(popup));
    }

    private static void clearPopupMaterialState(Object popup, PopupMaterialBinding binding) {
        if (binding == null) return;
        if (POPUP_MATERIAL_SESSIONS.get(popup) != binding) {
            binding.release();
            return;
        }
        CleanupFailures failures = new CleanupFailures();
        try {
            Object value = readFieldUnchecked(popup, "mAllPopupShortcutContainer");
            if (value instanceof View) {
                View container = (View) value;
                failures.run(() -> removePopupMaterialGuard(container));
                failures.run(() -> restorePanelBackground(container, failures));
            }
            failures.run(() -> restorePopupBackdrop(popup));
        } finally {
            if (POPUP_MATERIAL_SESSIONS.get(popup) == binding) {
                ORIGINAL_BLUR_ALPHA.remove(popup);
                POPUP_MATERIAL_SESSIONS.remove(popup);
            }
            failures.run(binding::release);
        }
        failures.throwIfAny();
    }

    private static PopupMaterialBinding beginPopupMaterialSession(Object popup) {
        PopupMaterialBinding previous = POPUP_MATERIAL_SESSIONS.get(popup);
        if (previous != null) clearPopupMaterialState(popup, previous);
        PopupMaterialBinding binding = new PopupMaterialBinding(popup,
                new PopupMaterialSession(ConfigurationClient.snapshot()));
        POPUP_MATERIAL_SESSIONS.put(popup, binding);
        return binding;
    }

    private static PopupMaterialBinding materialSession(Object popup) {
        PopupMaterialBinding binding = POPUP_MATERIAL_SESSIONS.get(popup);
        return binding != null ? binding : beginPopupMaterialSession(popup);
    }

    /** Owns listeners and our RenderNode, but never owns the native bitmap or blur View. */
    private static final class PopupMaterialBinding implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnPreDrawListener {
        final PopupMaterialSession session;
        final WeakReference<Object> popup;
        WeakReference<View> panel = new WeakReference<>(null);
        WeakReference<View> source = new WeakReference<>(null);
        WeakReference<View> controlledBackdrop = new WeakReference<>(null);
        WeakReference<View> rawSourceOwner = new WeakReference<>(null);
        WeakReference<Drawable> rawWallpaper = new WeakReference<>(null);
        WeakReference<Drawable> rawDesktop = new WeakReference<>(null);
        final PopupRawSourceState rawSource = new PopupRawSourceState(glassRawSourceHookReady);
        ViewTreeObserver observer;
        GlassPanelDrawable glass;
        boolean closing;
        boolean released;

        PopupMaterialBinding(Object popup, PopupMaterialSession session) {
            this.popup = new WeakReference<>(popup);
            this.session = session;
        }

        boolean isCurrent() {
            Object owner = popup.get();
            return !released && session.isActive() && owner != null
                    && POPUP_MATERIAL_SESSIONS.get(owner) == this;
        }

        boolean hidesBackdrop() {
            return session.disableBackdrop();
        }

        void bindPanel(View view) {
            if (panel.get() != view) {
                detachListeners();
                panel = new WeakReference<>(view);
                view.addOnAttachStateChangeListener(this);
            }
            if (glass != null && observer == null) {
                observer = view.getViewTreeObserver();
                if (observer.isAlive()) observer.addOnPreDrawListener(this);
            }
        }

        void installGlass(View view) {
            if (glass == null) {
                glass = new GlassPanelDrawable(view, session, isDarkMenu(view.getContext()),
                        IPHONE_PANEL_RADIUS_DP);
            }
            bindPanel(view);
            Object owner = popup.get();
            Object nativeBlur = owner == null ? null : readFieldUnchecked(owner, "mPopBlurView");
            if (nativeBlur instanceof View && source.get() != nativeBlur && glassSourceHooksReady) {
                View previous = source.get();
                WeakReference<PopupMaterialBinding> previousOwner = BORROWED_BLUR_OWNERS.get(previous);
                if (previousOwner != null && previousOwner.get() == this) BORROWED_BLUR_OWNERS.remove(previous);
                View current = (View) nativeBlur;
                source = new WeakReference<>(current);
                BORROWED_BLUR_OWNERS.put(current, new WeakReference<>(this));
                refreshSource(current);
            }
            if (!glassSourceHooksReady) glass.unavailable("source_hooks_unavailable");
            else if (!(nativeBlur instanceof View)) glass.unavailable("missing_blur_view");
            else if (readBooleanField(nativeBlur, "mIsBlurUnavailable", false)) {
                glass.unavailable("native_blur_unavailable");
            }
            APPLIED_PANEL_BACKGROUNDS.put(view, glass);
            APPLIED_PANEL_COLOR_KEYS.remove(view);
            if (view.getBackground() != glass) view.setBackground(glass);
        }

        void completeRawSource(View nativeBlur) {
            if (!isCurrent()) {
                rawSource.fail("raw_session_expired");
                return;
            }
            Object wallpaper = readFieldUnchecked(nativeBlur, "mWallpaperDrawable");
            Object desktop = readFieldUnchecked(nativeBlur, "mDragLayerDrawable");
            Drawable wallpaperDrawable = wallpaper instanceof Drawable ? (Drawable) wallpaper : null;
            Drawable desktopDrawable = desktop instanceof Drawable ? (Drawable) desktop : null;
            long wallpaperBytes = GlassPanelDrawable.sourceBytes(wallpaperDrawable);
            long desktopBytes = GlassPanelDrawable.sourceBytes(desktopDrawable);
            if (rawSource.complete(wallpaperBytes > 0 && desktopBytes > 0, wallpaperBytes, desktopBytes)) {
                rawWallpaper = new WeakReference<>(wallpaperDrawable);
                rawDesktop = new WeakReference<>(desktopDrawable);
                HookDiagnostics.event("glass_source", "mode=native_raw;wallpaper="
                        + GlassPanelDrawable.sourceSize(wallpaperDrawable) + ";desktop="
                        + GlassPanelDrawable.sourceSize(desktopDrawable) + ";estimatedWallpaperBytes=" + wallpaperBytes
                        + ";estimatedDesktopBytes=" + desktopBytes + ";nativeCaptureRequests=1");
            } else {
                HookDiagnostics.event("glass_source", "mode=readable_fallback;reason=" + rawSource.reason());
            }
        }

        void refreshSource(View nativeBlur) {
            if (!isCurrent() || glass == null) return;
            Object wallpaper = readFieldUnchecked(nativeBlur, "mWallpaperDrawable");
            Object desktop = readFieldUnchecked(nativeBlur, "mDragLayerDrawable");
            if (rawSource.attempted()) {
                if (rawSource.ready() && (rawSourceOwner.get() != nativeBlur
                        || rawWallpaper.get() != wallpaper || rawDesktop.get() != desktop)) {
                    rawSource.fail("raw_source_changed");
                }
                if (!rawSource.ready()) {
                    glass.unavailable(rawSource.reason());
                    return;
                }
            }
            glass.setSources(nativeBlur, wallpaper instanceof Drawable ? (Drawable) wallpaper : null,
                    desktop instanceof Drawable ? (Drawable) desktop : null,
                    rawSource.ready(), rawSource.reason());
        }

        @Override public boolean onPreDraw() {
            if (!isCurrent()) { release(); return true; }
            if (glass != null) glass.syncGeometry();
            return true;
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (glass != null) {
                observer = view.getViewTreeObserver();
                // The floating observer may have merged; normalize to exactly one listener.
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(this);
                    observer.addOnPreDrawListener(this);
                }
            }
        }

        @Override public void onViewDetachedFromWindow(View view) {
            CleanupFailures failures = new CleanupFailures();
            Object owner = popup.get();
            if (owner != null) {
                closing = true;
                failures.run(() -> clearPopupMaterialState(owner, this));
            }
            else failures.run(this::release);
            failures.report("material.detach_cleanup");
        }

        private void detachListeners() {
            View view = panel.get();
            CleanupFailures failures = new CleanupFailures();
            try {
                failures.run(() -> {
                    if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
                    else if (view != null && view.getViewTreeObserver().isAlive()) {
                        view.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                });
                if (view != null) failures.run(() -> view.removeOnAttachStateChangeListener(this));
            } finally {
                observer = null;
            }
            failures.throwIfAny();
        }

        void release() {
            if (released) return;
            released = true;
            CleanupFailures failures = new CleanupFailures();
            try {
                failures.run(this::detachListeners);
                failures.run(() -> {
                    View nativeBlur = source.get();
                    WeakReference<PopupMaterialBinding> owner = BORROWED_BLUR_OWNERS.get(nativeBlur);
                    if (owner != null && owner.get() == this) BORROWED_BLUR_OWNERS.remove(nativeBlur);
                });
                failures.run(() -> {
                    View controlled = controlledBackdrop.get();
                    WeakReference<PopupMaterialBinding> controller = BACKDROP_CONTROLLERS.get(controlled);
                    if (controller != null && controller.get() == this) BACKDROP_CONTROLLERS.remove(controlled);
                });
                if (glass != null) failures.run(glass::release);
            } finally {
                glass = null;
                source.clear();
                rawSourceOwner.clear();
                rawWallpaper.clear();
                rawDesktop.clear();
                failures.run(rawSource::release);
                controlledBackdrop.clear();
                panel.clear();
                popup.clear();
                failures.run(session::release);
            }
            failures.throwIfAny();
        }
    }

    private static void makeStructuralContainersTransparent(ViewGroup outer, Context context) {
        int textId = context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE);
        int popupContainerId = context.getResources().getIdentifier(
                "popup_shortcut_container", "id", LAUNCHER_PACKAGE);
        int systemShortcutIconsId = context.getResources().getIdentifier(
                "system_shortcut_icons", "id", LAUNCHER_PACKAGE);
        View popupContainer = popupContainerId == 0 ? null : outer.findViewById(popupContainerId);
        clearStructuralAncestorPath(popupContainer, outer, textId);
        View systemShortcutIcons = systemShortcutIconsId == 0
                ? null : outer.findViewById(systemShortcutIconsId);
        clearStructuralContainerBackground(systemShortcutIcons, textId);
    }

    private static void clearStructuralAncestorPath(View start, View outer, int textId) {
        View current = start;
        while (current != null && current != outer) {
            clearStructuralContainerBackground(current, textId);
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
    }

    private static void clearStructuralContainerBackground(View view, int textId) {
        if (!(view instanceof ViewGroup) || isShortcutRow(view, textId)) {
            return;
        }
        // The target Launcher APK puts the opaque white layers on the popup container path and
        // system_shortcut_icons. Do not traverse arbitrary descendants: a future OEM layout may
        // place a real control there, whose own background must remain intact.
        ViewGroup group = (ViewGroup) view;
        Drawable background = group.getBackground();
        if (background != null
                && !(background instanceof ColorDrawable
                && ((ColorDrawable) background).getColor() == Color.TRANSPARENT)) {
            ORIGINAL_STRUCTURAL_BACKGROUNDS.putIfAbsent(group, background);
            group.setBackgroundColor(Color.TRANSPARENT);
        }
        if (!ORIGINAL_STRUCTURAL_ELEVATIONS.containsKey(group)) {
            ORIGINAL_STRUCTURAL_ELEVATIONS.put(group, group.getElevation());
        }
        if (Float.compare(group.getElevation(), 0f) != 0) {
            group.setElevation(0f);
        }
    }

    private static void armPopupMaterialGuard(Object popup) {
        Object value = readFieldUnchecked(popup, "mAllPopupShortcutContainer");
        if (!(value instanceof ViewGroup)) return;
        ViewGroup container = (ViewGroup) value;
        PopupMaterialGuard existing = MATERIAL_PRE_DRAW_GUARDS.get(container);
        if (existing != null) {
            existing.arm();
            return;
        }
        ViewTreeObserver observer = container.getViewTreeObserver();
        if (!observer.isAlive()) return;
        Context context = popupContext(popup);
        PopupMaterialBinding binding = materialSession(popup);
        if (binding.session.style() == MenuStyle.NATIVE) return;
        PopupMaterialGuard guard = new PopupMaterialGuard(
                container,
                observer,
                context,
                binding);
        MATERIAL_PRE_DRAW_GUARDS.put(container, guard);
        guard.attach();
    }

    private static void removePopupMaterialGuard(View container) {
        PopupMaterialGuard guard = MATERIAL_PRE_DRAW_GUARDS.remove(container);
        if (guard != null) guard.detach();
    }

    private static void reapplyPopupMaterialFrame(
            ViewGroup container, Context context, PopupMaterialBinding binding) {
        // A cleared state means the popup is closing or material mode was disabled while it was
        // visible. Do not rematerialize a container after that lifecycle boundary.
        if (!binding.isCurrent() || !ORIGINAL_CONTAINER_BACKGROUNDS.containsKey(container)) return;
        if (binding.session.style() == MenuStyle.GLASS && binding.glass != null) {
            if (container.getBackground() != binding.glass) container.setBackground(binding.glass);
        } else {
            applyTranslucentPanelBackground(container);
        }
        container.setClipToOutline(true);
        if (container.getOutlineProvider() != PANEL_OUTLINE) {
            container.setOutlineProvider(PANEL_OUTLINE);
        }
        container.setElevation(0f);
        makeStructuralContainersTransparent(container, context);
        makeShortcutRowsTransparent(container, context, binding.session.compact(), binding.session.comfort(),
                binding.session.style() == MenuStyle.GLASS);
    }

    /** A short opening-only guard for Oplus's deferred structural background restoration. */
    private static final class PopupMaterialGuard implements ViewTreeObserver.OnPreDrawListener,
            View.OnAttachStateChangeListener {
        private final WeakReference<ViewGroup> containerReference;
        private ViewTreeObserver observer;
        private Context context;
        private final PopupMaterialBinding binding;
        private long expiresAtMs;

        PopupMaterialGuard(
                ViewGroup container,
                ViewTreeObserver observer,
                Context context,
                PopupMaterialBinding binding) {
            this.containerReference = new WeakReference<>(container);
            this.observer = observer;
            this.context = context;
            this.binding = binding;
            arm();
        }

        void attach() {
            ViewGroup container = containerReference.get();
            if (container == null || context == null || observer == null || !observer.isAlive()) {
                detach();
                return;
            }
            observer.addOnPreDrawListener(this);
            container.addOnAttachStateChangeListener(this);
        }

        void arm() {
            expiresAtMs = SystemClock.uptimeMillis() + MATERIAL_GUARD_DURATION_MS;
        }

        void detach() {
            if (observer == null) return;
            ViewGroup container = containerReference.get();
            CleanupFailures failures = new CleanupFailures();
            try {
                failures.run(() -> {
                    if (observer.isAlive()) {
                        observer.removeOnPreDrawListener(this);
                    } else if (container != null) {
                        ViewTreeObserver current = container.getViewTreeObserver();
                        if (current.isAlive()) current.removeOnPreDrawListener(this);
                    }
                });
                if (container != null) {
                    failures.run(() -> container.removeOnAttachStateChangeListener(this));
                    if (MATERIAL_PRE_DRAW_GUARDS.get(container) == this) {
                        MATERIAL_PRE_DRAW_GUARDS.remove(container);
                    }
                }
            } finally {
                observer = null;
                context = null;
            }
            failures.throwIfAny();
        }

        @Override
        public void onViewAttachedToWindow(View view) {
            // A floating observer's listeners are merged into the window observer on attach.
            // Remember that owner even when detach happens before the first pre-draw.
            if (context != null) observer = view.getViewTreeObserver();
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            detach();
        }

        @Override
        public boolean onPreDraw() {
            ViewGroup container = containerReference.get();
            Context frameContext = context;
            if (!binding.isCurrent() || container == null || frameContext == null || !container.isAttachedToWindow()
                    || SystemClock.uptimeMillis() >= expiresAtMs) {
                detach();
                return true;
            }
            try {
                reapplyPopupMaterialFrame(container, frameContext, binding);
            } catch (Throwable error) {
                // A failed repair should leave the frame loop, rather than repeat its exception.
                try { detach(); }
                catch (Throwable cleanupFailure) {
                    if (cleanupFailure != error) error.addSuppressed(cleanupFailure);
                }
                Log.w(TAG, "Unable to guard popup material before draw", error);
            }
            return true;
        }
    }

    /**
     * Keeps the visible panel and the system blur lifecycle in one coherent state. Oplus
     * reconstructs the native white panel just before close animation creation, so this must
     * be called from both animation callbacks as well as the initial menu setup.
     */
    private static void stabilizePopupMaterial(Object popup) {
        PopupMaterialBinding binding = materialSession(popup);
        preparePopupBackdrop(popup);
        applyPanelBackground(popup, binding);
    }

    private static void preparePopupBackdrop(Object popup) {
        PopupMaterialBinding binding = materialSession(popup);
        boolean hide = binding.hidesBackdrop();
        Object nativeBlur = readFieldUnchecked(popup, "mPopBlurView");
        if (nativeBlur instanceof View) {
            View view = (View) nativeBlur;
            WeakReference<PopupMaterialBinding> previousRef = BACKDROP_CONTROLLERS.get(view);
            PopupMaterialBinding previous = previousRef == null ? null : previousRef.get();
            if (previous != null && previous != binding) {
                Float nativeTarget = ORIGINAL_BLUR_ALPHA.get(previous.popup.get());
                if (nativeTarget != null) {
                    if (hide) ORIGINAL_BLUR_ALPHA.putIfAbsent(popup, nativeTarget);
                    else view.setAlpha(nativeTarget);
                }
            }
            BACKDROP_CONTROLLERS.put(view, new WeakReference<>(binding));
            binding.controlledBackdrop = new WeakReference<>(view);
        }
        if (!hide) {
            restorePopupBackdrop(popup);
            return;
        }
        // The switch controls the native full-screen ColorOS layer. It is deliberately
        // disabled by default; the menu surface itself remains translucent above the
        // sharp launcher wallpaper.
        disablePopupBackdrop(popup);
    }

    private static void makeShortcutRowsTransparent(
            ViewGroup outer, Context context, boolean compact, boolean visualComfort, boolean glass) {
        int textId = context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE);
        View firstNativeRow = findFirstNativeRow(outer, context);
        int firstNativeTopInset = 0;
        if (compact && visualComfort) {
            firstNativeTopInset = compactNativeGroupOverlap(firstNativeRow);
        } else if (!compact && firstNativeRow != null
                && outer.findViewWithTag(ROW_TAG) != null) {
            firstNativeTopInset = normalSloganBoundaryReserve(firstNativeRow, context);
        }
        int folderIconId = context.getResources().getIdentifier("folder_icon", "id", LAUNCHER_PACKAGE);
        int folderIcon2Id = context.getResources().getIdentifier("folder_icon2", "id", LAUNCHER_PACKAGE);
        int folderIcon3Id = context.getResources().getIdentifier("folder_icon3", "id", LAUNCHER_PACKAGE);
        makeShortcutRowsTransparent(outer, textId, firstNativeRow, firstNativeTopInset, glass,
                folderIconId, folderIcon2Id, folderIcon3Id);
    }

    private static void makeShortcutRowsTransparent(
            View view, int textId, View firstNativeRow, int firstNativeTopInset, boolean glass,
            int folderIconId, int folderIcon2Id, int folderIcon3Id) {
        if (isShortcutRow(view, textId)) {
            if (ROW_TAG.equals(view.getTag())) applySloganColors(view, textId, glass);
            else {
                View label = view.findViewById(textId);
                if (label instanceof TextView) {
                    if (glass) applyNativeGlassText((TextView) label);
                    else restoreNativeGlassText((TextView) label);
                }
            }
            applyShortcutRowRipple(view, view == firstNativeRow ? firstNativeTopInset : 0);
            return;
        }
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        if (folderIconId != 0 || folderIcon2Id != 0 || folderIcon3Id != 0) {
            for (int index = 0; index < group.getChildCount(); index++) {
                int childId = group.getChildAt(index).getId();
                if ((folderIconId != 0 && childId == folderIconId)
                        || (folderIcon2Id != 0 && childId == folderIcon2Id)
                        || (folderIcon3Id != 0 && childId == folderIcon3Id)) {
                    return;
                }
            }
        }
        for (int index = 0; index < group.getChildCount(); index++) {
            makeShortcutRowsTransparent(group.getChildAt(index), textId,
                    firstNativeRow, firstNativeTopInset, glass, folderIconId, folderIcon2Id, folderIcon3Id);
        }
    }

    private static int compactNativeGroupOverlap(View firstNativeRow) {
        Object parent = firstNativeRow == null ? null : firstNativeRow.getParent();
        if (!(parent instanceof View)) {
            return 0;
        }
        ViewGroup.LayoutParams params = ((View) parent).getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) {
            return 0;
        }
        return Math.max(0, -((ViewGroup.MarginLayoutParams) params).topMargin);
    }

    private static void applyShortcutRowRipple(View row, int topInset) {
        // Keep the row's background fully transparent. ColorOS row selectors are opaque on some
        // firmware builds and repaint as long rectangles after popup measurement. Put the ripple
        // in the foreground instead, where it has no idle fill and cannot create a white block.
        if (!ORIGINAL_ROW_BACKGROUNDS.containsKey(row)) {
            ORIGINAL_ROW_BACKGROUNDS.put(row, row.getBackground());
        }
        if (!ORIGINAL_ROW_FOREGROUNDS.containsKey(row)) {
            ORIGINAL_ROW_FOREGROUNDS.put(row, row.getForeground());
        }
        row.setBackgroundColor(Color.TRANSPARENT);
        int boundedTopInset = Math.max(0, topInset);
        int color = menuRippleColor(row.getContext());
        Drawable ripple = APPLIED_ROW_FOREGROUNDS.get(row);
        Integer appliedTopInset = APPLIED_ROW_RIPPLE_TOP_INSETS.get(row);
        Integer appliedColor = APPLIED_ROW_RIPPLE_COLORS.get(row);
        if (ripple == null || appliedTopInset == null || appliedTopInset != boundedTopInset
                || appliedColor == null || appliedColor != color) {
            Drawable mask = new InsetDrawable(new ColorDrawable(Color.WHITE),
                    0, boundedTopInset, 0, 0);
            ripple = new RippleDrawable(
                    ColorStateList.valueOf(color),
                    null,
                    mask);
            APPLIED_ROW_FOREGROUNDS.put(row, ripple);
            APPLIED_ROW_RIPPLE_TOP_INSETS.put(row, boundedTopInset);
            APPLIED_ROW_RIPPLE_COLORS.put(row, color);
        }
        if (row.getForeground() != ripple) row.setForeground(ripple);
    }

    private static boolean isShortcutRow(View view, int textId) {
        return ROW_TAG.equals(view.getTag())
                || view.getClass().getSimpleName().contains("DeepShortcut")
                || isMenuRowRoot(view, textId);
    }

    private static void disablePopupBackdrop(Object popup) {
        Object blur = readFieldUnchecked(popup, "mPopBlurView");
        if (blur instanceof View) {
            // If native would have animated this new background in, its restoration target
            // is opaque; the current zero alpha is just its pre-animation starting value.
            float nativeTarget = readBooleanField(popup, "mAddPopupBlurView", true)
                    ? 1f : ((View) blur).getAlpha();
            ORIGINAL_BLUR_ALPHA.putIfAbsent(popup, nativeTarget);
            // Native createBlurAnim must still run: it owns blur-service state as well as
            // animation. Its visual values are constrained separately, never by changing
            // mAddPopupBlurView/mRemovePopupBlurView or prematurely calling finish().
            ((View) blur).setAlpha(0f);
        }
    }

    private static void restorePopupBackdrop(Object popup) {
        CleanupFailures failures = new CleanupFailures();
        Object blur = readFieldUnchecked(popup, "mPopBlurView");
        PopupMaterialBinding binding = POPUP_MATERIAL_SESSIONS.get(popup);
        Float alpha = ORIGINAL_BLUR_ALPHA.get(popup);
        if (blur instanceof View && alpha != null && binding != null
                && binding.controlledBackdrop.get() == blur) {
            WeakReference<PopupMaterialBinding> controllerRef = BACKDROP_CONTROLLERS.get((View) blur);
            PopupMaterialBinding controller = controllerRef == null ? null : controllerRef.get();
            if (controller == null || controller.popup.get() == popup) {
                // During drag the popup can stay attached after its close animator ends.
                // Restoring the opening alpha here would resurrect a full-screen snapshot
                // over the live workspace. Native finish() retains removal/callback ownership.
                failures.run(() -> ((View) blur).setAlpha(binding.closing ? 0f : alpha));
            }
        }
        failures.throwIfAny();
    }

    /** Applies compact geometry to every popup, including menus without a LauSo row. */
    private static void applyCompactGeometry(Object popup, Context context) {
        Object value = readFieldUnchecked(popup, "mAllPopupShortcutContainer");
        if (!(value instanceof ViewGroup)) return;
        ViewGroup container = (ViewGroup) value;
        int width = dp(context, IPHONE_MENU_WIDTH_DP);
        // The first interactive row must always own the rounded top edge. A slogan does so
        // when configured; otherwise the first native system row does. Leaving a container
        // inset in the latter case visibly cuts off its pressed feedback.
        int outerInset = dp(context, IPHONE_OUTER_VERTICAL_INSET_DP);
        // The last native row absorbs the lower optical inset so its pressed feedback can
        // reach the panel edge. Keep the total panel height unchanged.
        container.setPadding(container.getPaddingLeft(), 0,
                container.getPaddingRight(), 0);
        setWidth(container, width);
        resizePopupTree(container, context, width, true);
        extendLastCompactNativeRow(container, context, outerInset);
        hideCompactDividers(context, container);
    }

    /**
     * The only geometry owner for a menu opening. This is called before Oplus takes the
     * measurement used for positioning and animation pivots, so no animation-frame repair
     * is required afterwards.
     */
    private static void finalizeSloganGeometryBeforeOrient(Object popup) {
        Context context = popupContext(popup);
        PopupMaterialSession session = materialSession(popup).session;
        boolean compact = session.compact();
        boolean visualComfort = session.comfort();
        ViewGroup shortcuts = (ViewGroup) readFieldUnchecked(popup, "mPopupShortcutContainer");
        View nativeBeforeMode = shortcuts == null ? null : findFirstNativeRow(shortcuts, context);
        restoreNormalNativeTopMargin(nativeBeforeMode);
        restoreCompactNativeGroupTopMargin(nativeBeforeMode);
        if (!compact) {
            Object allContainer = readFieldUnchecked(popup, "mAllPopupShortcutContainer");
            if (allContainer instanceof View) restoreCompactHiddenViews((View) allContainer);
            restoreLastCompactNativeRow(allContainer, context);
        }
        // This is intentionally before the slogan lookup. Compact is a popup-wide
        // preference, so folder and unconfigured-app menus cannot depend on ROW_TAG.
        if (compact) {
            applyCompactGeometry(popup, context);
        }
        if (shortcuts == null) {
            return;
        }
        View sloganRow = shortcuts.findViewWithTag(ROW_TAG);
        if (!(sloganRow instanceof ViewGroup)) {
            return;
        }
        // Oplus reverses this container before orienting menus above their icon.
        // Keep the slogan first after that native reorder without changing the
        // relative order of the native shortcut groups or their layout parameters.
        if (sloganRow.getParent() == shortcuts && shortcuts.indexOfChild(sloganRow) > 0) {
            ViewGroup.LayoutParams params = sloganRow.getLayoutParams();
            shortcuts.removeView(sloganRow);
            shortcuts.addView(sloganRow, 0, params);
        }
        TextView sloganText = sloganRow.findViewById(context.getResources().getIdentifier(
                "bubble_text", "id", LAUNCHER_PACKAGE));
        if (sloganText == null) {
            return;
        }
        View nativeRow = findFirstNativeRow(shortcuts, context);
        TextView nativeText = nativeRow == null ? null : findRowText(nativeRow, context);
        int width = resolveSloganTextWidth(sloganRow, sloganText, shortcuts, context, compact);
        int startPadding = compact ? dp(context, IPHONE_TEXT_START_DP)
                : nativeText == null ? launcherDimension(context,
                        "color_deep_shortcuts_text_padding_start", sloganText.getPaddingStart())
                : nativeText.getPaddingStart();
        int endPadding = compact ? dp(context, IPHONE_TEXT_END_DP)
                : nativeText == null ? launcherDimension(context,
                        "color_popup_padding_end", sloganText.getPaddingEnd())
                : nativeText.getPaddingEnd();
        int compactPanelTopInset = compact
                ? dp(context, IPHONE_OUTER_VERTICAL_INSET_DP) : 0;
        int compactTextTopPadding = dp(context, IPHONE_SLOGAN_TOP_PADDING_DP);
        int topPadding = compact ? compactTextTopPadding + compactPanelTopInset
                : dp(context, NORMAL_SLOGAN_TOP_PADDING_DP);
        // Always measure the compact row with its full, uncompressed padding. Comfort is
        // applied only after the complete text block and its real last line are known.
        int bottomPadding = compact
                ? dp(context, IPHONE_SLOGAN_BOTTOM_PADDING_DP)
                : dp(context, NORMAL_SLOGAN_BOTTOM_PADDING_DP);

        ViewGroup.LayoutParams textParams = sloganText.getLayoutParams();
        if (textParams != null) {
            textParams.width = width;
            textParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (textParams instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) textParams;
                margins.topMargin = 0;
                margins.bottomMargin = 0;
            }
            if (textParams instanceof FrameLayout.LayoutParams) {
                ((FrameLayout.LayoutParams) textParams).gravity =
                        Gravity.START | Gravity.CENTER_VERTICAL;
            }
            sloganText.setLayoutParams(textParams);
        }
        sloganText.setMinHeight(0);
        sloganText.setMinimumHeight(0);
        if (compact && nativeText != null) {
            // Match the Launcher row's font-metric treatment before comparing line
            // heights. Otherwise includeFontPadding differences skew both gaps.
            sloganText.setIncludeFontPadding(nativeText.getIncludeFontPadding());
        }
        sloganText.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        sloganText.setTranslationY(0f);
        sloganText.setPaddingRelative(startPadding, topPadding, endPadding, bottomPadding);
        sloganText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));

        android.text.Layout layout = sloganText.getLayout();
        int layoutHeight = layout == null ? Math.max(0,
                sloganText.getMeasuredHeight() - topPadding - bottomPadding) : layout.getHeight();
        int minimumHeight = compact ? dp(context, IPHONE_SINGLE_ROW_DP)
                : launcherDimension(context, "deep_shortcut_icon_text_item_height", dp(context, 49));
        int targetHeight = Math.max(minimumHeight, layoutHeight + topPadding + bottomPadding);
        if (compact && nativeText != null && nativeRow != null) {
            int nativeRowHeight = dp(context, IPHONE_SINGLE_ROW_DP);
            nativeText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(nativeRowHeight, View.MeasureSpec.EXACTLY));
            android.text.Layout nativeLayout = nativeText.getLayout();
            int nativeLayoutHeight = nativeLayout == null
                    ? Math.max(0, nativeText.getMeasuredHeight()
                    - nativeText.getPaddingTop() - nativeText.getPaddingBottom())
                    : nativeLayout.getHeight();
            int nativeOpticalInset = Math.max(0, (nativeRowHeight - nativeLayoutHeight) / 2);
            // The compact panel's former top padding now belongs to the slogan row. Keep
            // the same total height and text coordinates while letting this row's ripple
            // start at the panel edge.
            int baseHeight = Math.max(nativeRowHeight,
                    Math.max(layoutHeight + 2 * nativeOpticalInset,
                            layoutHeight + compactTextTopPadding + bottomPadding))
                    + compactPanelTopInset;
            targetHeight = baseHeight;
            int sloganContentTop = topPadding + Math.max(0,
                    (baseHeight - topPadding - bottomPadding - layoutHeight) / 2);
            int nativeContentTop = nativeText.getPaddingTop() + Math.max(0,
                    (nativeRowHeight - nativeText.getPaddingTop() - nativeText.getPaddingBottom()
                            - nativeLayoutHeight) / 2);

            if (visualComfort) {
                // The user-facing value is the actual text-to-text gap: slogan last line
                // to the first native item line. Layout line boxes include font-leading
                // that is never drawn, so use each line's styled ink bounds and baseline
                // for the target while retaining lineBottom as the no-clipping boundary.
                int sloganLastInkBottom = lineInkBottom(sloganText, layout,
                        layout.getLineCount() - 1);
                int nativeFirstInkTop = lineInkTop(nativeText, nativeLayout, 0);
                // Text bounds exclude the partially covered raster edge that remains visible
                // on screen. Keep a density-scaled allowance in the baseline so the 65% target
                // applies to the user-visible gap rather than only to vector bounds.
                int rasterEdgeAllowance = Math.max(1, Math.round(
                        context.getResources().getDisplayMetrics().density
                                * VISUAL_COMFORT_RASTER_EDGE_ALLOWANCE_DP));
                int originalTextGap = Math.max(0, baseHeight + nativeContentTop
                        + nativeFirstInkTop - sloganContentTop - sloganLastInkBottom
                        + rasterEdgeAllowance);
                int targetTextGap = Math.round(originalTextGap * VISUAL_COMFORT_GAP_SCALE);
                int requestedCut = Math.max(0, originalTextGap - targetTextGap);
                // Visual comfort is strictly lower-gap compression: keep the slogan text
                // and marker fixed, remove only the row's available bottom optical space,
                // and keep the first native row directly below without any view overlap.
                sloganText.setGravity(Gravity.START | Gravity.TOP);
                sloganText.setPaddingRelative(startPadding, sloganContentTop, endPadding, 0);
                targetHeight = baseHeight - requestedCut;
                setCompactNativeGroupTopMargin(nativeRow, 0);

                // The row height is now fixed. Re-measure with EXACTLY and reject the
                // candidate if Android's final Layout would cross the parent clip edge.
                sloganText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY));
                android.text.Layout checkedLayout = sloganText.getLayout();
                int checkedBottom = sloganContentTop;
                if (checkedLayout != null && checkedLayout.getLineCount() > 0) {
                    checkedBottom += checkedLayout.getLineBottom(checkedLayout.getLineCount() - 1);
                } else {
                    checkedBottom += layoutHeight;
                }
                if (checkedBottom > targetHeight) {
                    // Keep the text fixed. If a rare tall label exhausts the lower space,
                    // release only the unsafe portion of the requested lower-gap cut.
                    targetHeight = checkedBottom;
                    setCompactNativeGroupTopMargin(nativeRow, 0);
                    sloganText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY));
                }
            } else {
                setCompactNativeGroupTopMargin(nativeRow, 0);
            }
        }

        int normalBoundaryReserve = 0;
        boolean normalBoundaryAssigned = false;
        if (!compact && nativeRow != null) {
            normalBoundaryReserve = normalSloganBoundaryReserve(nativeRow, context);
            normalBoundaryAssigned = offsetFirstNormalNativeRow(nativeRow, normalBoundaryReserve);
        }

        if (textParams != null) {
            textParams.height = targetHeight;
            sloganText.setLayoutParams(textParams);
        }
        ViewGroup.LayoutParams rowParams = sloganRow.getLayoutParams();
        if (rowParams != null) {
            rowParams.height = targetHeight + (normalBoundaryAssigned ? normalBoundaryReserve : 0);
            clearVerticalMargins(rowParams);
            sloganRow.setLayoutParams(rowParams);
        }
        sloganRow.setMinimumHeight(targetHeight
                + (normalBoundaryAssigned ? normalBoundaryReserve : 0));
        if (!compact && nativeRow != null) {
            alignSloganRowWithNativeRow(sloganRow, nativeRow, context);
        }
        // Resolve the final line layout before deriving the marker's optical center.
        // This also makes normal and compact menus use the same post-measure evidence.
        sloganText.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(targetHeight, View.MeasureSpec.EXACTLY));
        centerSloganIcon(sloganRow, nativeRow, sloganText, context, compact, targetHeight);
        if (normalBoundaryAssigned) {
            // FrameLayout re-centers its children in the seven-pixel extension. Undo that
            // integer centering shift so the text and marker retain their pre-fix positions.
            int contentOffset = normalBoundaryReserve / 2;
            sloganText.setTranslationY(-contentOffset);
            View sloganIcon = sloganRow.findViewById(context.getResources().getIdentifier(
                    "icon", "id", LAUNCHER_PACKAGE));
            if (sloganIcon != null) {
                sloganIcon.setTranslationY(sloganIcon.getTranslationY() - contentOffset);
            }
        }
        recordSloganGeometry(popup, "before_orient");
    }

    private static void recordSloganGeometry(Object popup, String stage) {
        ModuleConfig snapshot = materialSession(popup).session.config;
        if (!snapshot.isDiagnosticsEnabled()) return;
        Context context = popupContext(popup);
        Object container = readFieldUnchecked(popup, "mPopupShortcutContainer");
        if (!(container instanceof ViewGroup)) return;
        ViewGroup shortcuts = (ViewGroup) container;
        View row = shortcuts.findViewWithTag(ROW_TAG);
        if (row == null || row.getParent() != shortcuts) return;
        ViewGroup.LayoutParams params = row.getLayoutParams();
        HookDiagnostics.event("menu_geometry", "stage=" + stage
                + " revision=" + snapshot.getRevision()
                + " compact=" + snapshot.getAppearance().isCompact()
                + " index=" + shortcuts.indexOfChild(row)
                + " child_count=" + shortcuts.getChildCount()
                + " height=" + row.getHeight()
                + " measured_height=" + row.getMeasuredHeight()
                + " layout_height=" + (params == null ? -1 : params.height)
                + " top=" + row.getTop()
                + " density=" + context.getResources().getDisplayMetrics().density);
    }

    /** Moves every native menu row together only for the overflow beyond the slogan's safe gap. */
    private static void setCompactNativeGroupTopMargin(View nativeRow, int topMargin) {
        Object parent = nativeRow == null ? null : nativeRow.getParent();
        if (!(parent instanceof View)) {
            return;
        }
        View nativeGroup = (View) parent;
        ViewGroup.LayoutParams params = nativeGroup.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        if (!COMPACT_NATIVE_GROUP_TOP_MARGINS.containsKey(nativeGroup)) {
            COMPACT_NATIVE_GROUP_TOP_MARGINS.put(nativeGroup, margins.topMargin);
        }
        if (margins.topMargin == topMargin) {
            return;
        }
        margins.topMargin = topMargin;
        nativeGroup.setLayoutParams(margins);
    }

    private static void restoreCompactNativeGroupTopMargin(View nativeRow) {
        Object parent = nativeRow == null ? null : nativeRow.getParent();
        if (!(parent instanceof View)) return;
        ViewGroup.LayoutParams params = ((View) parent).getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        Integer original = COMPACT_NATIVE_GROUP_TOP_MARGINS.get((View) parent);
        if (original == null) return;
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        margins.topMargin = original;
        ((View) parent).setLayoutParams(margins);
    }

    /** Lets the final native row own the compact panel's bottom optical inset. */
    private static void extendLastCompactNativeRow(View container, Context context, int extra) {
        if (!(container instanceof ViewGroup) || extra <= 0) return;
        View last = findLastNativeRow(container, context);
        if (last == null) return;
        ViewGroup.LayoutParams params = last.getLayoutParams();
        if (params == null || params.height <= 0) return;
        Integer originalHeight = COMPACT_NATIVE_ORIGINAL_HEIGHTS.get(last);
        if (originalHeight == null) {
            originalHeight = params.height;
            COMPACT_NATIVE_ORIGINAL_HEIGHTS.put(last, originalHeight);
        }
        int targetHeight = originalHeight + extra;
        if (params.height != targetHeight) {
            params.height = targetHeight;
            last.setLayoutParams(params);
        }
        // Keep the existing icon column's screen center while the row absorbs the bottom area.
        View icon = findRowIcon(last, context);
        if (icon != null) {
            Float originalTranslation = COMPACT_NATIVE_ORIGINAL_ICON_TRANSLATIONS.get(icon);
            if (originalTranslation == null) {
                originalTranslation = icon.getTranslationY();
                COMPACT_NATIVE_ORIGINAL_ICON_TRANSLATIONS.put(icon, originalTranslation);
            }
            float targetTranslation = originalTranslation - extra / 2f;
            if (Float.compare(icon.getTranslationY(), targetTranslation) != 0) {
                icon.setTranslationY(targetTranslation);
            }
        }
    }

    private static void restoreLastCompactNativeRow(Object container, Context context) {
        if (!(container instanceof View)) return;
        View last = findLastNativeRow((View) container, context);
        if (last == null) return;
        Integer originalHeight = COMPACT_NATIVE_ORIGINAL_HEIGHTS.get(last);
        if (originalHeight != null) {
            ViewGroup.LayoutParams params = last.getLayoutParams();
            if (params != null && params.height != originalHeight) {
                params.height = originalHeight;
                last.setLayoutParams(params);
            }
        }
        View icon = findRowIcon(last, context);
        if (icon != null) {
            Float originalTranslation = COMPACT_NATIVE_ORIGINAL_ICON_TRANSLATIONS.get(icon);
            if (originalTranslation != null) icon.setTranslationY(originalTranslation);
        }
    }

    private static View findLastNativeRow(View view, Context context) {
        return findNativeRow(view, context.getResources().getIdentifier(
                "bubble_text", "id", LAUNCHER_PACKAGE), true);
    }

    /** Returns the top of the visible glyphs relative to a Layout, not its line box. */
    private static int lineInkTop(TextView view, android.text.Layout layout, int line) {
        return layout.getLineBaseline(line) + lineInkBounds(view, layout, line).top;
    }

    /** Returns the bottom of the visible glyphs relative to a Layout, not its line box. */
    private static int lineInkBottom(TextView view, android.text.Layout layout, int line) {
        return layout.getLineBaseline(line) + lineInkBounds(view, layout, line).bottom;
    }

    /**
     * Applies the same MetricAffectingSpan sequence used by the final Layout before measuring
     * the line. This keeps subtitle scaling, CJK glyphs, emoji and bidi text on the optical
     * path without a screen capture or Canvas scan in the Launcher process.
     */
    static Rect lineInkBounds(TextView view, android.text.Layout layout, int line) {
        CharSequence value = view.getText();
        int start = layout.getLineStart(line);
        int end = layout.getLineVisibleEnd(line);
        Rect result = new Rect();
        boolean hasInk = false;
        String plain = value == null ? "" : value.toString();
        if (start < end && end <= plain.length()) {
            if (value instanceof Spanned) {
                Spanned styled = (Spanned) value;
                for (int runStart = start; runStart < end;) {
                    int runEnd = styled.nextSpanTransition(runStart, end,
                            MetricAffectingSpan.class);
                    if (runEnd <= runStart) {
                        runEnd = Math.min(end, runStart + 1);
                    }
                    TextPaint paint = new TextPaint(view.getPaint());
                    MetricAffectingSpan[] spans = styled.getSpans(runStart,
                            Math.min(runStart + 1, end), MetricAffectingSpan.class);
                    for (MetricAffectingSpan span : spans) {
                        if (styled.getSpanStart(span) <= runStart
                                && styled.getSpanEnd(span) > runStart) {
                            span.updateMeasureState(paint);
                        }
                    }
                    hasInk |= unionTextBounds(result, paint, plain, runStart, runEnd, hasInk);
                    runStart = runEnd;
                }
            } else {
                hasInk = unionTextBounds(result, view.getPaint(), plain, start, end, false);
            }
        }
        if (!hasInk) {
            android.graphics.Paint.FontMetricsInt metrics = view.getPaint().getFontMetricsInt();
            result.set(0, metrics.ascent, 0, metrics.descent);
        }
        return result;
    }

    private static boolean unionTextBounds(
            Rect result, TextPaint paint, String text, int start, int end, boolean hasInk) {
        if (start >= end || text.substring(start, end).trim().isEmpty()) {
            return hasInk;
        }
        Rect bounds = new Rect();
        paint.getTextBounds(text, start, end, bounds);
        if (bounds.isEmpty()) {
            return hasInk;
        }
        if (hasInk) {
            result.union(bounds);
        } else {
            result.set(bounds);
        }
        return true;
    }

    private static int resolveSloganTextWidth(
            View row, TextView text, ViewGroup shortcuts, Context context, boolean compact) {
        if (compact) {
            return dp(context, IPHONE_MENU_WIDTH_DP);
        }
        ViewGroup.LayoutParams textParams = text.getLayoutParams();
        if (textParams != null && textParams.width > 0) {
            return textParams.width;
        }
        ViewGroup.LayoutParams rowParams = row.getLayoutParams();
        if (rowParams != null && rowParams.width > 0) {
            return rowParams.width;
        }
        if (shortcuts.getWidth() > 0) {
            return shortcuts.getWidth();
        }
        return launcherDimension(context, "deep_shortcut_icon_text_width", dp(context, 232));
    }

    private static int launcherDimension(Context context, String name, int fallback) {
        int resourceId = context.getResources().getIdentifier(name, "dimen", LAUNCHER_PACKAGE);
        return resourceId == 0 ? fallback : context.getResources().getDimensionPixelSize(resourceId);
    }

    private static void centerSloganIcon(
            View row, View nativeRow, TextView sloganText, Context context,
            boolean compact, int rowHeight) {
        View icon = row.findViewById(context.getResources().getIdentifier(
                "icon", "id", LAUNCHER_PACKAGE));
        if (icon != null && icon.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams iconParams = (FrameLayout.LayoutParams) icon.getLayoutParams();
            View nativeIcon = nativeRow == null ? null : findRowIcon(nativeRow, context);
            if (compact && nativeIcon != null
                    && nativeIcon.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams source =
                        (FrameLayout.LayoutParams) nativeIcon.getLayoutParams();
                iconParams.width = source.width;
                iconParams.height = source.height;
                iconParams.gravity = source.gravity;
                iconParams.setMarginStart(source.getMarginStart());
                iconParams.setMarginEnd(source.getMarginEnd());
                iconParams.leftMargin = source.leftMargin;
                iconParams.rightMargin = source.rightMargin;
            } else {
                iconParams.width = dp(context, IPHONE_SYSTEM_ICON_DP);
                iconParams.height = dp(context, IPHONE_SYSTEM_ICON_DP);
            }
            iconParams.topMargin = 0;
            iconParams.bottomMargin = 0;
            icon.setLayoutParams(iconParams);
            icon.setBackground(smallCircle(context, menuPrimaryColor(context), SLOGAN_MARKER_INSET_DP));
            // The marker remains in the same x slot as the native icon. Its y position
            // follows the measured text block, rather than the full row, so a large title
            // plus a smaller subtitle looks centered in both compact and regular menus.
            icon.setTranslationY(sloganTextCenterOffset(sloganText, rowHeight));
        }
    }

    /** Returns the offset from the row center to the final text Layout's optical block center. */
    private static float sloganTextCenterOffset(TextView text, int rowHeight) {
        android.text.Layout layout = text.getLayout();
        if (layout == null || layout.getLineCount() == 0 || rowHeight <= 0) {
            return 0f;
        }
        int layoutHeight = layout.getHeight();
        int contentTop = text.getPaddingTop();
        int verticalGravity = text.getGravity() & Gravity.VERTICAL_GRAVITY_MASK;
        if (verticalGravity == Gravity.CENTER_VERTICAL) {
            int contentHeight = Math.max(0, rowHeight - text.getPaddingTop()
                    - text.getPaddingBottom());
            contentTop += Math.max(0, (contentHeight - layoutHeight) / 2);
        } else if (verticalGravity == Gravity.BOTTOM) {
            contentTop = Math.max(text.getPaddingTop(), rowHeight - text.getPaddingBottom()
                    - layoutHeight);
        }
        return contentTop + layoutHeight / 2f - rowHeight / 2f;
    }

    /** Restores the stock ColorOS separator on every real system row in a regular menu. */
    private static void restoreNormalNativeDividersBeforeOpenAnimation(Object popup) {
        Context context = popupContext(popup);
        if (materialSession(popup).session.compact()) {
            return;
        }
        Object value = readFieldUnchecked(popup, "mPopupShortcutContainer");
        if (!(value instanceof ViewGroup)) {
            return;
        }
        ViewGroup shortcuts = (ViewGroup) value;
        if (shortcuts.findViewWithTag(ROW_TAG) != null) {
            restoreNormalNativeDividers(shortcuts, context);
        } else {
            // This is the native first item, not a slogan boundary. Keep its own divider
            // suppressed so neither a line nor its press-mask reserve remains above it.
            suppressNormalFirstNativeDivider(shortcuts, context);
        }
    }

    /** Restores the stock ColorOS separator on every real system row in a regular menu. */
    private static void restoreNormalNativeDividers(ViewGroup shortcuts, Context context) {
        int textId = context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE);
        restoreNormalNativeDividerVisibility(shortcuts, textId);
        View firstNativeRow = findFirstNativeRow(shortcuts, context);
        if (firstNativeRow != null) {
            ensureNormalBoundaryDivider(firstNativeRow, shortcuts, context);
        }
    }

    private static void suppressNormalFirstNativeDivider(ViewGroup shortcuts, Context context) {
        View firstNativeRow = findFirstNativeRow(shortcuts, context);
        if (firstNativeRow == null) {
            return;
        }
        setDividerVisible(firstNativeRow, false);
        int dividerId = context.getResources().getIdentifier("divider", "id", LAUNCHER_PACKAGE);
        View divider = dividerId == 0 ? null : firstNativeRow.findViewById(dividerId);
        if (divider != null) {
            divider.setVisibility(View.GONE);
            divider.setAlpha(0f);
        }
    }

    private static void restoreNormalNativeDividerVisibility(View view, int textId) {
        if (!ROW_TAG.equals(view.getTag()) && isMenuRowRoot(view, textId)) {
            // The first system row normally suppresses its own top divider because it is
            // the first item. After the LauSo row is inserted, that edge becomes the
            // slogan/system boundary and must use the launcher-provided divider.
            setDividerVisible(view, true);
            return;
        }
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            restoreNormalNativeDividerVisibility(group.getChildAt(index), textId);
        }
    }

    /**
     * The first native row owns the same ColorOS divider child as later rows, but starts
     * hidden because it was originally the top item. Reveal that exact child after the
     * LauSo row is inserted; only use the launcher layout as a version-tolerant fallback.
     */
    private static void ensureNormalBoundaryDivider(
            View nativeRow, ViewGroup shortcuts, Context context) {
        if (!(nativeRow instanceof ViewGroup)) {
            return;
        }
        int dividerId = context.getResources().getIdentifier("divider", "id", LAUNCHER_PACKAGE);
        if (dividerId == 0) {
            return;
        }
        View existing = nativeRow.findViewById(dividerId);
        View template = findNormalDividerTemplate(shortcuts, dividerId, nativeRow);
        if (existing != null) {
            copyNormalDividerLayout(template, existing);
            existing.setVisibility(View.VISIBLE);
            existing.setAlpha(1f);
            alignNormalBoundaryWithRipple(nativeRow, existing);
            return;
        }
        if (template == null || !(template.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
            return;
        }
        int layoutId = context.getResources().getIdentifier(
                "system_app_shortcut_divide_line", "layout", LAUNCHER_PACKAGE);
        if (layoutId == 0) {
            return;
        }
        FrameLayout.LayoutParams source = (FrameLayout.LayoutParams) template.getLayoutParams();
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                source.width, source.height, source.gravity);
        params.setMargins(source.leftMargin, source.topMargin,
                source.rightMargin, source.bottomMargin);
        params.setMarginStart(source.getMarginStart());
        params.setMarginEnd(source.getMarginEnd());

        View divider = LayoutInflater.from(context).inflate(
                layoutId, (ViewGroup) nativeRow, false);
        divider.setId(dividerId);
        divider.setLayoutParams(params);
        divider.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ((ViewGroup) nativeRow).addView(divider, 0);
        alignNormalBoundaryWithRipple(nativeRow, divider);
    }

    /**
     * ColorOS gives the first system row a top padding that later rows do not have. Its
     * divider must still mark the actual boundary shared by the slogan and pressed row.
     */
    private static void alignNormalBoundaryWithRipple(View nativeRow, View divider) {
        int dividerTop = normalDividerTop(nativeRow, divider);
        // Material setup ran before ColorOS restored this special divider. Reapply the
        // bounded row ripple now that the line marks the actual visible top boundary.
        applyShortcutRowRipple(nativeRow, Math.max(0, dividerTop));
    }

    private static int normalDividerTop(View nativeRow, View divider) {
        int dividerTop = divider.getTop();
        if (dividerTop > 0) {
            return dividerTop;
        }
        int topMargin = 0;
        ViewGroup.LayoutParams params = divider.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            topMargin = ((ViewGroup.MarginLayoutParams) params).topMargin;
        }
        return Math.max(nativeRow.getPaddingTop(), topMargin);
    }

    /** Returns the first native row's invisible area above the divider. */
    private static int normalSloganBoundaryReserve(View nativeRow, Context context) {
        int dividerId = context.getResources().getIdentifier("divider", "id", LAUNCHER_PACKAGE);
        View divider = dividerId == 0 ? null : nativeRow.findViewById(dividerId);
        return divider == null ? Math.max(0, nativeRow.getPaddingTop())
                : normalDividerTop(nativeRow, divider);
    }

    /**
     * Assign the divider reserve to the slogan's real bounds and offset the first native row
     * by the same amount. This preserves every on-screen static coordinate while making the
     * built-in, bounded slogan ripple end immediately before the native divider.
     */
    private static boolean offsetFirstNormalNativeRow(View nativeRow, int reserve) {
        ViewGroup.LayoutParams params = nativeRow.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams) || reserve <= 0) {
            return false;
        }
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        Integer originalMargin = NORMAL_NATIVE_TOP_MARGINS.get(nativeRow);
        if (originalMargin == null) {
            originalMargin = margins.topMargin;
            NORMAL_NATIVE_TOP_MARGINS.put(nativeRow, originalMargin);
        }
        margins.topMargin = originalMargin - reserve;
        nativeRow.setLayoutParams(margins);
        return true;
    }

    private static void restoreNormalNativeTopMargin(View nativeRow) {
        if (nativeRow == null) return;
        Integer originalMargin = NORMAL_NATIVE_TOP_MARGINS.get(nativeRow);
        if (originalMargin == null) return;
        ViewGroup.LayoutParams params = nativeRow.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
        margins.topMargin = originalMargin;
        nativeRow.setLayoutParams(margins);
    }

    private static View findNormalDividerTemplate(View view, int dividerId, View skippedRow) {
        if (view == skippedRow) {
            return null;
        }
        if (view.getId() == dividerId
                && view.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            return view;
        }
        if (!(view instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            View template = findNormalDividerTemplate(
                    group.getChildAt(index), dividerId, skippedRow);
            if (template != null) {
                return template;
            }
        }
        return null;
    }

    private static void copyNormalDividerLayout(View source, View target) {
        if (source == null || !(source.getLayoutParams() instanceof FrameLayout.LayoutParams)
                || !(target.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
            return;
        }
        FrameLayout.LayoutParams sourceParams = (FrameLayout.LayoutParams) source.getLayoutParams();
        FrameLayout.LayoutParams targetParams = (FrameLayout.LayoutParams) target.getLayoutParams();
        targetParams.width = sourceParams.width;
        targetParams.height = sourceParams.height;
        targetParams.gravity = sourceParams.gravity;
        targetParams.setMargins(sourceParams.leftMargin, sourceParams.topMargin,
                sourceParams.rightMargin, sourceParams.bottomMargin);
        targetParams.setMarginStart(sourceParams.getMarginStart());
        targetParams.setMarginEnd(sourceParams.getMarginEnd());
        target.setLayoutParams(targetParams);
    }

    private static void resizePopupTree(View view, Context context, int width, boolean root) {
        int textId = context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE);
        if (isMenuRowRoot(view, textId)) {
            applyCompactRowGeometry((ViewGroup) view, context, width);
            return;
        }
        if (isFolderIconRowRoot(view, context)) {
            applyCompactFolderIconRow((ViewGroup) view, context, width);
            return;
        }
        if (!root) {
            clearVerticalMargins(view.getLayoutParams());
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                group.setPadding(group.getPaddingLeft(), 0,
                        group.getPaddingRight(), 0);
            }
        }
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params != null && (params.width == ViewGroup.LayoutParams.MATCH_PARENT
                || params.width == launcherDimension(context, "deep_shortcut_icon_text_width",
                dp(context, 232)))) {
            params.width = width;
            view.setLayoutParams(params);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                resizePopupTree(group.getChildAt(index), context, width, false);
            }
        }
    }

    /** Normalizes a real Launcher row rather than guessing its Oplus implementation class. */
    private static void applyCompactRowGeometry(ViewGroup row, Context context, int width) {
        int rowHeight = dp(context, IPHONE_SINGLE_ROW_DP);
        ViewGroup.LayoutParams rowParams = row.getLayoutParams();
        if (rowParams == null) rowParams = new ViewGroup.LayoutParams(width, rowHeight);
        rowParams.width = width;
        rowParams.height = rowHeight;
        clearMargins(rowParams);
        row.setLayoutParams(rowParams);
        row.setMinimumHeight(rowHeight);

        TextView text = findRowText(row, context);
        if (text != null) {
            text.setTranslationY(-dp(context, IPHONE_NATIVE_TEXT_OPTICAL_RAISE_DP));
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, IPHONE_TEXT_SP);
            text.setMinHeight(rowHeight);
            text.setMinimumHeight(rowHeight);
            text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            text.setPaddingRelative(dp(context, IPHONE_TEXT_START_DP),
                    dp(context, IPHONE_NATIVE_VERTICAL_PADDING_DP),
                    dp(context, IPHONE_TEXT_END_DP), dp(context, IPHONE_NATIVE_VERTICAL_PADDING_DP));
            ViewGroup.LayoutParams textParams = text.getLayoutParams();
            if (textParams != null) {
                textParams.width = width;
                if (!ROW_TAG.equals(row.getTag())) {
                    textParams.height = rowHeight;
                }
                if (textParams instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) textParams;
                    margins.topMargin = 0;
                    margins.bottomMargin = 0;
                }
                if (textParams instanceof FrameLayout.LayoutParams) {
                    ((FrameLayout.LayoutParams) textParams).gravity =
                            Gravity.START | Gravity.CENTER_VERTICAL;
                }
                text.setLayoutParams(textParams);
            }
        }

        View icon = findRowIcon(row, context);
        if (icon != null) {
            ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
            if (iconParams != null) {
                iconParams.width = dp(context, IPHONE_SYSTEM_ICON_DP);
                iconParams.height = dp(context, IPHONE_SYSTEM_ICON_DP);
                if (iconParams instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins =
                            (ViewGroup.MarginLayoutParams) iconParams;
                    margins.setMarginStart(dp(context, IPHONE_ICON_START_DP));
                    margins.topMargin = 0;
                    margins.bottomMargin = 0;
                }
                if (iconParams instanceof FrameLayout.LayoutParams) {
                    ((FrameLayout.LayoutParams) iconParams).gravity =
                            Gravity.START | Gravity.CENTER_VERTICAL;
                }
                icon.setLayoutParams(iconParams);
            }
        }
    }

    private static boolean isMenuRowRoot(View view, int textId) {
        if (!(view instanceof ViewGroup) || textId == 0) return false;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            if (group.getChildAt(index).getId() == textId) return true;
        }
        return false;
    }

    /** Folder menus use one textless horizontal shortcut row for their folder actions. */
    private static boolean isFolderIconRowRoot(View view, Context context) {
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        int[] iconIds = {
                context.getResources().getIdentifier("folder_icon", "id", LAUNCHER_PACKAGE),
                context.getResources().getIdentifier("folder_icon2", "id", LAUNCHER_PACKAGE),
                context.getResources().getIdentifier("folder_icon3", "id", LAUNCHER_PACKAGE),
        };
        int found = 0;
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (!(child instanceof ViewGroup)) continue;
            for (int iconId : iconIds) {
                if (iconId != 0 && hasDirectChildWithId((ViewGroup) child, iconId)) {
                    found++;
                    break;
                }
            }
        }
        return found > 0;
    }

    private static boolean hasDirectChildWithId(ViewGroup group, int id) {
        for (int index = 0; index < group.getChildCount(); index++) {
            if (group.getChildAt(index).getId() == id) return true;
        }
        return false;
    }

    private static void applyCompactFolderIconRow(ViewGroup row, Context context, int width) {
        int rowHeight = dp(context, IPHONE_SINGLE_ROW_DP);
        ViewGroup.LayoutParams rowParams = row.getLayoutParams();
        if (rowParams == null) rowParams = new ViewGroup.LayoutParams(width, rowHeight);
        rowParams.width = width;
        rowParams.height = rowHeight;
        clearMargins(rowParams);
        row.setLayoutParams(rowParams);
        row.setMinimumHeight(rowHeight);

        int[] iconIds = {
                context.getResources().getIdentifier("folder_icon", "id", LAUNCHER_PACKAGE),
                context.getResources().getIdentifier("folder_icon2", "id", LAUNCHER_PACKAGE),
                context.getResources().getIdentifier("folder_icon3", "id", LAUNCHER_PACKAGE),
        };
        for (int index = 0; index < row.getChildCount(); index++) {
            View child = row.getChildAt(index);
            ViewGroup.LayoutParams childParams = child.getLayoutParams();
            if (childParams != null) {
                childParams.height = rowHeight;
                if (childParams instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams margins =
                            (ViewGroup.MarginLayoutParams) childParams;
                    margins.topMargin = 0;
                    margins.bottomMargin = 0;
                }
                child.setLayoutParams(childParams);
            }
            if (!(child instanceof ViewGroup)) continue;
            for (int iconId : iconIds) {
                if (iconId == 0) continue;
                View icon = child.findViewById(iconId);
                if (icon == null) continue;
                ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
                if (iconParams == null) continue;
                iconParams.width = dp(context, IPHONE_SYSTEM_ICON_DP);
                iconParams.height = dp(context, IPHONE_SYSTEM_ICON_DP);
                if (iconParams instanceof FrameLayout.LayoutParams) {
                    ((FrameLayout.LayoutParams) iconParams).gravity = Gravity.CENTER;
                    ((FrameLayout.LayoutParams) iconParams).topMargin = 0;
                    ((FrameLayout.LayoutParams) iconParams).bottomMargin = 0;
                }
                icon.setLayoutParams(iconParams);
                break;
            }
        }
    }

    private static TextView findRowText(View row, Context context) {
        int textId = context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE);
        if (!(row instanceof ViewGroup) || textId == 0) return null;
        View child = row.findViewById(textId);
        return child instanceof TextView ? (TextView) child : null;
    }

    private static View findRowIcon(View row, Context context) {
        int iconId = context.getResources().getIdentifier("icon", "id", LAUNCHER_PACKAGE);
        if (!(row instanceof ViewGroup) || iconId == 0) return null;
        return row.findViewById(iconId);
    }

    private static View findFirstNativeRow(View view, Context context) {
        return findNativeRow(view, context.getResources().getIdentifier(
                "bubble_text", "id", LAUNCHER_PACKAGE), false);
    }

    private static View findNativeRow(View view, int textId, boolean fromEnd) {
        boolean nativeRow = !ROW_TAG.equals(view.getTag()) && isMenuRowRoot(view, textId);
        if (!fromEnd && nativeRow) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int count = group.getChildCount();
            for (int offset = 0; offset < count; offset++) {
                int index = fromEnd ? count - 1 - offset : offset;
                View result = findNativeRow(group.getChildAt(index), textId, fromEnd);
                if (result != null) return result;
            }
        }
        return nativeRow ? view : null;
    }

    /** Gives the dynamic slogan row the exact horizontal anchors of this popup's native rows. */
    private static void alignSloganRowWithNativeRow(View sloganRow, View nativeRow, Context context) {
        TextView sloganText = findRowText(sloganRow, context);
        TextView nativeText = findRowText(nativeRow, context);
        if (sloganText != null && nativeText != null) {
            copyHorizontalAnchor(nativeText.getLayoutParams(), sloganText.getLayoutParams());
            sloganText.setLayoutParams(sloganText.getLayoutParams());
        }
        View sloganIcon = findRowIcon(sloganRow, context);
        View nativeIcon = findRowIcon(nativeRow, context);
        if (sloganIcon == null || nativeIcon == null
                || !(sloganIcon.getLayoutParams() instanceof FrameLayout.LayoutParams)
                || !(nativeIcon.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
            return;
        }
        FrameLayout.LayoutParams target = (FrameLayout.LayoutParams) sloganIcon.getLayoutParams();
        FrameLayout.LayoutParams source = (FrameLayout.LayoutParams) nativeIcon.getLayoutParams();
        target.width = source.width;
        target.height = source.height;
        target.setMarginStart(source.getMarginStart());
        target.setMarginEnd(source.getMarginEnd());
        target.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        target.topMargin = 0;
        target.bottomMargin = 0;
        sloganIcon.setLayoutParams(target);
    }

    private static void copyHorizontalAnchor(
            ViewGroup.LayoutParams source, ViewGroup.LayoutParams target) {
        if (!(source instanceof ViewGroup.MarginLayoutParams)
                || !(target instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams sourceMargins = (ViewGroup.MarginLayoutParams) source;
        ViewGroup.MarginLayoutParams targetMargins = (ViewGroup.MarginLayoutParams) target;
        targetMargins.setMarginStart(sourceMargins.getMarginStart());
        targetMargins.setMarginEnd(sourceMargins.getMarginEnd());
        targetMargins.leftMargin = sourceMargins.leftMargin;
        targetMargins.rightMargin = sourceMargins.rightMargin;
    }

    private static void clearVerticalMargins(ViewGroup.LayoutParams params) {
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            margins.topMargin = 0;
            margins.bottomMargin = 0;
        }
    }

    private static void clearMargins(ViewGroup.LayoutParams params) {
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            margins.setMargins(0, 0, 0, 0);
        }
    }

    private static void setWidth(View view, int width) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) params = new ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.width = width;
        view.setLayoutParams(params);
    }

    private static void hideCompactDividers(Context context, ViewGroup shortcuts) {
        int dividerId = context.getResources().getIdentifier("divider", "id", LAUNCHER_PACKAGE);
        hideCompactDividers(shortcuts, dividerId, context);
    }

    private static void hideCompactDividers(View view, int dividerId, Context context) {
        if (dividerId != 0 && view.getId() == dividerId) {
            COMPACT_HIDDEN_VISIBILITIES.putIfAbsent(view, view.getVisibility());
            view.setVisibility(View.GONE);
            return;
        }
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int index = group.getChildCount() - 1; index >= 0; index--) {
            View child = group.getChildAt(index);
            hideCompactDividers(child, dividerId, context);
            // ColorOS inserts a dedicated, textless divider container between shortcut
            // groups. It has no semantic content and creates the visible gap in compact mode.
            if (isCompactSpacer(child, context)) {
                COMPACT_HIDDEN_VISIBILITIES.putIfAbsent(child, child.getVisibility());
                child.setVisibility(View.GONE);
            }
        }
    }

    private static void restoreCompactHiddenViews(View view) {
        Integer original = COMPACT_HIDDEN_VISIBILITIES.get(view);
        if (original != null) view.setVisibility(original);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            restoreCompactHiddenViews(group.getChildAt(index));
        }
    }

    private static boolean isCompactSpacer(View view, Context context) {
        if (!(view instanceof ViewGroup) || view.findViewById(
                context.getResources().getIdentifier("bubble_text", "id", LAUNCHER_PACKAGE)) != null) {
            return false;
        }
        ViewGroup.LayoutParams params = view.getLayoutParams();
        int height = params == null ? view.getHeight() : params.height;
        return height > 0 && height <= dp(context, 12);
    }

    private void installLauncherVerificationReceiver(ClassLoader classLoader) {
        if (verificationReceiverInstalled.get()
                || !verificationReceiverRegistrationScheduled.compareAndSet(false, true)) {
            return;
        }
        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            private int attemptsRemaining = 20;

            @Override
            public void run() {
                if (verificationReceiverInstalled.get()) {
                    verificationReceiverRegistrationScheduled.set(false);
                    return;
                }
                if (tryInstallLauncherVerificationReceiver(classLoader)) {
                    verificationReceiverRegistrationScheduled.set(false);
                    return;
                }
                attemptsRemaining--;
                if (attemptsRemaining > 0) {
                    handler.postDelayed(this, 250L);
                } else {
                    verificationReceiverRegistrationScheduled.set(false);
                    HookDiagnostics.event("verification_receiver", "status=unavailable_after_startup");
                    log(Log.WARN, TAG, "Launcher verification receiver was unavailable after startup");
                }
            }
        });
    }

    /**
     * LSPosed invokes onPackageReady before Launcher has necessarily attached its Application.
     * Registration must therefore retry briefly on Launcher main thread instead of treating that
     * first null currentApplication result as a permanent verification failure.
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag") // API 26-32 has no receiver flag overload.
    private boolean tryInstallLauncherVerificationReceiver(ClassLoader classLoader) {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread", false, classLoader);
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            Object application = currentApplication.invoke(null);
            if (!(application instanceof Context)) return false;
            Context context = ((Context) application).getApplicationContext();
            HookDiagnostics.initialize(context);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context receiverContext, Intent intent) {
                    if (intent == null || !VerificationContract.ACTION_VERIFY_LAUNCHER.equals(
                            intent.getAction())) {
                        return;
                    }
                    String requestId = intent.getStringExtra(VerificationContract.EXTRA_REQUEST_ID);
                    PendingResult pending = goAsync();
                    long requestDeadline = SystemClock.elapsedRealtime() + 7000L;
                    AtomicBoolean claimed = new AtomicBoolean(false);
                    AtomicBoolean finished = new AtomicBoolean(false);
                    AtomicReference<Future<?>> verificationRead = new AtomicReference<>();
                    Handler timeoutHandler = new Handler(Looper.getMainLooper());
                    Runnable finishPending = () -> {
                        if (finished.compareAndSet(false, true)) pending.finish();
                    };
                    Runnable timeout = () -> {
                        Future<?> read = verificationRead.get();
                        if (read != null) read.cancel(false);
                        if (claimed.compareAndSet(false, true)) {
                            HookDiagnostics.verification(requestId != null && !requestId.isEmpty(), false);
                        }
                        finishPending.run();
                    };
                    timeoutHandler.postDelayed(timeout, 7000L);
                    try {
                        Future<?> read = ConfigurationClient.refreshForVerification((fresh, error) -> {
                            if (!claimed.compareAndSet(false, true)) return;
                            try {
                                boolean accepted = SystemClock.elapsedRealtime() < requestDeadline
                                        && error == null && fresh != null
                                        && VerificationContract.confirmLauncherVerification(
                                                receiverContext, requestId, fresh);
                                HookDiagnostics.verification(requestId != null && !requestId.isEmpty(), accepted);
                            } finally {
                                timeoutHandler.removeCallbacks(timeout);
                                finishPending.run();
                            }
                        });
                        verificationRead.set(read);
                        if (read != null && (claimed.get() || finished.get())) read.cancel(false);
                    } catch (RuntimeException failure) {
                        if (!claimed.compareAndSet(false, true)) return;
                        try {
                            HookDiagnostics.verification(requestId != null && !requestId.isEmpty(), false);
                        } finally {
                            timeoutHandler.removeCallbacks(timeout);
                            finishPending.run();
                        }
                    }
                }
            };
            IntentFilter filter = new IntentFilter(VerificationContract.ACTION_VERIFY_LAUNCHER);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter,
                        VerificationContract.PERMISSION_VERIFY_LAUNCHER, null,
                        Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter,
                        VerificationContract.PERMISSION_VERIFY_LAUNCHER, null);
            }
            verificationReceiverInstalled.set(true);
            HookDiagnostics.installation("verification.receiver", null);
            log(Log.INFO, TAG, "Launcher verification receiver installed");
            return true;
        } catch (Throwable error) {
            HookDiagnostics.failure("verification.register", error);
            log(Log.DEBUG, TAG, "Launcher verification receiver unavailable", error);
            return false;
        }
    }

    private void closePopup(Object popup) {
        try {
            // ColorOS exposes animateClose() as a lightweight animation entry. On some
            // releases it does not run the full popup lifecycle that clears the source
            // icon's long-press/drag state. Prefer the public no-arg handleClose() path,
            // which delegates to handleClose(true) and performs that cleanup, while
            // retaining compatibility with builds that expose only the boolean overload.
            Method noArgClose = findMethod(popup.getClass(), "handleClose");
            if (noArgClose != null) {
                try {
                    noArgClose.invoke(popup);
                    HookDiagnostics.event("popup_close", "route=handleClose");
                    return;
                } catch (Throwable error) {
                    HookDiagnostics.failure("popup.handleClose", error);
                    log(Log.DEBUG, TAG, "No-arg popup close failed; trying boolean close", error);
                }
            }
            Method fullClose = findMethod(popup.getClass(), "handleClose", boolean.class);
            if (fullClose != null) {
                try {
                    fullClose.invoke(popup, true);
                    HookDiagnostics.event("popup_close", "route=handleClose_boolean");
                    return;
                } catch (Throwable error) {
                    HookDiagnostics.failure("popup.handleClose_boolean", error);
                    log(Log.DEBUG, TAG, "Boolean popup close failed; trying animateClose", error);
                }
            }
            Method animateClose = findMethod(popup.getClass(), "animateClose");
            if (animateClose != null) {
                try {
                    animateClose.invoke(popup);
                    HookDiagnostics.event("popup_close", "route=animateClose");
                    return;
                } catch (Throwable error) {
                    HookDiagnostics.failure("popup.animateClose", error);
                    log(Log.DEBUG, TAG, "Animated popup close failed", error);
                }
            }
            throw new NoSuchMethodException("No popup close method");
        } catch (Throwable error) {
            HookDiagnostics.failure("popup.close", error);
            log(Log.WARN, TAG, "Could not close popup after slogan click", error);
        }
    }

    /** Injects a down/up Back pair with no artificial delay so the native popup owns cleanup. */
    private static boolean injectFastBackKey() {
        try {
            Class<?> inputManagerClass = Class.forName("android.hardware.input.InputManager");
            Method getInstance = findMethod(inputManagerClass, "getInstance");
            Object inputManager = getInstance == null ? null : getInstance.invoke(null);
            Method inject = findMethod(inputManagerClass, "injectInputEvent",
                    InputEvent.class, int.class);
            if (inputManager == null || inject == null) {
                HookDiagnostics.event("back_injection", "status=unavailable");
                return false;
            }
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_BACK, 0, 0, -1, 0,
                    KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY,
                    InputDevice.SOURCE_KEYBOARD);
            KeyEvent up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP);
            Object downResult = inject.invoke(inputManager, down, 0);
            Object upResult = inject.invoke(inputManager, up, 0);
            return Boolean.TRUE.equals(downResult) && Boolean.TRUE.equals(upResult);
        } catch (Throwable error) {
            HookDiagnostics.failure("back_injection", error);
            Log.w(TAG, "Fast Back injection unavailable; using popup close fallback", error);
            return false;
        }
    }

    private static boolean isPopupStillVisible(Object popup) {
        if (!(popup instanceof View)) {
            return false;
        }
        View view = (View) popup;
        return view.getVisibility() == View.VISIBLE && view.isShown();
    }

    private static Method findMethod(Class<?> type, String name, Class<?>... parameterTypes) {
        Class<?> current = type;
        while (current != null) {
            try {
                Method method = current.getDeclaredMethod(name, parameterTypes);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static boolean readBooleanField(Object target, String name, boolean fallback) {
        Object value = readFieldUnchecked(target, name);
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    private static Object readField(Object target, String name) throws Exception {
        Class<?> current = target.getClass();
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object readFieldUnchecked(Object target, String name) {
        try {
            return readField(target, name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeField(Object target, String name, Object value) {
        Class<?> current = target.getClass();
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            } catch (Throwable error) {
                Log.d(TAG, "Unable to update popup field " + name, error);
                return;
            }
        }
    }

    private static void writeFieldOrThrow(Object target, String name, Object value) throws Exception {
        Class<?> current = target.getClass();
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String targetPackage(Object itemInfo) {
        if (itemInfo == null) {
            return null;
        }
        try {
            Method getTargetPackage = itemInfo.getClass().getMethod("getTargetPackage");
            Object packageName = getTargetPackage.invoke(itemInfo);
            return packageName instanceof String && !((String) packageName).isEmpty()
                    ? (String) packageName
                    : null;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    private static InsetDrawable smallCircle(Context context, int color, int insetDp) {
        return new InsetDrawable(circle(color), dp(context, insetDp));
    }

    private static void setDividerVisible(View row, boolean visible) {
        try {
            Method setDividerVisible = row.getClass().getMethod("setDividerVisible", boolean.class);
            setDividerVisible.invoke(row, visible);
        } catch (ReflectiveOperationException error) {
            Log.w(TAG, "Launcher menu row has no divider visibility hook", error);
        }
    }

    private static void configureMenuText(TextView text, SloganRule rule, boolean compact) {
        configureMenuText(text, rule, compact, false);
    }

    private static void configureMenuText(TextView text, SloganRule rule, boolean compact, boolean glass) {
        Context context = text.getContext();
        text.setTextColor(glass ? GlassMenuTextStyle.primary(isDarkMenu(context)) : menuPrimaryColor(context));
        int subtitleColor = glass ? glassSubtitleColor(context) : menuSubtitleColor(context);
        if (!compact) {
            text.setText(menuText(rule.getTitle(), rule.getSubtitle(), subtitleColor));
            return;
        }

        // A line is limited only by the actual pixel width left inside the compact row.
        // Each code point contributes its measured advance, so narrow digits/Latin text
        // can use more code points while wide glyphs consume the same physical budget.
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, IPHONE_TEXT_SP);
        float availableWidth = dp(text.getContext(), IPHONE_MENU_WIDTH_DP
                - IPHONE_TEXT_START_DP - IPHONE_TEXT_END_DP);
        String title = wrapByVisualWidth(rule.getTitle(), text.getPaint(), availableWidth);
        String subtitle = wrapByVisualWidth(rule.getSubtitle(), subtitlePaint(text), availableWidth);
        text.setText(menuText(title, subtitle, subtitleColor));
    }

    private static boolean isDarkMenu(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int launcherColor(Context context, String name, int fallback) {
        try {
            int id = context.getResources().getIdentifier(name, "color", LAUNCHER_PACKAGE);
            if (id != 0) return context.getResources().getColor(id, context.getTheme());
        } catch (RuntimeException ignored) {
            // A missing optional OEM color must not prevent the menu from opening.
        }
        return fallback;
    }

    private static int menuPrimaryColor(Context context) {
        return launcherColor(context, "coui_color_primary_neutral",
                isDarkMenu(context) ? Color.argb(230, 255, 255, 255) : Color.argb(230, 0, 0, 0));
    }

    private static int menuSubtitleColor(Context context) {
        return launcherColor(context, "coui_color_label_secondary",
                isDarkMenu(context) ? Color.argb(179, 226, 232, 240) : Color.rgb(103, 114, 130));
    }

    private static int glassSubtitleColor(Context context) {
        return GlassMenuTextStyle.secondary(isDarkMenu(context));
    }

    private static void applyNativeGlassText(TextView text) {
        ColorStateList original = ORIGINAL_GLASS_TEXT_COLORS.get(text);
        if (original == null) {
            original = text.getTextColors();
            ORIGINAL_GLASS_TEXT_COLORS.put(text, original);
        }
        int primary = GlassMenuTextStyle.primary(isDarkMenu(text.getContext()));
        ColorStateList applied = APPLIED_GLASS_TEXT_COLORS.get(text);
        if (applied == null || applied.getDefaultColor() != primary) {
            // Native disabled rows retain their existing disabled ink; only enabled glass
            // labels receive the opaque ink validated against the shared material.
            int disabled = original.getColorForState(new int[]{-android.R.attr.state_enabled}, original.getDefaultColor());
            applied = new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                    new int[]{disabled, primary});
            APPLIED_GLASS_TEXT_COLORS.put(text, applied);
        }
        if (text.getTextColors() != applied) text.setTextColor(applied);
    }

    private static void restoreNativeGlassText(TextView text) {
        ColorStateList original = ORIGINAL_GLASS_TEXT_COLORS.remove(text);
        APPLIED_GLASS_TEXT_COLORS.remove(text);
        if (original != null) text.setTextColor(original);
    }

    private static int menuRippleColor(Context context) {
        return isDarkMenu(context)
                ? launcherColor(context, "coui_color_press_background", Color.argb(56, 255, 255, 255))
                : Color.argb(IPHONE_ROW_RIPPLE_ALPHA, IPHONE_ROW_RIPPLE_RED,
                        IPHONE_ROW_RIPPLE_GREEN, IPHONE_ROW_RIPPLE_BLUE);
    }

    /** Injected semantic subtitle spans are separate from the enabled native label treatment. */
    private static void applySloganColors(View row, int textId) {
        applySloganColors(row, textId, false);
    }

    private static void applySloganColors(View row, int textId, boolean glass) {
        View label = row.findViewById(textId);
        if (!(label instanceof TextView)) return;
        TextView text = (TextView) label;
        Context context = row.getContext();
        int primary = glass ? GlassMenuTextStyle.primary(isDarkMenu(context)) : menuPrimaryColor(context);
        if (text.getCurrentTextColor() != primary) text.setTextColor(primary);
        CharSequence content = text.getText();
        if (content instanceof Spanned) {
            Spanned original = (Spanned) content;
            int subtitle = glass ? glassSubtitleColor(context) : menuSubtitleColor(context);
            SpannableStringBuilder updated = null;
            for (ForegroundColorSpan span : original.getSpans(0, original.length(), ForegroundColorSpan.class)) {
                if (span.getForegroundColor() == subtitle) continue;
                if (updated == null) updated = new SpannableStringBuilder(original);
                updated.removeSpan(span);
                updated.setSpan(new ForegroundColorSpan(subtitle), original.getSpanStart(span),
                        original.getSpanEnd(span), original.getSpanFlags(span));
            }
            if (updated != null) text.setText(updated);
        }
        int iconId = context.getResources().getIdentifier("icon", "id", LAUNCHER_PACKAGE);
        View icon = iconId == 0 ? null : row.findViewById(iconId);
        if (icon != null) {
            Drawable background = icon.getBackground();
            Drawable marker = background instanceof InsetDrawable
                    ? ((InsetDrawable) background).getDrawable() : null;
            if (marker instanceof GradientDrawable) {
                GradientDrawable circle = (GradientDrawable) marker;
                ColorStateList current = circle.getColor();
                if (current == null || current.getDefaultColor() != primary) circle.setColor(primary);
            } else {
                icon.setBackground(smallCircle(context, primary, SLOGAN_MARKER_INSET_DP));
            }
        }
    }

    private static android.text.TextPaint subtitlePaint(TextView text) {
        android.text.TextPaint paint = new android.text.TextPaint(text.getPaint());
        paint.setTextSize(text.getTextSize() * 0.76f);
        return paint;
    }

    private static String wrapByVisualWidth(
            String value, android.text.TextPaint paint, float maxWidth) {
        if (value == null || value.isEmpty() || maxWidth <= 0f) return value == null ? "" : value;
        StringBuilder result = new StringBuilder(value.length() + 8);
        StringBuilder line = new StringBuilder();
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            int count = Character.charCount(codePoint);
            String glyph = value.substring(index, index + count);
            index += count;
            if (Character.isWhitespace(codePoint) && line.length() == 0) continue;

            float candidateWidth = paint.measureText(line.toString() + glyph);
            if (candidateWidth > maxWidth && line.length() > 0) {
                if (isClosingPunctuation(codePoint)) {
                    // Keep closing punctuation attached to the preceding phrase even if
                    // its small advance crosses the visual threshold by a few pixels.
                    line.append(glyph);
                    appendWrappedLine(result, line);
                    line.setLength(0);
                } else {
                    appendWrappedLine(result, line);
                    line.setLength(0);
                    if (!Character.isWhitespace(codePoint)) line.append(glyph);
                }
            } else {
                line.append(glyph);
            }
        }
        appendWrappedLine(result, line);
        return result.toString();
    }

    private static void appendWrappedLine(StringBuilder result, StringBuilder line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) end--;
        if (end == 0) return;
        if (result.length() > 0) result.append('\n');
        result.append(line, 0, end);
    }

    private static boolean isClosingPunctuation(int codePoint) {
        return "，。！？；：、）】》」』〉〕〗”’％%!?;:,.\"'\u00bb\u2019\u201d".indexOf(codePoint) >= 0;
    }

    private static CharSequence menuText(CharSequence title, String subtitle) {
        return menuText(title, subtitle, Color.rgb(103, 114, 130));
    }

    private static CharSequence menuText(CharSequence title, String subtitle, int subtitleColor) {
        SpannableStringBuilder value = new SpannableStringBuilder(title);
        if (!subtitle.isEmpty()) {
            int start = value.length() + 1;
            value.append('\n').append(subtitle);
            value.setSpan(new RelativeSizeSpan(0.76f), start, value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            value.setSpan(new ForegroundColorSpan(subtitleColor), start, value.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return value;
    }

    private static String contentDescription(SloganRule rule) {
        return rule.getSubtitle().isEmpty()
                ? rule.getTitle()
                : rule.getTitle() + "，" + rule.getSubtitle();
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
