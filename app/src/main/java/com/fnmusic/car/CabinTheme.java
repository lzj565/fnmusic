package com.fnmusic.car;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;

/**
 * Defines flat automotive HMI Dark and Light color themes, system night-mode following,
 * and API 19-compatible drawables with zero glow borders or blur effects.
 */
enum CabinTheme {
    DARK(
            "深色主题", "夜间驾驶",
            0xff101216, 0xff191d24, 0xff1d2128, 0xff242932, 0xffb3bcc8,
            0xff242830, 0xff35d46f, 0xff10291a, 0xff1b3225,
            0xff282e38, 0xff171a20, 0xff1d4b30, 0xff29b85c, 0xff393f49,
            0xfff4f5f7, 0xff929ba8, 0xff626b79,
            0xffb9bec8, 0xff777e8a, 0xff737c8a,
            0xff1d2128, 0xff626b79
    ),
    LIGHT(
            "浅色主题", "白天驾驶",
            0xfff1f2f4, 0xffffffff, 0xffe5e7eb, 0xff191e25, 0xffb3bcc8,
            0xffdfe2e6, 0xff16a34a, 0xffffffff, 0xffdcefe2,
            0xffd5d9e0, 0xffe9ecef, 0xff9ad4b0, 0xff15803d, 0xffdfe2e6,
            0xff191e25, 0xff697380, 0xff929ba6,
            0xff525b68, 0xff777e8a, 0xff7c8592,
            0xffe5e7eb, 0xff697380
    );

    enum Mode {
        FOLLOW_SYSTEM("跟随系统", "随车机夜间模式切换"),
        DARK("始终深色", "夜间驾驶"),
        LIGHT("始终浅色", "白天驾驶");

        final String title;
        final String subtitle;

