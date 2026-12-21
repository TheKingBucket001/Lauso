package dev.bucket.launcherslogan.hook;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.Layout;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.AdapterView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import dev.bucket.launcherslogan.MenuMaterialSettings;
import dev.bucket.launcherslogan.RuleStore;
import dev.bucket.launcherslogan.SloganRule;

/**
 * Adapts LauSo long-press popup hooks to ColorOS 17.6.5+ launchers built on
 * {@code COUIPopupListWindowContainer} and COUI's RecyclerView-backed popup list window.
 */
final class PopupListWindowHookHelper {
    static final String CONTAINER_CLASS =
            "com.android.launcher3.popup.view.COUIPopupListWindowContainer";
    private static final String BASE_CONTAINER_CLASS =
            "com.android.launcher3.popup.view.BasePopupListWindowContainer";
    private static final String PRESENTER_CLASS =
            "com.android.launcher3.popup.presenter.PopupMenuPresenter";
    private static final String COUI_POPUP_LIST_WINDOW_CLASS =
            "com.coui.appcompat.poplist.a";
    private static final String ROUND_FRAME_LAYOUT_CLASS =
            "com.coui.appcompat.poplist.RoundFrameLayout";
    private static final String TAG = LauncherSloganModule.TAG;
    private static final int NORMAL_MENU_WIDTH_DP = 216;
    private static final int NORMAL_HORIZONTAL_PADDING_DP = 20;
    private static final int NORMAL_VERTICAL_PADDING_DP = 12;
    private static final int NORMAL_ICON_DP = 20;
    private static final int NORMAL_ICON_GAP_DP = 12;
    private static final int NORMAL_TEXT_SP = 16;
    private static final int COMPACT_TEXT_END_EXTRA_DP = 0;

    private static final WeakHashMap<Object, SloganRule> ACTIVE_SLOGAN_RULES =
            new WeakHashMap<>();
    private static final WeakHashMap<Object, PopupStyleConfig> MANAGED_ADAPTERS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, WeakReference<Context>> TRANSLUCENT_PANELS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Drawable> APPLIED_RIPPLE_FOREGROUNDS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> APPLIED_RIPPLE_DARK_MODES =
            new WeakHashMap<>();
    private static final WeakHashMap<AdapterView.OnItemClickListener, Boolean> WRAPPED_LISTENERS =
            new WeakHashMap<>();

