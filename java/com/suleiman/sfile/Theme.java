package com.suleiman.sfile;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;

/**
 * Sfile's look, taken straight from the logo: near-black navy ground, deep blue
 * panels, ice-blue text, a bright blue for actions and the logo's amber for accents.
 */
final class Theme {

    private Theme() { }

    static boolean isLight(String t) { return "light".equals(t); }

    static int bg(boolean l)      { return Color.parseColor(l ? "#EDF2FB" : "#05081A"); }
    static int card(boolean l)    { return Color.parseColor(l ? "#FFFFFF" : "#0B1430"); }
    static int card2(boolean l)   { return Color.parseColor(l ? "#E3EAF8" : "#101C42"); }
    static int fg(boolean l)      { return Color.parseColor(l ? "#0A1230" : "#DAE6FC"); }
    static int sub(boolean l)     { return Color.parseColor(l ? "#586A8E" : "#8DA2C8"); }
    static int accent(boolean l)  { return Color.parseColor(l ? "#0B49C4" : "#3E93FF"); }
    static int accent2(boolean l) { return Color.parseColor(l ? "#B45C00" : "#FBA214"); }
    static int path(boolean l)    { return Color.parseColor(l ? "#0B49C4" : "#9CC2FF"); }
    static int line(boolean l)    { return Color.parseColor(l ? "#D3DEF2" : "#1C2B57"); }
    static int barBg(boolean l)   { return Color.parseColor(l ? "#DCE5F5" : "#16234B"); }
    static int logoBg(boolean l)  { return Color.parseColor(l ? "#0D132F" : "#0D132F"); }

    /** Named accent palettes: { normal, onDark } pairs. */
    static int[] accentFor(String key, boolean light) {
        if ("ice".equals(key))    return new int[]{ Color.parseColor("#0277BD"), Color.parseColor("#7FD4FF") };
        if ("amber".equals(key))  return new int[]{ Color.parseColor("#8A5000"), Color.parseColor("#FBA214") };
        if ("mint".equals(key))   return new int[]{ Color.parseColor("#00695C"), Color.parseColor("#43D9A3") };
        if ("violet".equals(key)) return new int[]{ Color.parseColor("#4527A0"), Color.parseColor("#A78BFA") };
        return new int[]{ Color.parseColor("#0B49C4"), Color.parseColor("#3E93FF") }; // blue, from the logo
    }

    /** Interface density multiplier. */
    static float densityScale(String key) {
        if ("compact".equals(key)) return 0.88f;
        if ("roomy".equals(key))   return 1.14f;
        return 1f;
    }

    /** Shrink-and-grow press feedback for cards and rows. */
    static void press(View v) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    break;
            }
            return false; // never consume: clicks still work
        });
    }

    /** Rounded gradient panel for the hero storage card. */
    static GradientDrawable hero(Context c, boolean light) {
        GradientDrawable d = new GradientDrawable();
        d.setOrientation(GradientDrawable.Orientation.TL_BR);
        if (light) {
            d.setColors(new int[]{ Color.parseColor("#FFFFFF"), Color.parseColor("#DCE8FF") });
        } else {
            d.setColors(new int[]{ Color.parseColor("#101C42"), Color.parseColor("#0B1430") });
        }
        d.setCornerRadius(dp(c, 20));
        d.setStroke(Math.max(1, dp(c, 1)), line(light));
        return d;
    }

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics());
    }

    /** Solid rounded panel. */
    static GradientDrawable box(Context c, int fill, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    /** Rounded panel with a hairline edge, the way the logo is framed. */
    static GradientDrawable box(Context c, int fill, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable d = box(c, fill, radiusDp);
        d.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return d;
    }

    /** Pill-shaped chip, used for buttons and the path bar. */
    static GradientDrawable pill(Context c, int fill, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(c, 24));
        if (strokeColor != 0) d.setStroke(Math.max(1, dp(c, 1)), strokeColor);
        return d;
    }

    /** Accent-tinted version of a colour, for selection highlights. */
    static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | ((a & 0xFF) << 24);
    }
}
