package com.example.akplayer.ui;

import android.view.Gravity;
import android.view.View;
import android.widget.AbsListView;
import android.widget.LinearLayout;

public final class Skeletons {
    private final Ui ui;

    public Skeletons(Ui ui) {
        this.ui = ui;
    }

    public View skeletonList(int count) {
        LinearLayout col = ui.column();
        col.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10));
        for (int i = 0; i < count; i++) {
            LinearLayout r = ui.row();
            r.setPadding(0, ui.dp(8), 0, ui.dp(8));
            bone(r, 48, 48, 0);
            LinearLayout t = ui.column();
            t.setPadding(ui.dp(14), 0, 0, 0);
            bone(t, i % 2 == 0 ? 190 : 150, 13, 0);
            bone(t, i % 2 == 0 ? 110 : 90, 10, 9);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            col.addView(r);
        }
        return pulse(col);
    }

    public View skeletonHome(boolean picks) {
        LinearLayout col = ui.column();
        col.setPadding(0, 0, 0, ui.dp(10));
        if (picks) {
            skeletonHeader(col);
            LinearLayout grid = ui.column();
            grid.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(8));
            for (int i = 0; i < 4; i++) {
                LinearLayout r = ui.row();
                bone(r, 48, 48, 0);
                LinearLayout t = ui.column();
                t.setPadding(ui.dp(12), 0, 0, 0);
                bone(t, i % 2 == 0 ? 200 : 160, 13, 0);
                bone(t, i % 2 == 0 ? 110 : 90, 10, 8);
                r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                grid.addView(r, new LinearLayout.LayoutParams(-1, ui.dp(60)));
            }
            col.addView(grid);
        }
        for (int sec = 0; sec < 2; sec++) {
            skeletonHeader(col);
            LinearLayout tiles = ui.row();
            tiles.setGravity(Gravity.TOP);
            tiles.setPadding(ui.dp(16), ui.dp(4), 0, ui.dp(8));
            for (int i = 0; i < 3; i++) {
                LinearLayout t = ui.column();
                t.setPadding(ui.dp(4), 0, ui.dp(4), 0);
                bone(t, 128, 128, 0);
                bone(t, 100, 12, 10);
                bone(t, 70, 9, 7);
                tiles.addView(t, new LinearLayout.LayoutParams(ui.dp(136), -2));
            }
            col.addView(tiles);
        }
        return pulse(col);
    }

    public View loadingDots(int color) {
        LinearLayout row = ui.row();
        row.setGravity(android.view.Gravity.CENTER);
        android.animation.AnimatorSet set = new android.animation.AnimatorSet();
        java.util.List<android.animation.Animator> parts = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            View dot = new View(ui.context());
            android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
            d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            d.setColor(color);
            dot.setBackground(d);
            dot.setAlpha(0.25f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
            lp.setMargins(ui.dp(6), 0, ui.dp(6), 0);
            row.addView(dot, lp);
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(dot, View.ALPHA, 0.25f, 1f, 0.25f);
            a.setDuration(1200);
            a.setStartDelay(i * 200L);
            a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            parts.add(a);
        }
        set.playTogether(parts);
        row.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View x) {
                set.start();
            }

            public void onViewDetachedFromWindow(View x) {
                set.cancel();
            }
        });
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, ui.dp(32)));
        return row;
    }

    private void skeletonHeader(LinearLayout col) {
        LinearLayout h = ui.column();
        h.setPadding(ui.dp(22), ui.dp(21), ui.dp(22), ui.dp(9));
        bone(h, 96, 11, 0);
        col.addView(h);
    }

    private View bone(LinearLayout parent, int w, int h, int top) {
        View v = new View(ui.context());
        v.setBackground(ui.shape(0xff26272a, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w < 0 ? w : ui.dp(w), ui.dp(h));
        lp.topMargin = ui.dp(top);
        parent.addView(v, lp);
        return v;
    }

    private View pulse(LinearLayout v) {
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.4f);
        a.setDuration(750);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View x) {
                a.start();
            }

            public void onViewDetachedFromWindow(View x) {
                a.cancel();
            }
        });
        v.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        v.setEnabled(false);
        return v;
    }
}