    private static final ViewOutlineProvider POPUP_PANEL_OUTLINE = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                    LauncherSloganModule.dp(view.getContext(),
                            LauncherSloganModule.IPHONE_PANEL_RADIUS_DP));
        }
    };

    private static Class<?> cachedItemClass;
    private static Field cachedListField;
    private static Field cachedAdapterField;
    private static Field cachedClickListenerField;
    private static Field cachedCustomWidthField;
    private static Field cachedMainPanelField;
    private static Field cachedSubPanelField;
    private static Field cachedMainRecyclerField;
    private static Field cachedSubRecyclerField;
    private static Method cachedSetItemListMethod;
    private static Field cachedBlurBuilderField;
    private static Field cachedBlurEnabledField;
    private static Field cachedViewRootManagerField;

    private PopupListWindowHookHelper() {
    }

    static boolean install(LauncherSloganModule module, ClassLoader classLoader) {
        Class<?> containerClass;
        try {
            containerClass = Class.forName(CONTAINER_CLASS, false, classLoader);
        } catch (Throwable ignored) {
            return false;
        }

        try {
            Class<?> baseContainerClass = Class.forName(BASE_CONTAINER_CLASS, false, classLoader);
            resolveModelTypes(baseContainerClass, classLoader);

            Method refreshList = containerClass.getDeclaredMethod("refreshList");
            module.hook(refreshList).intercept(chain -> {
                Object result = chain.proceed();
                Object container = chain.getThisObject();
                try {
                    injectSloganAndTrackPopup(container);
                } catch (Throwable error) {
                    module.log(Log.ERROR, TAG, "Unable to inject PopupList slogan row", error);
                }
                return result;
            });

            Method getPopupWidth = containerClass.getDeclaredMethod("getPopupListWindowWidth");
            module.hook(getPopupWidth).intercept(chain -> {
                Context context = resolveContainerContext(chain.getThisObject());
                if (context != null && MenuMaterialSettings.readCompact(context)) {
                    return LauncherSloganModule.dp(
                            context, LauncherSloganModule.IPHONE_MENU_WIDTH_DP);
                }
                return chain.proceed();
            });

            Method reorderAndShow = containerClass.getDeclaredMethod("reorderAndShow");
            module.hook(reorderAndShow).intercept(chain -> {
                Object result = chain.proceed();
                Object container = chain.getThisObject();
                try {
                    applyPopupMaterialAndBackdrop(container);
                } catch (Throwable error) {
                    module.log(Log.WARN, TAG, "Unable to apply PopupList material", error);
                }
                return result;
            });

            Method animateOpen = containerClass.getDeclaredMethod("animateOpen");
            module.hook(animateOpen).intercept(chain -> {
                Object container = chain.getThisObject();
                try {
                    applyPopupMaterialAndBackdrop(container);
                    wrapItemClickListener(container);
                } catch (Throwable error) {
                    module.log(Log.WARN, TAG, "Unable to finalize PopupList open hooks", error);
                }
                return chain.proceed();
            });

            Method closeComplete = containerClass.getDeclaredMethod("closeComplete");
            module.hook(closeComplete).intercept(chain -> {
                Object container = chain.getThisObject();
                try {
                    return chain.proceed();
                } finally {
                    cleanupPopupState(container);
                }
            });
        } catch (Throwable error) {
            module.log(Log.ERROR, TAG, "PopupList container hooks failed", error);
            return false;
        }

        installBackdropPresenterHook(module, classLoader);
        installAdapterAndPanelHooks(module, classLoader);
        module.log(Log.INFO, TAG, "Hook installed for " + CONTAINER_CLASS);
        return true;
    }

    private static void installBackdropPresenterHook(
            LauncherSloganModule module, ClassLoader classLoader) {
        try {
            Class<?> presenterClass = Class.forName(PRESENTER_CLASS, false, classLoader);
            Method shouldAdd = presenterClass.getDeclaredMethod("shouldAddPopupBlurView");
            module.hook(shouldAdd).intercept(chain -> {
                Object presenter = chain.getThisObject();
                Context context = resolvePresenterContext(presenter);
                if (context != null && MenuMaterialSettings.readDisableBackdrop(context)) {
                    return false;
                }
                return chain.proceed();
            });
        } catch (Throwable error) {
            module.log(Log.WARN, TAG, "PopupMenuPresenter blur hook unavailable", error);
        }
    }

    private static void installAdapterAndPanelHooks(
            LauncherSloganModule module, ClassLoader classLoader) {
        try {
            Class<?> couiWindowClass = Class.forName(
                    COUI_POPUP_LIST_WINDOW_CLASS, false, classLoader);
            Field adapterField = resolveAdapterField(couiWindowClass);
            if (adapterField != null) {
                Class<?> adapterClass = adapterField.getType();
                Method onBind = findOnBindViewHolderMethod(adapterClass);
                if (onBind != null) {
                    module.hook(onBind).intercept(chain -> {
                        Object result = chain.proceed();
                        PopupStyleConfig config = MANAGED_ADAPTERS.get(chain.getThisObject());
                        if (config != null) {
                            try {
                                styleBoundViewHolder(
                                        chain.getArg(0),
                                        (Integer) chain.getArg(1),
                                        config);
                            } catch (Throwable error) {
                                module.log(Log.WARN, TAG,
                                        "Unable to restyle PopupList ViewHolder", error);
                            }
                        }
                        return result;
                    });
                }
            }
        } catch (Throwable error) {
            module.log(Log.WARN, TAG, "PopupList adapter hook unavailable", error);
        }

        try {
            Class<?> roundFrameClass = Class.forName(ROUND_FRAME_LAYOUT_CLASS, false, classLoader);
            Method onAttached = roundFrameClass.getDeclaredMethod("onAttachedToWindow");
            module.hook(onAttached).intercept(chain -> {
                Object result = chain.proceed();
                Object panel = chain.getThisObject();
                if (panel instanceof View && TRANSLUCENT_PANELS.containsKey(panel)) {
                    WeakReference<Context> ctxRef = TRANSLUCENT_PANELS.get(panel);
                    applyTranslucentRoundPanel((View) panel, ctxRef == null ? null : ctxRef.get());
                }
                return result;
            });

            Method setClipMode = roundFrameClass.getDeclaredMethod("setClipMode", int.class);
            module.hook(setClipMode).intercept(chain -> {
                Object result = chain.proceed();
                Object panel = chain.getThisObject();
                if (panel instanceof View && TRANSLUCENT_PANELS.containsKey(panel)) {
                    WeakReference<Context> ctxRef = TRANSLUCENT_PANELS.get(panel);
                    applyTranslucentRoundPanel((View) panel, ctxRef == null ? null : ctxRef.get());
                }
                return result;
            });
        } catch (Throwable error) {
            module.log(Log.WARN, TAG, "RoundFrameLayout material hook unavailable", error);
        }
    }

    private static void injectSloganAndTrackPopup(Object container) throws Exception {
        Object popupListWindow = readPopupListWindow(container);
        if (popupListWindow == null) {
            return;
        }
        Context context = resolveContainerContext(container);
        if (context == null) {
            return;
        }

        boolean translucent = MenuMaterialSettings.readPanel(context);
        boolean compact = MenuMaterialSettings.readCompact(context);
        boolean visualComfort = MenuMaterialSettings.readVisualComfort(context);

        Object presenter = LauncherSloganModule.readFieldUnchecked(container, "mPresenter");
        View anchor = resolveLongPressedView(presenter);
        String pkg = anchor == null ? null : LauncherSloganModule.targetPackage(anchor.getTag());
        SloganRule rule = pkg == null ? null : RuleStore.find(context, pkg);

        if (rule != null) {
            ACTIVE_SLOGAN_RULES.put(container, rule);
        } else {
            ACTIVE_SLOGAN_RULES.remove(container);
        }

        @SuppressWarnings("unchecked")
        List<Object> currentItems = readPopupItemList(popupListWindow);
        if (currentItems == null) {
            return;
        }

        boolean listChanged = false;
        SloganRowViews sloganViews = null;
        List<Object> updatedItems = new ArrayList<>(currentItems.size() + 1);
        if (rule != null) {
            sloganViews = buildPopupListSloganRow(
                    context, rule, compact, visualComfort, translucent);
            Object sloganItem = createCustomPopupItem(sloganViews.row, compact ? 0 : -99);
            if (sloganItem != null) {
                updatedItems.add(sloganItem);
                listChanged = true;
            }
        }

        for (Object item : currentItems) {
            if (item == null) {
                continue;
            }
            if (compact && setIntFieldIfChanged(item, "b", 0)) {
                listChanged = true;
            }
            updatedItems.add(item);
        }

        if (listChanged && !updatedItems.isEmpty()) {
            Method setItemList = resolveSetItemListMethod(popupListWindow.getClass());
            if (setItemList != null) {
                setItemList.invoke(popupListWindow, updatedItems);
            }
        }

        if (compact) {
            Field widthField = resolveCustomWidthField(popupListWindow.getClass());
            if (widthField != null) {
                widthField.setInt(popupListWindow, LauncherSloganModule.dp(
                        context, LauncherSloganModule.IPHONE_MENU_WIDTH_DP));
            }
        }

        Object adapter = readAdapter(popupListWindow);
        if (adapter != null) {
            MANAGED_ADAPTERS.put(adapter, new PopupStyleConfig(
                    compact, translucent, visualComfort, rule != null,
                    sloganViews == null ? null : sloganViews.text,
                    sloganViews == null ? null : sloganViews.icon));
        }
    }

    private static void applyPopupMaterialAndBackdrop(Object container) throws Exception {
        Context context = resolveContainerContext(container);
        if (context == null) {
            return;
        }

        Object presenter = LauncherSloganModule.readFieldUnchecked(container, "mPresenter");
        if (MenuMaterialSettings.readDisableBackdrop(context) && presenter != null) {
            LauncherSloganModule.writeField(presenter, "mAddPopupBlurView", false);
            Object blurView = LauncherSloganModule.readFieldUnchecked(presenter, "mPopBlurView");
            if (blurView instanceof View) {
                View blur = (View) blurView;
                blur.setAlpha(0f);
                blur.setVisibility(View.GONE);
            }
        }

        Object popupListWindow = readPopupListWindow(container);
        if (popupListWindow == null) {
            return;
        }

        boolean translucent = MenuMaterialSettings.readPanel(context);
        boolean compact = MenuMaterialSettings.readCompact(context);
        configurePanelView(readFieldValue(popupListWindow, resolveMainPanelField(popupListWindow.getClass())),
                context, translucent);
        configurePanelView(readFieldValue(popupListWindow, resolveSubPanelField(popupListWindow.getClass())),
                context, translucent);

        configureRecyclerView(readFieldValue(popupListWindow, resolveMainRecyclerField(popupListWindow.getClass())),
                context, translucent, compact);
        configureRecyclerView(readFieldValue(popupListWindow, resolveSubRecyclerField(popupListWindow.getClass())),
                context, translucent, compact);
    }

    private static void configurePanelView(Object panelObj, Context themeContext, boolean translucent) {
        if (!(panelObj instanceof View)) {
            return;
        }
        View panel = (View) panelObj;
        if (translucent) {
            TRANSLUCENT_PANELS.put(panel, themeContext == null ? null : new WeakReference<>(themeContext));
            applyTranslucentRoundPanel(panel, themeContext);
        } else {
            TRANSLUCENT_PANELS.remove(panel);
            LauncherSloganModule.clearAppliedPanelBackground(panel);
        }
    }

    private static void configureRecyclerView(
            Object recyclerObj, Context context, boolean translucent, boolean compact) {
        if (!(recyclerObj instanceof View)) {
            return;
        }
        View recycler = (View) recyclerObj;
        if (translucent) {
            recycler.setBackground(null);
            recycler.setBackgroundColor(Color.TRANSPARENT);
        }
        if (compact) {
            int verticalInset = LauncherSloganModule.dp(
                    context, LauncherSloganModule.IPHONE_OUTER_VERTICAL_INSET_DP);
            recycler.setPadding(recycler.getPaddingLeft(), verticalInset,
                    recycler.getPaddingRight(), verticalInset);
        }
    }

    private static void applyTranslucentRoundPanel(View panel, Context themeContext) {
        disableRoundFrameBlur(panel);
        LauncherSloganModule.applyTranslucentPanelBackground(panel, themeContext);
        panel.setClipToOutline(true);
        if (panel.getOutlineProvider() != POPUP_PANEL_OUTLINE) {
            panel.setOutlineProvider(POPUP_PANEL_OUTLINE);
        }
        panel.setElevation(0f);
    }

    private static void disableRoundFrameBlur(View panel) {
        try {
            if (cachedBlurBuilderField == null) {
                for (Field field : panel.getClass().getDeclaredFields()) {
                    if (field.getType().isPrimitive()) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object value = field.get(panel);
                    if (value != null && hasViewRootManagerField(value.getClass())) {
                        cachedBlurBuilderField = field;
                        break;
                    }
                }
            }
            if (cachedBlurBuilderField == null) {
                return;
            }
            cachedBlurBuilderField.setAccessible(true);
            Object blurBuilder = cachedBlurBuilderField.get(panel);
            if (blurBuilder == null) {
                return;
            }
            if (cachedBlurEnabledField == null) {
                cachedBlurEnabledField = blurBuilder.getClass().getDeclaredField("q");
                cachedBlurEnabledField.setAccessible(true);
            }
            cachedBlurEnabledField.setBoolean(blurBuilder, false);
            if (cachedViewRootManagerField == null) {
                for (Field f : blurBuilder.getClass().getDeclaredFields()) {
                    if (f.getType().getName().equals("com.oplus.view.ViewRootManager")) {
                        f.setAccessible(true);
                        cachedViewRootManagerField = f;
                        break;
                    }
                }
            }
            if (cachedViewRootManagerField != null) {
                Object vrm = cachedViewRootManagerField.get(blurBuilder);
                if (vrm != null) {
                    vrm.getClass().getMethod("setBlurRadius", int.class).invoke(vrm, 0);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasViewRootManagerField(Class<?> type) {
        for (Field f : type.getDeclaredFields()) {
            if (f.getType().getName().equals("com.oplus.view.ViewRootManager")) {
                return true;
            }
        }
        return false;
    }

    private static void wrapItemClickListener(Object container) throws Exception {
        Object popupListWindow = readPopupListWindow(container);
        if (popupListWindow == null) {
            return;
        }
        Field clickField = resolveClickListenerField(popupListWindow.getClass());
        if (clickField == null) {
            return;
        }
        Object current = clickField.get(popupListWindow);
        if (!(current instanceof AdapterView.OnItemClickListener)) {
            return;
        }
        AdapterView.OnItemClickListener original = (AdapterView.OnItemClickListener) current;
        if (WRAPPED_LISTENERS.containsKey(original)) {
            return;
        }

        AdapterView.OnItemClickListener wrapped = (parent, view, position, id) -> {
            SloganRule rule = ACTIVE_SLOGAN_RULES.get(container);
            if (rule != null) {
                if (position == 0) {
                    handleSloganClick(container, view, rule);
                    return;
                }
                original.onItemClick(parent, view, position - 1, id);
                return;
            }
            original.onItemClick(parent, view, position, id);
        };
        WRAPPED_LISTENERS.put(wrapped, Boolean.TRUE);
        clickField.set(popupListWindow, wrapped);
    }

    private static void handleSloganClick(Object container, View clickedView, SloganRule rule) {
        boolean backInjected = LauncherSloganModule.injectFastBackKey();
        if (!backInjected) {
            closePopupContainer(container);
        } else if (clickedView != null) {
            clickedView.postDelayed(() -> closePopupContainer(container), 48L);
        } else {
            closePopupContainer(container);
        }
        String message = rule.getToastMessage();
        if (!message.isEmpty()) {
            Context context = resolveContainerContext(container);
            if (context == null && clickedView != null) {
                context = clickedView.getContext();
            }
            if (context != null) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private static void closePopupContainer(Object container) {
        try {
            Method dismiss = LauncherSloganModule.findMethod(
                    container.getClass(), "dismissPopupWindow");
            if (dismiss != null) {
                dismiss.invoke(container);
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method close = LauncherSloganModule.findMethod(container.getClass(), "animateClose");
            if (close != null) {
                close.invoke(container);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void cleanupPopupState(Object container) {
        ACTIVE_SLOGAN_RULES.remove(container);
        Object popupListWindow = readPopupListWindow(container);
        if (popupListWindow == null) {
            return;
        }
        Object adapter = readAdapter(popupListWindow);
        if (adapter != null) {
            MANAGED_ADAPTERS.remove(adapter);
        }
        Object mainPanel = readFieldValue(popupListWindow, resolveMainPanelField(popupListWindow.getClass()));
        if (mainPanel instanceof View) {
            TRANSLUCENT_PANELS.remove(mainPanel);
            LauncherSloganModule.clearAppliedPanelBackground((View) mainPanel);
        }
        Object subPanel = readFieldValue(popupListWindow, resolveSubPanelField(popupListWindow.getClass()));
        if (subPanel instanceof View) {
            TRANSLUCENT_PANELS.remove(subPanel);
            LauncherSloganModule.clearAppliedPanelBackground((View) subPanel);
        }
    }

    private static SloganRowViews buildPopupListSloganRow(
            Context context,
            SloganRule rule,
            boolean compact,
            boolean visualComfort,
            boolean translucent) {
        LinearLayout row = new LinearLayout(context);
        row.setTag(LauncherSloganModule.ROW_TAG);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row.setClickable(false);
        row.setFocusable(false);
        row.setContentDescription(LauncherSloganModule.contentDescription(rule));
        row.setBackgroundColor(Color.TRANSPARENT);

        boolean darkMode = PopupThemeHelper.isDarkMode(context);
        int primaryColor = PopupThemeHelper.resolvePrimaryTextColor(context, darkMode);
        int subtitleColor = PopupThemeHelper.resolveSubtitleTextColor(
                context, darkMode, primaryColor);

        int horizontalStart = LauncherSloganModule.dp(context,
                compact ? LauncherSloganModule.IPHONE_ICON_START_DP : NORMAL_HORIZONTAL_PADDING_DP);
        int horizontalEnd = LauncherSloganModule.dp(context,
                compact ? LauncherSloganModule.IPHONE_TEXT_END_DP : NORMAL_HORIZONTAL_PADDING_DP);
        int iconSize = LauncherSloganModule.dp(context,
                compact ? LauncherSloganModule.IPHONE_SYSTEM_ICON_DP : NORMAL_ICON_DP);
        int iconGap = LauncherSloganModule.dp(context, compact
                ? (LauncherSloganModule.IPHONE_TEXT_START_DP
                        - LauncherSloganModule.IPHONE_ICON_START_DP
                        - LauncherSloganModule.IPHONE_SYSTEM_ICON_DP)
                : NORMAL_ICON_GAP_DP);

        ImageView icon = new ImageView(context);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconParams.gravity = visualComfort && compact ? Gravity.TOP : Gravity.CENTER_VERTICAL;
        iconParams.setMarginEnd(iconGap);
        icon.setLayoutParams(iconParams);
        icon.setBackground(LauncherSloganModule.smallCircle(
                context, primaryColor, LauncherSloganModule.SLOGAN_MARKER_INSET_DP));
        row.addView(icon);

        TextView text = new TextView(context);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(0f, 1f);
        text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        text.setTextColor(primaryColor);
        text.setSingleLine(false);
        text.setHorizontallyScrolling(false);
        text.setMaxLines(Integer.MAX_VALUE);
        text.setEllipsize(null);
        text.setContentDescription(LauncherSloganModule.contentDescription(rule));

        int availableTextWidth;
        if (compact) {
            LauncherSloganModule.configureMenuText(text, rule, true, subtitleColor);
            availableTextWidth = LauncherSloganModule.dp(context,
                    LauncherSloganModule.IPHONE_MENU_WIDTH_DP
                            - LauncherSloganModule.IPHONE_TEXT_START_DP
                            - LauncherSloganModule.IPHONE_TEXT_END_DP
                            - COMPACT_TEXT_END_EXTRA_DP);
        } else {
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, NORMAL_TEXT_SP);
            availableTextWidth = Math.max(1,
                    LauncherSloganModule.dp(context, NORMAL_MENU_WIDTH_DP)
                            - horizontalStart - iconSize - iconGap - horizontalEnd);
            String title = LauncherSloganModule.wrapByVisualWidth(
                    rule.getTitle(), text.getPaint(), availableTextWidth);
            String subtitle = LauncherSloganModule.wrapByVisualWidth(
                    rule.getSubtitle(), LauncherSloganModule.subtitlePaint(text), availableTextWidth);
            text.setText(LauncherSloganModule.menuText(title, subtitle, subtitleColor));
        }

        int topPadding = LauncherSloganModule.dp(context, compact
                ? LauncherSloganModule.IPHONE_SLOGAN_TOP_PADDING_DP
                : NORMAL_VERTICAL_PADDING_DP);
        int bottomPadding = LauncherSloganModule.dp(context, compact
                ? LauncherSloganModule.IPHONE_SLOGAN_BOTTOM_PADDING_DP
                : NORMAL_VERTICAL_PADDING_DP);

        if (compact) {
            int computedHeight = computeCompactSloganRowHeight(
                    context, text, availableTextWidth, topPadding, bottomPadding, visualComfort);
            if (visualComfort) {
                int uncomfortHeight = computeCompactSloganRowHeight(
                        context, text, availableTextWidth, topPadding, bottomPadding, false);
                bottomPadding = 0;
                row.setMinimumHeight(computedHeight);
                LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                textParams.gravity = Gravity.TOP;
                text.setGravity(Gravity.START | Gravity.TOP);
                text.setLayoutParams(textParams);
                topPadding = computeVisualComfortTopPadding(
                        context, text, availableTextWidth, topPadding);
                iconParams.topMargin = Math.max(0, (uncomfortHeight - iconSize) / 2 - topPadding);
                icon.setLayoutParams(iconParams);
            } else {
                row.setMinimumHeight(computedHeight);
                LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                textParams.gravity = Gravity.CENTER_VERTICAL;
                text.setLayoutParams(textParams);
            }
        } else {
            row.setMinimumHeight(LauncherSloganModule.dp(context, 48));
            LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textParams.gravity = Gravity.CENTER_VERTICAL;
            text.setLayoutParams(textParams);
        }

        row.setPaddingRelative(horizontalStart, topPadding, horizontalEnd, bottomPadding);
        row.addView(text);
        if (translucent) {
            applyCustomRippleForeground(row);
        }
        return new SloganRowViews(row, text, icon);
    }

    private static int computeCompactSloganRowHeight(
            Context context,
            TextView sloganText,
            int availableTextWidth,
            int topPadding,
            int bottomPadding,
            boolean visualComfort) {
        sloganText.measure(
                View.MeasureSpec.makeMeasureSpec(availableTextWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        Layout layout = sloganText.getLayout();
        int layoutHeight = layout == null ? sloganText.getMeasuredHeight() : layout.getHeight();
        int minRowHeight = LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_SINGLE_ROW_DP);
        int baseHeight = Math.max(minRowHeight, layoutHeight + topPadding + bottomPadding);
        if (!visualComfort || layout == null || layout.getLineCount() <= 0) {
            return baseHeight;
        }
        int sloganContentTop = Math.max(topPadding, (baseHeight - layoutHeight) / 2);
        int lastInkBottom = LauncherSloganModule.lineInkBottom(
                sloganText, layout, layout.getLineCount() - 1);
        int nativeBottomSpace = LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_NATIVE_VERTICAL_PADDING_DP);
        int allowance = Math.max(1, Math.round(context.getResources().getDisplayMetrics().density
                * LauncherSloganModule.VISUAL_COMFORT_RASTER_EDGE_ALLOWANCE_DP));
        int originalGap = Math.max(0,
                (baseHeight - sloganContentTop - lastInkBottom) + nativeBottomSpace + allowance);
        int targetGap = Math.round(originalGap * LauncherSloganModule.VISUAL_COMFORT_GAP_SCALE);
        int requestedCut = Math.max(0, originalGap - targetGap);
        int minSafeHeight = sloganContentTop + layout.getLineBottom(layout.getLineCount() - 1);
        return Math.max(minSafeHeight, baseHeight - requestedCut);
    }

    private static int computeVisualComfortTopPadding(
            Context context,
            TextView sloganText,
            int availableTextWidth,
            int defaultTopPadding) {
        sloganText.measure(
                View.MeasureSpec.makeMeasureSpec(availableTextWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        Layout layout = sloganText.getLayout();
        int layoutHeight = layout == null ? sloganText.getMeasuredHeight() : layout.getHeight();
        int minRowHeight = LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_SINGLE_ROW_DP);
        int defaultBottom = LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_SLOGAN_BOTTOM_PADDING_DP);
        int baseHeight = Math.max(minRowHeight,
                layoutHeight + defaultTopPadding + defaultBottom);
        return Math.max(defaultTopPadding, (baseHeight - layoutHeight) / 2);
    }

    private static void styleBoundViewHolder(
            Object viewHolder, int adapterPosition, PopupStyleConfig config) {
        Object itemViewObj = LauncherSloganModule.readFieldUnchecked(viewHolder, "itemView");
        if (!(itemViewObj instanceof View)) {
            return;
        }
        View itemView = (View) itemViewObj;
        Context context = itemView.getContext();

        if (!(itemView instanceof ViewGroup)) {
            if (config.compact) {
                ViewGroup.LayoutParams lp = itemView.getLayoutParams();
                if (lp != null) {
                    lp.height = 0;
                    itemView.setLayoutParams(lp);
                }
                itemView.setVisibility(View.GONE);
            }
            return;
        }

        if (itemView.findViewWithTag(LauncherSloganModule.ROW_TAG) != null) {
            itemView.setBackgroundColor(Color.TRANSPARENT);
            if (config.translucent) {
                applyCustomRippleForeground(itemView);
            }
            return;
        }

        int titleId = context.getResources().getIdentifier(
                "popup_list_window_item_title", "id", LauncherSloganModule.LAUNCHER_PACKAGE);
        int iconId = context.getResources().getIdentifier(
                "popup_list_window_item_icon", "id", LauncherSloganModule.LAUNCHER_PACKAGE);
        if (titleId == 0) {
            return;
        }
        View titleView = itemView.findViewById(titleId);
        if (!(titleView instanceof TextView)) {
            return;
        }
        TextView title = (TextView) titleView;
        syncSloganColorsFromNativeTitle(config, context, title);

        if (config.translucent) {
            itemView.setBackgroundColor(Color.TRANSPARENT);
            applyCustomRippleForeground(itemView);
        }

        if (!config.compact) {
            return;
        }

        int singleRow = LauncherSloganModule.dp(context, LauncherSloganModule.IPHONE_SINGLE_ROW_DP);
        int startPad = LauncherSloganModule.dp(context, LauncherSloganModule.IPHONE_ICON_START_DP);
        int endPad = LauncherSloganModule.dp(context, LauncherSloganModule.IPHONE_TEXT_END_DP);
        int verticalPad = LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_NATIVE_VERTICAL_PADDING_DP);
        itemView.setMinimumHeight(singleRow);
        itemView.setPaddingRelative(startPad, verticalPad, endPad, verticalPad);

        View iconView = iconId == 0 ? null : itemView.findViewById(iconId);
        if (iconView != null) {
            int iconDp = LauncherSloganModule.dp(
                    context, LauncherSloganModule.IPHONE_SYSTEM_ICON_DP);
            int iconGap = LauncherSloganModule.dp(context,
                    LauncherSloganModule.IPHONE_TEXT_START_DP
                            - LauncherSloganModule.IPHONE_ICON_START_DP
                            - LauncherSloganModule.IPHONE_SYSTEM_ICON_DP);
            ViewGroup.LayoutParams iconLp = iconView.getLayoutParams();
            if (iconLp != null) {
                iconLp.width = iconDp;
                iconLp.height = iconDp;
                if (iconLp instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) iconLp).setMarginEnd(iconGap);
                }
                iconView.setLayoutParams(iconLp);
            }
        }

        title.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, LauncherSloganModule.IPHONE_TEXT_SP);
        title.setIncludeFontPadding(false);
        title.setTranslationY(-LauncherSloganModule.dp(
                context, LauncherSloganModule.IPHONE_NATIVE_TEXT_OPTICAL_RAISE_DP));
    }

    /**
     * Reuses the actual neutral foreground color rendered on a native COUI menu item so the
     * injected slogan row matches dark/light OEM themes even if resource names change.
     */
    private static void syncSloganColorsFromNativeTitle(
            PopupStyleConfig config, Context context, TextView nativeTitle) {
        if (config.syncedNativeColor || config.sloganTextRef == null) {
            return;
        }
        TextView sloganText = config.sloganTextRef.get();
        if (sloganText == null) {
            return;
        }
        int nativeColor = nativeTitle.getCurrentTextColor();
        if (!PopupThemeHelper.isNeutralColor(nativeColor)) {
            return;
        }
        boolean darkMode = PopupThemeHelper.isDarkMode(context);
        if (config.translucent && !PopupThemeHelper.matchesForegroundPolarity(nativeColor, darkMode)) {
            return;
        }
        config.syncedNativeColor = true;
        if (sloganText.getCurrentTextColor() == nativeColor) {
            return;
        }
        sloganText.setTextColor(nativeColor);
        View sloganIcon = config.sloganIconRef == null ? null : config.sloganIconRef.get();
        if (sloganIcon != null) {
            sloganIcon.setBackground(LauncherSloganModule.smallCircle(
                    context, nativeColor, LauncherSloganModule.SLOGAN_MARKER_INSET_DP));
        }
        int subtitleColor = PopupThemeHelper.resolveSubtitleTextColor(
                context, darkMode, nativeColor);
        LauncherSloganModule.updateSubtitleColor(sloganText, subtitleColor);
    }

    private static void applyCustomRippleForeground(View row) {
        Context context = row.getContext();
        boolean darkMode = PopupThemeHelper.isDarkMode(context);
        Drawable applied = APPLIED_RIPPLE_FOREGROUNDS.get(row);
        Boolean appliedDark = APPLIED_RIPPLE_DARK_MODES.get(row);
        if (applied == null || appliedDark == null || appliedDark != darkMode) {
            Drawable mask = new ColorDrawable(Color.WHITE);
            applied = new RippleDrawable(
                    ColorStateList.valueOf(PopupThemeHelper.resolveRowRippleColor(context, darkMode)),
                    null,
                    mask);
            APPLIED_RIPPLE_FOREGROUNDS.put(row, applied);
            APPLIED_RIPPLE_DARK_MODES.put(row, darkMode);
        }
        if (row.getForeground() != applied) {
            row.setForeground(applied);
        }
    }

    private static Object createCustomPopupItem(View customView, int groupId) {
        if (cachedItemClass == null) {
            return null;
        }
        try {
            Object item = cachedItemClass.getDeclaredConstructor().newInstance();
            setIntFieldIfChanged(item, "a", -1);
            setIntFieldIfChanged(item, "b", groupId);
            setIntFieldIfChanged(item, "c", 2);
            setIntFieldIfChanged(item, "d", -1);
            setIntFieldIfChanged(item, "i", -1);
            setIntFieldIfChanged(item, "f", 7);
            LauncherSloganModule.writeField(item, "g", customView);
            LauncherSloganModule.writeField(item, "r", true);
            LauncherSloganModule.writeField(item, "s", true);
            return item;
        } catch (Throwable error) {
            Log.w(TAG, "Unable to construct custom PopupListItem", error);
            return null;
        }
    }

    private static boolean setIntFieldIfChanged(Object target, String name, int newValue) {
        try {
            Field f = target.getClass().getField(name);
            if (f.getType() == int.class && f.getInt(target) != newValue) {
                f.setInt(target, newValue);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void resolveModelTypes(Class<?> baseContainerClass, ClassLoader classLoader) {
        if (cachedItemClass != null) {
            return;
        }
        for (Method method : baseContainerClass.getDeclaredMethods()) {
            if ("convertDeepShortcutItem".equals(method.getName())) {
                cachedItemClass = method.getReturnType();
                break;
            }
        }
        if (cachedItemClass == null) {
            try {
                cachedItemClass = Class.forName("ej8", false, classLoader);
            } catch (Throwable ignored) {
            }
        }
    }

    private static Method findOnBindViewHolderMethod(Class<?> adapterClass) {
        for (Method method : adapterClass.getDeclaredMethods()) {
            if ("onBindViewHolder".equals(method.getName())) {
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 2 && params[1] == int.class && !params[0].equals(Object.class)) {
                    return method;
                }
            }
        }
        return null;
    }

    private static Object readPopupListWindow(Object container) {
        return LauncherSloganModule.readFieldUnchecked(container, "mPopupListWindow");
    }

    @SuppressWarnings("rawtypes")
    private static List readPopupItemList(Object popupListWindow) {
        try {
            if (cachedListField == null) {
                cachedListField = popupListWindow.getClass().getField("n");
                cachedListField.setAccessible(true);
            }
            Object value = cachedListField.get(popupListWindow);
            return value instanceof List ? (List) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method resolveSetItemListMethod(Class<?> windowType) {
        if (cachedSetItemListMethod != null) {
            return cachedSetItemListMethod;
        }
        try {
            cachedSetItemListMethod = LauncherSloganModule.findMethod(
                    windowType, "E", List.class);
        } catch (Throwable ignored) {
        }
        return cachedSetItemListMethod;
    }

    private static Field resolveCustomWidthField(Class<?> windowType) {
        if (cachedCustomWidthField == null) {
            try {
                cachedCustomWidthField = findFieldInHierarchy(windowType, "M");
                if (cachedCustomWidthField != null) {
                    cachedCustomWidthField.setAccessible(true);
                }
            } catch (Throwable ignored) {
            }
        }
        return cachedCustomWidthField;
    }

    private static Field resolveAdapterField(Class<?> windowType) {
        if (cachedAdapterField == null) {
            cachedAdapterField = findFieldInHierarchy(windowType, "x");
            if (cachedAdapterField != null) {
                cachedAdapterField.setAccessible(true);
            }
        }
        return cachedAdapterField;
    }

    private static Object readAdapter(Object popupListWindow) {
        try {
            Field f = resolveAdapterField(popupListWindow.getClass());
            return f == null ? null : f.get(popupListWindow);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field resolveClickListenerField(Class<?> windowType) {
        if (cachedClickListenerField == null) {
            cachedClickListenerField = findFieldInHierarchy(windowType, "E");
            if (cachedClickListenerField != null) {
                cachedClickListenerField.setAccessible(true);
            }
        }
        return cachedClickListenerField;
    }

    private static Field resolveMainPanelField(Class<?> windowType) {
        if (cachedMainPanelField == null) {
            cachedMainPanelField = findFieldInHierarchy(windowType, "q");
            if (cachedMainPanelField != null) {
                cachedMainPanelField.setAccessible(true);
            }
        }
        return cachedMainPanelField;
    }

    private static Field resolveSubPanelField(Class<?> windowType) {
        if (cachedSubPanelField == null) {
            cachedSubPanelField = findFieldInHierarchy(windowType, "r");
            if (cachedSubPanelField != null) {
                cachedSubPanelField.setAccessible(true);
            }
        }
        return cachedSubPanelField;
    }

    private static Field resolveMainRecyclerField(Class<?> windowType) {
        if (cachedMainRecyclerField == null) {
            cachedMainRecyclerField = findFieldInHierarchy(windowType, "v");
            if (cachedMainRecyclerField != null) {
                cachedMainRecyclerField.setAccessible(true);
            }
        }
        return cachedMainRecyclerField;
    }

    private static Field resolveSubRecyclerField(Class<?> windowType) {
        if (cachedSubRecyclerField == null) {
            cachedSubRecyclerField = findFieldInHierarchy(windowType, "w");
            if (cachedSubRecyclerField != null) {
                cachedSubRecyclerField.setAccessible(true);
            }
        }
        return cachedSubRecyclerField;
    }

    private static Object readFieldValue(Object target, Field field) {
        if (target == null || field == null) {
            return null;
        }
        try {
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findFieldInHierarchy(Class<?> type, String name) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static View resolveLongPressedView(Object presenter) {
        if (presenter == null) {
            return null;
        }
        Object longPressed = LauncherSloganModule.readFieldUnchecked(presenter, "mLongPressedView");
        if (longPressed instanceof View) {
            return (View) longPressed;
        }
        Object originalIcon = LauncherSloganModule.readFieldUnchecked(presenter, "mOriginalIcon");
        return originalIcon instanceof View ? (View) originalIcon : null;
    }

    private static Context resolveContainerContext(Object container) {
        try {
            Method itemCtx = LauncherSloganModule.findMethod(
                    container.getClass(), "popupItemContext");
            if (itemCtx != null) {
                Object result = itemCtx.invoke(container);
                if (result instanceof Context) {
                    return (Context) result;
                }
            }
        } catch (Throwable ignored) {
        }
        Object presenter = LauncherSloganModule.readFieldUnchecked(container, "mPresenter");
        return resolvePresenterContext(presenter);
    }

    private static Context resolvePresenterContext(Object presenter) {
        if (presenter == null) {
            return LauncherSloganModule.launcherApplicationContext();
        }
        Object ctx = LauncherSloganModule.readFieldUnchecked(presenter, "mLauncher");
        if (ctx instanceof Context) {
            return (Context) ctx;
        }
        ctx = LauncherSloganModule.readFieldUnchecked(presenter, "mActivityContext");
        if (ctx instanceof Context) {
            return (Context) ctx;
        }
        return LauncherSloganModule.launcherApplicationContext();
    }

    private static final class SloganRowViews {
        final View row;
        final TextView text;
        final View icon;

        SloganRowViews(View row, TextView text, View icon) {
            this.row = row;
            this.text = text;
            this.icon = icon;
        }
    }

    private static final class PopupStyleConfig {
        final boolean compact;
        final boolean translucent;
        final boolean visualComfort;
        final boolean hasSlogan;
        final WeakReference<TextView> sloganTextRef;
        final WeakReference<View> sloganIconRef;
        boolean syncedNativeColor;

        PopupStyleConfig(
                boolean compact,
                boolean translucent,
                boolean visualComfort,
                boolean hasSlogan,
                TextView sloganText,
                View sloganIcon) {
            this.compact = compact;
            this.translucent = translucent;
            this.visualComfort = visualComfort;
            this.hasSlogan = hasSlogan;
            this.sloganTextRef = sloganText == null ? null : new WeakReference<>(sloganText);
            this.sloganIconRef = sloganIcon == null ? null : new WeakReference<>(sloganIcon);
        }
    }
}
