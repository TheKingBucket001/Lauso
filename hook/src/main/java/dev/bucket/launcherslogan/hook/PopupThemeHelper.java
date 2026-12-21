package dev.bucket.launcherslogan.hook;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.TextView;

/**
 * Resolves dark/light colors for the injected long-press popup menu by reusing
 * existing Launcher / COUI / Android theme resources first, with safe fallbacks.
 */
final class PopupThemeHelper {
    static final int DEFAULT_LIGHT_PRIMARY_COLOR = Color.rgb(26, 26, 26);
    static final int DEFAULT_DARK_PRIMARY_COLOR = Color.argb(230, 255, 255, 255);
    static final int DEFAULT_LIGHT_SUBTITLE_COLOR = Color.rgb(103, 114, 130);
    static final int DEFAULT_DARK_SUBTITLE_COLOR = Color.argb(179, 226, 232, 240);

    static final int DARK_PANEL_FILL_ALPHA = 236;
    static final int DARK_PANEL_FILL_ALPHA_LOW = 224;
    static final int DARK_PANEL_BORDER_ALPHA = 44;
    static final int DARK_PANEL_BASE_RED = 34;
    static final int DARK_PANEL_BASE_GREEN = 36;
    static final int DARK_PANEL_BASE_BLUE = 40;
    static final int DARK_PANEL_MIN_CHANNEL = 28;
    static final int DARK_ROW_RIPPLE_COLOR = Color.argb(56, 255, 255, 255);

    private static final int[] ENABLED_STATE_SET = {android.R.attr.state_enabled};
    private static final int NEUTRAL_CHANNEL_SPREAD_MAX = 36;
    private static final float DARK_FOREGROUND_MIN_LUMINANCE = 0.55f;
    private static final float LIGHT_FOREGROUND_MAX_LUMINANCE = 0.45f;
    private static final float DARK_SURFACE_MAX_LUMINANCE = 0.30f;

    private static final String[] PRIMARY_TEXT_COLOR_NAMES = {
            "coui_popup_list_window_text_color_normal",
            "coui_popup_list_window_text_color_selector",
            "coui_color_label_primary",
            "coui_color_primary_neutral",
            "coui_text_color_primary",
            "deep_shortcut_text_color",
    };

    private static final String[] PRIMARY_TEXT_ATTR_NAMES = {
            "couiColorPrimaryNeutral",
            "couiColorLabelPrimary",
    };

    private static final String[] SECONDARY_TEXT_COLOR_NAMES = {
            "coui_color_label_secondary",
            "coui_color_second_neutral",
            "coui_text_color_secondary",
    };

    private static final String[] SECONDARY_TEXT_ATTR_NAMES = {
            "couiColorSecondNeutral",
            "couiColorLabelSecondary",
    };

    private static final String[] DARK_SURFACE_COLOR_NAMES = {
            "coui_popup_list_window_bg_color",
            "coui_color_surface_top",
            "coui_color_card_background",
            "coui_color_background_elevated",
            "popup_background_color",
    };

    private static final String[] DARK_SURFACE_ATTR_NAMES = {
            "couiColorSurfaceTop",
            "couiColorCardBackground",
            "couiColorBackgroundElevated",
    };

    private static final String[] DARK_RIPPLE_COLOR_NAMES = {
            "coui_color_press_background",
            "coui_list_selector_color_pressed",
            "coui_color_ripple_press_background",
    };

    private static final String[] DARK_RIPPLE_ATTR_NAMES = {
            "couiColorPressBackground",
            "couiColorRipplePressBackground",
    };

    private PopupThemeHelper() {
    }

    static boolean isDarkMode(Context context) {
        return isDarkMode(context, null);
    }

    static boolean isDarkMode(Context primary, Context fallback) {
        Boolean resolved = resolveNightMode(primary);
        if (resolved != null) {
            return resolved;
        }
        resolved = resolveNightMode(fallback);
        if (resolved != null) {
            return resolved;
        }
        Resources system = Resources.getSystem();
        if (system != null && system.getConfiguration() != null) {
            int night = system.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return night == Configuration.UI_MODE_NIGHT_YES;
        }
        return false;
    }

    private static Boolean resolveNightMode(Context context) {
        if (context == null || context.getResources() == null
                || context.getResources().getConfiguration() == null) {
            return null;
        }
        int night = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        if (night == Configuration.UI_MODE_NIGHT_YES) {
            return Boolean.TRUE;
        }
        if (night == Configuration.UI_MODE_NIGHT_NO) {
            return Boolean.FALSE;
        }
        return null;
    }

    static float relativeLuminance(int color) {
        return (0.299f * Color.red(color)
                + 0.587f * Color.green(color)
                + 0.114f * Color.blue(color)) / 255f;
    }

    static boolean isLightColor(int color) {
        return relativeLuminance(color) >= 0.5f;
    }

