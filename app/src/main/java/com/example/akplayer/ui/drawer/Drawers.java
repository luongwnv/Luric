package com.example.akplayer.ui.drawer;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.Ui;

public final class Drawers {
    private final ScreenHost host;
    private final Activity activity;
    private final Ui ui;
    private FrameLayout drawerOverlay;
    private LinearLayout drawerPanel;
    private boolean drawerClosing;
    private final Runnable drawerTimeout = this::onTimeout;

    public Drawers(ScreenHost host) {
        this.host = host;
        this.activity = host.activity;
        this.ui = host.ui;
    }

    public void resetTimeout() {
        host.handler.removeCallbacks(drawerTimeout);
        if (drawerOverlay != null) host.handler.postDelayed(drawerTimeout, 8000);
    }

    private void onTimeout() {
        if (activity.getCurrentFocus() instanceof EditText) {
            resetTimeout();
            return;
        }
        close();
    }

    public boolean isOpen() {
        return drawerOverlay != null;
    }

    public void reset() {
        host.handler.removeCallbacks(drawerTimeout);
        drawerClosing = false;
        drawerOverlay = null;
        drawerPanel = null;
    }

    public void cancelTimeout() {
        host.handler.removeCallbacks(drawerTimeout);
    }

    public void applyBottomInset(int bottom) {
        if (drawerPanel != null) drawerPanel.setPadding(0, 0, 0, bottom);
    }

    private void removeDrawerImmediately() {
        drawerClosing = false;
        host.handler.removeCallbacks(drawerTimeout);
        host.nav.external().setQueueOpen(false);
        if (drawerOverlay != null) {
            drawerOverlay.animate().cancel();
            if (drawerPanel != null) drawerPanel.animate().cancel();
            host.nav.frame().removeView(drawerOverlay);
            drawerOverlay = null;
            drawerPanel = null;
        }
    }

    public void close() {
        close(null);
    }

    public void close(Runnable after) {
        host.handler.removeCallbacks(drawerTimeout);
        host.nav.external().setQueueOpen(false);
        if (drawerClosing) return;
        if (drawerOverlay == null) {
            if (after != null) after.run();
            return;
        }
        drawerClosing = true;
        final FrameLayout overlay = drawerOverlay;
        final LinearLayout panel = drawerPanel;
        final FrameLayout parent = host.nav.frame();
        View focus = activity.getCurrentFocus();
        if (focus != null) {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
        overlay.setClickable(false);
        if (panel != null) panel.setEnabled(false);
        overlay.animate().cancel();
        overlay.animate().alpha(0f).setDuration(190).setInterpolator(new android.view.animation.AccelerateInterpolator()).withEndAction(() -> {
            parent.removeView(overlay);
            if (drawerOverlay == overlay) {
                drawerOverlay = null;
                drawerPanel = null;
                drawerClosing = false;
            }
            host.nav.drawerClosed(after);
        }).start();
        if (panel != null) {
            panel.animate().cancel();
            panel.animate().translationX(-panel.getWidth()).setDuration(190).setInterpolator(new android.view.animation.AccelerateInterpolator()).start();
        }
    }

    public LinearLayout open(String title) {
        removeDrawerImmediately();
        drawerOverlay = new FrameLayout(activity) {
            @Override
            public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                if (drawerClosing) return true;
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN)
                    resetTimeout();
                return super.dispatchTouchEvent(event);
            }
        };
        drawerOverlay.setBackgroundColor(0x99000000);
        drawerOverlay.setOnClickListener(v -> close());
        host.nav.frame().addView(drawerOverlay, new FrameLayout.LayoutParams(-1, -1));
        resetTimeout();
        LinearLayout panel = ui.column();
        panel.setBackgroundColor(Palette.NAV);
        panel.setPadding(0, 0, 0, host.nav.navInset());
        panel.setOnClickListener(v -> {
        });
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(Math.min(ui.dp(320), activity.getResources().getDisplayMetrics().widthPixels - ui.dp(48)), -1, Gravity.START);
        drawerOverlay.addView(panel, panelParams);
        drawerPanel = panel;
        panel.setTranslationX(-panelParams.width);
        drawerOverlay.setAlpha(0f);
        drawerOverlay.animate().alpha(1f).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        panel.animate().translationX(0f).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        LinearLayout head = ui.row();
        head.setPadding(ui.dp(20), 0, ui.dp(12), 0);
        ui.add(head, ui.icon("logo", true, this::close, "Luric logo"), 42, 48);
        TextView heading = ui.text("Astell&Kern".equals(title) ? "" : title, 19, Palette.WHITE);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        ui.weighted(head, heading);
        ui.add(head, ui.icon("close", true, this::close, "Close"), 48, 56);
        ui.add(panel, head, -1, 64);
        ui.divider(panel);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return list;
    }

    public void item(LinearLayout list, String label, Runnable action) {
        TextView item = ui.text(label, 15, Palette.WHITE);
        item.setPadding(ui.dp(24), 0, ui.dp(15), 0);
        item.setSingleLine();
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setOnClickListener(v -> close(action));
        ui.add(list, item, -1, 54);
        ui.divider(list);
    }

    public LinearLayout page(String title, Runnable back) {
        boolean sub = back != null;
        if (drawerPanel == null) return open(title);
        resetTimeout();
        drawerPanel.removeAllViews();
        LinearLayout head = ui.row();
        head.setPadding(ui.dp(sub ? 8 : 20), 0, ui.dp(4), 0);
        if (sub)
            ui.add(head, ui.icon("back", true, back, "Back"), 48, 48);
        else ui.add(head, ui.icon("logo", true, this::close, "Luric logo"), 42, 48);
        TextView heading = ui.text(title, sub ? 15 : 19, Palette.WHITE);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        if (sub) heading.setLetterSpacing(.08f);
        heading.setPadding(ui.dp(sub ? 8 : 0), 0, 0, 0);
        ui.weighted(head, heading);
        ui.add(head, ui.icon("close", true, this::close, "Close"), 48, 56);
        ui.add(drawerPanel, head, -1, 64);
        ui.divider(drawerPanel);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        scroll.addView(list);
        drawerPanel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setAlpha(0f);
        list.setTranslationX(ui.dp(sub ? 24 : -24));
        list.animate().alpha(1f).translationX(0f).setDuration(180).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        return list;
    }
}
