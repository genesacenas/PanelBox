package com.bainamigo.panelbox;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.TextView;

import java.util.Locale;

/** Colours and tiny view helpers shared by the whole app. */
final class Ui {
    static final int BG = 0xFF0B0E14;
    static final int CARD = 0xFF141A24;
    static final int CARD2 = 0xFF1F2837;
    static final int TEXT = 0xFFE8EDF5;
    static final int DIM = 0xFF7C889C;

    static final int CYAN = 0xFF22D3EE;
    static final int GREEN = 0xFF34D399;
    static final int PURPLE = 0xFFA78BFA;
    static final int ORANGE = 0xFFFB923C;
    static final int RED = 0xFFF87171;
    static final int PINK = 0xFFF472B6;
    static final int YELLOW = 0xFFFACC15;
    static final int BLUE = 0xFF60A5FA;

    static final int[] PALETTE = {CYAN, GREEN, PURPLE, ORANGE, PINK, BLUE, YELLOW, RED};

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable box(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static TextView label(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** 1234 -> 1.2k, 2500000 -> 2.5M */
    static String compact(long n) {
        if (n >= 1000000L) return String.format(Locale.US, "%.1fM", n / 1000000.0);
        if (n >= 1000L) return String.format(Locale.US, "%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    static String ago(long sec) {
        if (sec < 5) return "just now";
        if (sec < 60) return sec + "s ago";
        if (sec < 3600) return (sec / 60) + " min ago";
        if (sec < 86400) return (sec / 3600) + " h ago";
        return (sec / 86400) + " d ago";
    }
}