    static boolean isNeutralColor(int color) {
        if (Color.alpha(color) < 96) {
            return false;
        }
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        return (max - min) <= NEUTRAL_CHANNEL_SPREAD_MAX;
    }

    static boolean matchesForegroundPolarity(int color, boolean darkMode) {
        return matchesForegroundPolarity(color, darkMode, 128);
    }

    private static boolean matchesForegroundPolarity(int color, boolean darkMode, int minAlpha) {
        if (Color.alpha(color) < minAlpha) {
            return false;
        }
        float luminance = relativeLuminance(color);
        return darkMode
                ? luminance >= DARK_FOREGROUND_MIN_LUMINANCE
                : luminance <= LIGHT_FOREGROUND_MAX_LUMINANCE;
    }

    static int resolvePrimaryTextColor(Context context, boolean darkMode) {
        Integer fromResources = findMatchingColor(
                context,
                PRIMARY_TEXT_COLOR_NAMES,
                PRIMARY_TEXT_ATTR_NAMES,
                android.R.attr.textColorPrimary,
                color -> isNeutralColor(color) && matchesForegroundPolarity(color, darkMode));
        if (fromResources != null) {
            return fromResources;
        }
        return darkMode ? DEFAULT_DARK_PRIMARY_COLOR : DEFAULT_LIGHT_PRIMARY_COLOR;
    }

    static int resolveSloganMarkerColor(Context context, TextView text, boolean darkMode) {
        if (text != null) {
            int current = text.getCurrentTextColor();
            if (isNeutralColor(current)) {
                return current;
            }
        }
        return resolvePrimaryTextColor(context, darkMode);
    }

    static int resolveSubtitleTextColor(Context context, boolean darkMode, int primaryColor) {
        boolean hasPrimary = Color.alpha(primaryColor) >= 128;
        boolean lightText = hasPrimary ? isLightColor(primaryColor) : darkMode;
        if (!lightText) {
            Integer fromResources = findMatchingColor(
                    context,
                    SECONDARY_TEXT_COLOR_NAMES,
                    SECONDARY_TEXT_ATTR_NAMES,
                    android.R.attr.textColorSecondary,
                    color -> matchesForegroundPolarity(color, false, 100));
            return fromResources != null ? fromResources : DEFAULT_LIGHT_SUBTITLE_COLOR;
        }
        Integer fromResources = findMatchingColor(
                context,
                SECONDARY_TEXT_COLOR_NAMES,
                SECONDARY_TEXT_ATTR_NAMES,
                android.R.attr.textColorSecondary,
                color -> matchesForegroundPolarity(color, true, 100));
        if (fromResources != null) {
            return fromResources;
        }
        if (hasPrimary) {
            int derivedAlpha = Math.max(148, Math.round(Color.alpha(primaryColor) * 0.68f));
            return Color.argb(derivedAlpha,
                    Color.red(primaryColor),
                    Color.green(primaryColor),
                    Color.blue(primaryColor));
        }
        return DEFAULT_DARK_SUBTITLE_COLOR;
    }

    static GradientDrawable createTranslucentPanelDrawable(Context context, boolean darkMode) {
        GradientDrawable material = new GradientDrawable();
        material.setShape(GradientDrawable.RECTANGLE);
        material.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        material.setCornerRadius(LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_PANEL_RADIUS_DP));
        if (!darkMode) {
            // Keep the home screen sharp by default. The alpha lets the wallpaper tint the
            // surface slightly, matching the iOS material without a full-screen blur layer.
            material.setColors(new int[]{
                    Color.argb(LauncherSloganModule.IPHONE_PANEL_FILL_ALPHA, 255, 255, 255),
                    Color.argb(LauncherSloganModule.IPHONE_PANEL_FILL_ALPHA_LOW, 246, 249, 255),
                    Color.argb(LauncherSloganModule.IPHONE_PANEL_FILL_ALPHA, 255, 255, 255),
            });
            // A restrained white edge catches the glass highlight without creating another
            // opaque panel or changing the hit bounds of any menu row.
            material.setStroke(LauncherSloganModule.dp(
                    context, LauncherSloganModule.IPHONE_PANEL_BORDER_DP),
                    Color.argb(LauncherSloganModule.IPHONE_PANEL_BORDER_ALPHA, 255, 255, 255));
            return material;
        }

