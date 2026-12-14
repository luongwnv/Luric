package com.example.akplayer.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class Ui {
    private final Context context;

    public Ui(Context context) {
        this.context = context;
    }

    public Context context() {
        return context;
    }

    public int dp(float n) {
        return (int) (context.getResources().getDisplayMetrics().density * n + .5f);
    }

    public TextView text(String s, int size, int color) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    public TextView button(String s, int size, Runnable action) {
        TextView t = text(s, size, Palette.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> action.run());
        return t;
    }

    public GradientDrawable shape(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    public GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    public LinearLayout column() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public LinearLayout row() {
        LinearLayout l = new LinearLayout(context);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public void add(LinearLayout p, View v, int w, int h) {
        p.addView(v, new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h)));
    }

    public void weighted(LinearLayout p, View v) {
        p.addView(v, new LinearLayout.LayoutParams(0, -1, 1));
    }

    public void divider(LinearLayout p) {
        View v = new View(context);
        v.setBackgroundColor(Palette.LINE);
        p.addView(v, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    public android.graphics.drawable.Drawable pressable() {
        android.graphics.drawable.StateListDrawable d = new android.graphics.drawable.StateListDrawable();
        d.setExitFadeDuration(180);
        d.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(0x1affffff));
        d.addState(new int[]{android.R.attr.state_focused}, new ColorDrawable(0x12ffffff));
        d.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return d;
    }

    public static void marquee(TextView v) {
        v.setSelected(true);
        v.post(() -> {
            v.setSelected(false);
            v.setSelected(true);
        });
    }

    public static void setIfChanged(TextView v, CharSequence text) {
        if (!TextUtils.equals(v.getText(), text)) v.setText(text);
    }

    public PlayerIcon icon(String name, boolean active, Runnable click, String label) {
        return new PlayerIcon(context, name, active ? Palette.PLAYER_TEXT : Palette.PLAYER_DIM, click, label);
    }

    public PlayerIcon iconAt(String name, float scale, Runnable click, String label) {
        PlayerIcon result = icon(name, true, click, label);
        result.setIconScale(scale);
        return result;
    }

    public PlayerIcon compactIcon(String name, boolean active, Runnable click, String label) {
        PlayerIcon result = icon(name, active, click, label);
        result.setIconScale(0.85f);
        return result;
    }

    public TextView pillButton(String label, Runnable click) {
        TextView b = button(label, 12, click);
        b.setTextColor(Palette.BG);
        b.setTypeface(null, Typeface.BOLD);
        b.setLetterSpacing(.08f);
        b.setBackground(shape(Palette.PLAYER_TEXT, 18));
        b.setPadding(dp(26), 0, dp(26), 0);
        return b;
    }

    public void chip(LinearLayout parent, String label, boolean selected, Runnable action) {
        chipView(parent, label, selected, action);
    }

    public TextView chipView(LinearLayout parent, String label, boolean selected, Runnable action) {
        TextView c = button(label, 12, action);
        c.setTextColor(selected ? Palette.BG : Palette.WHITE);
        c.setTypeface(null, Typeface.BOLD);
        c.setLetterSpacing(.06f);
        c.setBackground(shape(selected ? Palette.PLAYER_TEXT : Palette.PANEL, 16));
        c.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
        lp.setMargins(dp(4), 0, dp(4), 0);
        parent.addView(c, lp);
        return c;
    }

    public LinearLayout iconChip(LinearLayout parent, String icon, String label, Runnable action) {
        LinearLayout c = row();
        c.setBackground(shape(Palette.PANEL, 16));
        c.setPadding(dp(10), 0, dp(14), 0);
        c.setOnClickListener(v -> action.run());
        PlayerIcon glyph = new PlayerIcon(context, icon, Palette.WHITE, () -> {
        }, null);
        glyph.setClickable(false);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        add(c, glyph, 20, 20);
        TextView t = text(label, 12, Palette.WHITE);
        t.setTypeface(null, Typeface.BOLD);
        t.setLetterSpacing(.06f);
        t.setPadding(dp(6), 0, 0, 0);
        c.addView(t, new LinearLayout.LayoutParams(-2, -1));
        c.setContentDescription(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
        lp.setMargins(dp(4), 0, dp(4), 0);
        parent.addView(c, lp);
        return c;
    }

    public TextView sectionLabel() {
        TextView t = text("", 12, Palette.MUTED);
        t.setLetterSpacing(.14f);
        t.setTypeface(null, Typeface.BOLD);
        t.setSingleLine();
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(22), dp(18), dp(22), dp(6));
        t.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return t;
    }

    public View message(String text, String action, Runnable click) {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(32), dp(40), dp(32), dp(20));
        TextView t = text(text, 14, Palette.MUTED);
        t.setGravity(Gravity.CENTER);
        add(box, t, -1, -2);
        if (action != null) {
            TextView b = pillButton(action, click);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(36));
            p.topMargin = dp(18);
            box.addView(b, p);
        }
        box.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        return box;
    }
}
