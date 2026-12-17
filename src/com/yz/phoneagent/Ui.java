package com.yz.phoneagent;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

/** 共用的顏色與小元件，讓 App 畫面和懸浮按鈕長得一致。 */
final class Ui {
    static final int BG = 0xFF0E1014, CARD = 0xFF191C23, FIELD = 0xFF12141A, LINE = 0xFF2B303B;
    static final int TEXT = 0xFFF2F3F5, SUB = 0xFF9AA0AC, HINT = 0xFF5E6470;
    static final int ACCENT = 0xFF7C5CFF, OK = 0xFF34C77B, BAD = 0xFFFF5D5D, WARN = 0xFFFFB020;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable round(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static GradientDrawable outline(Context c, int fill, int line, float radiusDp) {
        GradientDrawable g = round(c, fill, radiusDp);
        g.setStroke(dp(c, 1), line);
        return g;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    static Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    /** 實心按鈕。 */
    static TextView button(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 15, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 16), dp(c, 13), dp(c, 16), dp(c, 13));
        t.setBackground(ripple(round(c, bg, 14)));
        t.setClickable(true);
        return t;
    }

    /** 外框按鈕。 */
    static TextView ghost(Context c, String s) {
        TextView t = button(c, s, 0, TEXT);
        t.setBackground(ripple(outline(c, FIELD, LINE, 14)));
        return t;
    }

    private Ui() {}
}