        Mode(String title, String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private static final String PREF_KEY = "ui_theme";
    private static final String PREF_MODE = "ui_theme_mode";

    final String title;
    final String subtitle;
    final int background;
    final int playerBackground;
    final int componentBackground;
    final int controlBarBackground;
    final int controlBarIcon;
    final int divider;
    final int accent;
    final int accentText;
    final int selectedRowBackground;
    final int pressed;
    final int disabled;
    final int disabledAccent;
    final int accentPressed;
    final int progressTrack;
    final int textPrimary;
    final int textSecondary;
    final int textMuted;
    final int navUnselectedText;
    final int moreIconColor;
    final int lyricCreditColor;
    final int placeholderSurface;
    final int placeholderNote;

    CabinTheme(String title, String subtitle,
            int background, int playerBackground, int componentBackground,
            int controlBarBackground, int controlBarIcon,
            int divider, int accent, int accentText, int selectedRowBackground,
            int pressed, int disabled, int disabledAccent, int accentPressed, int progressTrack,
            int textPrimary, int textSecondary, int textMuted,
            int navUnselectedText, int moreIconColor, int lyricCreditColor,
            int placeholderSurface, int placeholderNote) {
        this.title = title;
        this.subtitle = subtitle;
        this.background = background;
        this.playerBackground = playerBackground;
        this.componentBackground = componentBackground;
        this.controlBarBackground = controlBarBackground;
        this.controlBarIcon = controlBarIcon;
        this.divider = divider;
        this.accent = accent;
        this.accentText = accentText;
        this.selectedRowBackground = selectedRowBackground;
        this.pressed = pressed;
        this.disabled = disabled;
        this.disabledAccent = disabledAccent;
        this.accentPressed = accentPressed;
        this.progressTrack = progressTrack;
        this.textPrimary = textPrimary;
        this.textSecondary = textSecondary;
        this.textMuted = textMuted;
        this.navUnselectedText = navUnselectedText;
        this.moreIconColor = moreIconColor;
        this.lyricCreditColor = lyricCreditColor;
        this.placeholderSurface = placeholderSurface;
        this.placeholderNote = placeholderNote;
    }

    static CabinTheme read(SharedPreferences prefs) {
        String saved = prefs.getString(PREF_KEY, "");
        for (CabinTheme theme : values()) {
            if (theme.name().equals(saved)) return theme;
        }
        return DARK;
    }

    void save(SharedPreferences prefs) {
        prefs.edit().putString(PREF_KEY, name()).apply();
    }

    static Mode readMode(SharedPreferences prefs) {
        String saved = prefs.getString(PREF_MODE, "");
        for (Mode mode : Mode.values()) {
            if (mode.name().equals(saved)) return mode;
        }
        if (LIGHT.name().equals(prefs.getString(PREF_KEY, ""))) return Mode.LIGHT;
        return Mode.DARK;
    }

    static void saveMode(SharedPreferences prefs, Mode mode) {
        prefs.edit().putString(PREF_MODE, mode.name()).apply();
        if (mode == Mode.DARK || mode == Mode.LIGHT) {
            prefs.edit().putString(PREF_KEY, mode.name()).apply();
        }
    }

    static boolean isSystemNight(Configuration config) {
        return config != null && (config.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static CabinTheme resolve(SharedPreferences prefs, Configuration config) {
        return resolve(readMode(prefs), isSystemNight(config));
    }

    static CabinTheme resolve(Mode mode, boolean systemNight) {
        switch (mode) {
            case LIGHT:
                return LIGHT;
            case FOLLOW_SYSTEM:
                return systemNight ? DARK : LIGHT;
            case DARK:
            default:
                return DARK;
        }
    }

    int controlAccent() {
        return DARK.accent;
    }

    int controlAccentText() {
        return DARK.accentText;
    }

    Drawable immersiveBackground(Context context) {
        float radius = context.getResources().getDimension(R.dimen.panel_radius);
        if (this == LIGHT) return solid(playerBackground, radius);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff11151c, 0xff191b2b, 0xff282238});
        background.setCornerRadius(radius);
        return background;
    }

    Drawable playerPanelBackground(Context context) {
        float radius = context.getResources().getDimension(R.dimen.panel_radius);
        return solid(playerBackground, radius);
    }

    Drawable controlBarBackground(Context context) {
        float radius = context.getResources().getDimension(R.dimen.control_bar_radius);
        return solid(controlBarBackground, radius);
    }

    Drawable searchPillBackground(Context context) {
        Resources res = context.getResources();
        float radius = res.getDimension(R.dimen.capsule_radius);
        int inset = res.getDimensionPixelOffset(R.dimen.nav_vertical_inset);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, inset(solid(pressed, radius), inset));
        states.addState(new int[]{android.R.attr.state_focused}, inset(solid(pressed, radius), inset));
        states.addState(new int[0], inset(solid(componentBackground, radius), inset));
        return states;
    }