        int baseColor = resolveDarkPanelBaseColor(context);
        int baseR = Math.max(DARK_PANEL_MIN_CHANNEL, Color.red(baseColor));
        int baseG = Math.max(DARK_PANEL_MIN_CHANNEL, Color.green(baseColor));
        int baseB = Math.max(DARK_PANEL_MIN_CHANNEL, Color.blue(baseColor));
        int midR = Math.max(DARK_PANEL_MIN_CHANNEL - 4, baseR - 4);
        int midG = Math.max(DARK_PANEL_MIN_CHANNEL - 4, baseG - 4);
        int midB = Math.max(DARK_PANEL_MIN_CHANNEL - 2, baseB - 2);
        material.setColors(new int[]{
                Color.argb(DARK_PANEL_FILL_ALPHA, baseR, baseG, baseB),
                Color.argb(DARK_PANEL_FILL_ALPHA_LOW, midR, midG, midB),
                Color.argb(DARK_PANEL_FILL_ALPHA, baseR, baseG, baseB),
        });
        material.setStroke(LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_PANEL_BORDER_DP),
                Color.argb(DARK_PANEL_BORDER_ALPHA, 255, 255, 255));
        return material;
    }

    static int resolveDarkPanelBaseColor(Context context) {
        Integer fromResources = findMatchingColor(
                context,
                DARK_SURFACE_COLOR_NAMES,
                DARK_SURFACE_ATTR_NAMES,
                android.R.attr.colorBackgroundFloating,
                color -> Color.alpha(color) >= 128
                        && isNeutralColor(color)
                        && relativeLuminance(color) <= DARK_SURFACE_MAX_LUMINANCE);
        if (fromResources != null) {
            return fromResources;
        }
        return Color.rgb(DARK_PANEL_BASE_RED, DARK_PANEL_BASE_GREEN, DARK_PANEL_BASE_BLUE);
    }

    static int resolveRowRippleColor(Context context, boolean darkMode) {
        if (!darkMode) {
            return Color.argb(
                    LauncherSloganModule.IPHONE_ROW_RIPPLE_ALPHA,
                    LauncherSloganModule.IPHONE_ROW_RIPPLE_RED,
                    LauncherSloganModule.IPHONE_ROW_RIPPLE_GREEN,
                    LauncherSloganModule.IPHONE_ROW_RIPPLE_BLUE);
        }
        Integer fromResources = findMatchingColor(
                context,
                DARK_RIPPLE_COLOR_NAMES,
                DARK_RIPPLE_ATTR_NAMES,
                android.R.attr.colorControlHighlight,
                color -> Color.alpha(color) >= 20 && relativeLuminance(color) >= 0.45f);
        if (fromResources != null) {
            int alpha = Math.min(84, Math.max(36, Color.alpha(fromResources)));
            return Color.argb(alpha,
                    Color.red(fromResources),
                    Color.green(fromResources),
                    Color.blue(fromResources));
        }
        return DARK_ROW_RIPPLE_COLOR;
    }

    private interface ColorPredicate {
        boolean test(int color);
    }

    private static Integer findMatchingColor(
            Context context,
            String[] colorNames,
            String[] attrNames,
            int frameworkAttrId,
            ColorPredicate predicate) {
        if (context == null || context.getResources() == null) {
            return null;
        }
        Resources resources = context.getResources();
        Resources.Theme theme = context.getTheme();
        for (String name : colorNames) {
            Integer resolved = resolveColorResource(resources, theme, name);
            if (resolved != null && predicate.test(resolved)) {
                return resolved;
            }
        }
        if (theme != null) {
            for (String attrName : attrNames) {
                int attrId = resources.getIdentifier(
                        attrName, "attr", LauncherSloganModule.LAUNCHER_PACKAGE);
                if (attrId == 0) {
                    continue;
                }
                Integer resolved = resolveThemeAttrColor(resources, theme, attrId);
                if (resolved != null && predicate.test(resolved)) {
                    return resolved;
                }
            }
            if (frameworkAttrId != 0) {
                Integer resolved = resolveThemeAttrColor(resources, theme, frameworkAttrId);
                if (resolved != null && predicate.test(resolved)) {
                    return resolved;
                }
            }
        }
        return null;
    }

    private static Integer resolveColorResource(
            Resources resources, Resources.Theme theme, String name) {
        try {
            int id = resources.getIdentifier(name, "color", LauncherSloganModule.LAUNCHER_PACKAGE);
            if (id == 0) {
                return null;
            }
            return readColorById(resources, theme, id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Integer resolveThemeAttrColor(
            Resources resources, Resources.Theme theme, int attrId) {
        try {
            TypedValue out = new TypedValue();
            if (!theme.resolveAttribute(attrId, out, true)) {
                return null;
            }
            if (out.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && out.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return out.data;
            }
            if (out.resourceId != 0) {
                return readColorById(resources, theme, out.resourceId);
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Integer readColorById(Resources resources, Resources.Theme theme, int id) {
        try {
            ColorStateList list = resources.getColorStateList(id, theme);
            if (list != null) {
                return list.getColorForState(ENABLED_STATE_SET, list.getDefaultColor());
            }
        } catch (Throwable ignored) {
        }
        try {
            return resources.getColor(id, theme);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
