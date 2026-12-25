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
    private Runnable currentBack;
    private String currentTitle;
    private final Runnable drawerTimeout = this::onTimeout;

    // System back mirrors the header's top-left button: a sub-page steps up one
    // level, a root below the menu returns to the menu, and the menu itself closes.
    public boolean back() {
        if (currentBack != null) {
            currentBack.run();
            return true;
        }
        if (currentTitle != null && !appName().equals(currentTitle)) {
            host.menu.show();
            return true;
        }
        close();
        return true;
    }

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
        currentBack = null;
        currentTitle = null;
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
        return open(title, null);
    }

    private LinearLayout open(String title, Runnable back) {
        removeDrawerImmediately();
        drawerOverlay = new FrameLayout(activity) {
            private float downX, downY;
            private boolean swiped;

            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    downX = event.getX();
                    downY = event.getY();
                    swiped = false;
                } else if (currentBack != null && !swiped && event.getPointerCount() == 1) {
                    float dx = event.getX() - downX;
                    if (dx > ui.dp(36) && dx > 2 * Math.abs(event.getY() - downY)) {
                        swiped = true;
                        Runnable back = currentBack;
                        post(() -> {
                            if (currentBack == back && !drawerClosing) back.run();
                        });
                    }
                }
                return swiped;
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent event) {
                return swiped || super.onTouchEvent(event);
            }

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
        header(panel, title, back);
        ui.divider(panel);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        scroll.addView(list);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        currentBack = null;
        currentTitle = title;
        return list;
    }

    public String appName() {
        return activity.getApplicationInfo().loadLabel(activity.getPackageManager()).toString();
    }

    // Same look as the big player's header: icon, small centered title, close.
    private void header(LinearLayout panel, String title, Runnable back) {
        LinearLayout head = ui.row();
        head.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        if (back != null) ui.add(head, ui.icon("back", true, back, "Back"), 48, 48);
        else ui.add(head, ui.icon("logo", true, () -> {
            if (appName().equals(title)) close();
            else host.menu.show();
        }, "Menu"), 48, 48);
        TextView heading = ui.text(appName().equals(title) ? "" : title.toUpperCase(java.util.Locale.ROOT), 14, Palette.PLAYER_TEXT);
        heading.setGravity(Gravity.CENTER);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setLetterSpacing(.05f);
        ui.weighted(head, heading);
        ui.add(head, ui.icon("close", true, this::close, "Close"), 48, 48);
        ui.add(panel, head, -1, 48);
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

    public void choice(LinearLayout list, String title, String description, Runnable action) {
        choice(list, title, description, false, action);
    }

    public void choice(LinearLayout list, String title, String description, boolean selected, Runnable action) {
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ui.dp(24), ui.dp(7), ui.dp(12), ui.dp(7));
        if (action != null) row.setBackground(ui.pressable());
        LinearLayout text = ui.column();
        TextView heading = ui.text(title, 15, selected ? Palette.PLAYER_TEXT : Palette.WHITE);
        if (selected) heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(text, heading, -1, 23);
        int height = 54;
        if (description != null && !description.trim().isEmpty()) {
            TextView detail = ui.text(description, 12, Palette.MUTED);
            detail.setMaxLines(2);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(text, detail, -1, 30);
            height = 70;
        }
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        if (selected) {
            com.example.akplayer.ui.PlayerIcon check = ui.compactIcon("done", true, () -> {}, "Selected");
            check.setClickable(false);
            check.setFocusable(false);
            ui.add(row, check, 32, 48);
        }
        if (action != null) row.setOnClickListener(v -> close(action));
        ui.add(list, row, -1, height);
        ui.divider(list);
    }

    public LinearLayout page(String title, Runnable back) {
        return page(title, back, back == null);
    }

    public LinearLayout page(String title, Runnable back, boolean returning) {
        if (drawerPanel == null || drawerClosing) {
            LinearLayout list = open(title, back);
            currentBack = back;
            currentTitle = title;
            return list;
        }
        currentBack = back;
        currentTitle = title;
        resetTimeout();
        drawerPanel.removeAllViews();
        header(drawerPanel, title, back);
        ui.divider(drawerPanel);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        scroll.addView(list);
        drawerPanel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setAlpha(0f);
        list.setTranslationX(ui.dp(returning ? -24 : 24));
        list.animate().alpha(1f).translationX(0f).setDuration(180).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        return list;
    }
}