    Drawable navCapsuleSelector(Context context) {
        Resources res = context.getResources();
        float radius = res.getDimension(R.dimen.capsule_radius);
        int inset = res.getDimensionPixelOffset(R.dimen.nav_vertical_inset);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected, android.R.attr.state_pressed},
                inset(solid(DARK.accentPressed, radius), inset));
        states.addState(new int[]{android.R.attr.state_selected},
                inset(solid(controlAccent(), radius), inset));
        states.addState(new int[]{android.R.attr.state_pressed}, inset(solid(pressed, radius), inset));
        states.addState(new int[]{android.R.attr.state_focused}, inset(solid(pressed, radius), inset));
        states.addState(new int[0], inset(solid(componentBackground, radius), inset));
        return states;
    }

    Drawable libraryNavBackground(Context context) {
        return solid(playerBackground, context.getResources().getDimension(R.dimen.capsule_radius));
    }

    Drawable libraryTabSelector(Context context) {
        Resources res = context.getResources();
        float radius = res.getDimension(R.dimen.capsule_radius);
        int inset = res.getDimensionPixelOffset(R.dimen.nav_vertical_inset);
        int stroke = res.getDimensionPixelSize(R.dimen.stroke);
        GradientDrawable selectedFocused = solid(controlAccent(), radius);
        selectedFocused.setStroke(stroke, controlAccentText());
        GradientDrawable focused = solid(pressed, radius);
        focused.setStroke(stroke, navUnselectedText);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected, android.R.attr.state_pressed},
                inset(solid(DARK.accentPressed, radius), inset));
        states.addState(new int[]{android.R.attr.state_selected, android.R.attr.state_focused},
                inset(selectedFocused, inset));
        states.addState(new int[]{android.R.attr.state_selected}, inset(solid(controlAccent(), radius), inset));
        states.addState(new int[]{android.R.attr.state_pressed}, inset(solid(pressed, radius), inset));
        states.addState(new int[]{android.R.attr.state_focused}, inset(focused, inset));
        states.addState(new int[0], inset(new ColorDrawable(Color.TRANSPARENT), inset));
        return states;
    }

    Drawable buttonSelector(Context context) {
        float radius = context.getResources().getDimension(R.dimen.card_radius);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(disabled, radius));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(pressed, radius));
        states.addState(new int[]{android.R.attr.state_focused}, solid(pressed, radius));
        states.addState(new int[0], solid(componentBackground, radius));
        return states;
    }

    Drawable transparentTextButtonSelector(Context context) {
        float radius = context.getResources().getDimension(R.dimen.card_radius);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, new ColorDrawable(Color.TRANSPARENT));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(pressed, radius));
        states.addState(new int[]{android.R.attr.state_focused}, solid(pressed, radius));
        states.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    Drawable primaryButtonSelector(Context context) {
        float radius = context.getResources().getDimension(R.dimen.card_radius);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, solid(disabledAccent, radius));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(accentPressed, radius));
        states.addState(new int[]{android.R.attr.state_focused}, solid(accentPressed, radius));
        states.addState(new int[0], solid(accent, radius));
        return states;
    }

    Drawable circularPlaySelector() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, oval(disabledAccent));
        states.addState(new int[]{android.R.attr.state_pressed}, oval(DARK.accentPressed));
        states.addState(new int[]{android.R.attr.state_focused}, oval(DARK.accentPressed));
        states.addState(new int[0], oval(controlAccent()));
        return states;
    }

    Drawable flatCircleButtonSelector() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, oval(pressed));
        states.addState(new int[]{android.R.attr.state_focused}, oval(pressed));
        states.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    Drawable controlBarCircleSelector() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, oval(0x28ffffff));
        states.addState(new int[]{android.R.attr.state_focused}, oval(0x28ffffff));
        states.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    Drawable songRowSelector(Context context) {
        float radius = context.getResources().getDimension(R.dimen.card_radius);
        StateListDrawable states = new StateListDrawable();
        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int selected = landscape ? (this == DARK ? 0x1effffff : 0x12000000) : selectedRowBackground;
        states.addState(new int[]{android.R.attr.state_activated}, solid(selected, radius));
        states.addState(new int[]{android.R.attr.state_pressed}, solid(pressed, radius));
        states.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    Drawable gridCardSelector(Context context) {
        float radius = context.getResources().getDimension(R.dimen.card_radius);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, solid(pressed, radius));
        states.addState(new int[]{android.R.attr.state_focused}, solid(pressed, radius));
        states.addState(new int[0], solid(componentBackground, radius));
        return states;
    }

    Drawable badgeBackground(Context context) {
        float radius = context.getResources().getDimension(R.dimen.cover_radius);
        return solid(componentBackground, radius);
    }

    Drawable progressDrawable(int thickness, int color) {
        float radius = thickness / 2f;

        GradientDrawable track = new GradientDrawable();
        track.setColor(progressTrack);
        track.setCornerRadius(radius);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(radius);

        ClipDrawable clip = new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{track, clip}) {
            @Override protected void onBoundsChange(android.graphics.Rect bounds) {
                // Keep the visible rail centered inside the larger native SeekBar bounds.
                int height = Math.min(thickness, bounds.height());
                int top = bounds.top + (bounds.height() - height) / 2;
                super.onBoundsChange(new android.graphics.Rect(bounds.left, top, bounds.right, top + height));
            }
        };
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    Drawable thumbDrawable(int size, int color) {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(size, size);
        thumb.setColor(color);
        return thumb;
    }

    private static Drawable inset(Drawable drawable, int verticalPx) {
        return new InsetDrawable(drawable, 0, verticalPx, 0, verticalPx);
    }

    private static GradientDrawable solid(int color, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        return shape;
    }

    private static GradientDrawable oval(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }
}
