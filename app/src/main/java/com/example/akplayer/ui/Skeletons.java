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
        listRows(col, count);
        return pulse(col);
    }

    public View skeletonMoods() {
        LinearLayout col = ui.column();
        int[] groups = {5, 4};
        for (int g : groups) {
            skeletonHeader(col);
            for (int i = 0; i < g; i++) {
                LinearLayout pair = ui.row();
                pair.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4));
                for (int j = 0; j < 2; j++) {
                    View pill = new View(ui.context());
                    pill.setBackground(ui.shape(0xff24272a, 4));
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
                    p.leftMargin = j == 0 ? 0 : ui.dp(8);
                    pair.addView(pill, p);
                }
                col.addView(pair);
            }
        }
        return pulse(col);
    }

    public View skeletonBrowse(String browseId) {
        LinearLayout col = ui.column();
        if (browseId.startsWith("UC") || com.example.akplayer.online.ExtensionManager.isExtensionArtistBrowseId(browseId)) {
            artistHero(col);
            seeAllHeader(col);
            listRows(col, 5);
        } else if (browseId.equals("FEmusic_charts")) {
            carousel(col, true);
            skeletonHeader(col);
            gridRows(col, 4);
        } else if (browseId.startsWith("FEmusic_")) {
            if (browseId.equals("FEmusic_new_releases")) albumHero(col);
            carousel(col, true);
            carousel(col, true);
        } else {
            albumHero(col);
            listRows(col, 6);
        }
        return pulse(col);
    }

    private void listRows(LinearLayout col, int count) {
        for (int i = 0; i < count; i++) {
            LinearLayout r = ui.row();
            r.setPadding(ui.dp(20), ui.dp(7), ui.dp(14), ui.dp(7));
            bone(r, 48, 48, 0);
            LinearLayout t = ui.column();
            t.setPadding(ui.dp(14), 0, 0, 0);
            bone(t, i % 2 == 0 ? 190 : 150, 14, 0);
            bone(t, i % 2 == 0 ? 110 : 90, 11, 12);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            col.addView(r, new LinearLayout.LayoutParams(-1, ui.dp(76)));
        }
    }

    private void gridRows(LinearLayout col, int count) {
        LinearLayout grid = ui.column();
        grid.setPadding(ui.dp(18), 0, ui.dp(18), ui.dp(8));
        for (int i = 0; i < count; i++) {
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

    private void carousel(LinearLayout col, boolean seeAll) {
        if (seeAll) seeAllHeader(col);
        else skeletonHeader(col);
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

    private void seeAllHeader(LinearLayout col) {
        LinearLayout h = ui.row();
        h.setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(12));
        bone(h, 120, 11, 0);
        h.addView(new View(ui.context()), new LinearLayout.LayoutParams(0, 1, 1));
        bone(h, 48, 11, 0);
        col.addView(h);
    }

    private void albumHero(LinearLayout col) {
        LinearLayout box = ui.row();
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(8));
        View art = bone(box, 128, 128, 0);
        art.setBackground(ui.shape(0xff26272a, 6));
        LinearLayout info = ui.column();
        info.setPadding(ui.dp(16), 0, 0, 0);
        bone(info, 150, 18, 0);
        bone(info, 110, 11, 14);
        bone(info, 80, 11, 8);
        box.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(box);
    }

    private void artistHero(LinearLayout col) {
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(8));
        View art = bone(box, 150, 150, 0);
        art.setBackground(ui.oval(0xff26272a));
        bone(box, 140, 20, 20);
        bone(box, 100, 11, 12);
        col.addView(box);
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
