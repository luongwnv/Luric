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
    private FrameLayout drawerPanel;
    // Pages stay in the panel, hidden, so stepping back has the one before ready to show.
    private final java.util.ArrayList<Page> pages = new java.util.ArrayList<>();
    private Drag drag;

    private static final class Page {
        final String title;
        Runnable back;
        LinearLayout view;
        ScrollView scroll;

        Page(String title) {
            this.title = title;
        }
    }

    private boolean moving;

    public boolean isMoving() {
        return moving;
    }

    // The panel is opaque, so whatever lies under it need not be drawn.
    private void hideUnderPanel(boolean hide) {
        FrameLayout frame = host.nav.frame();
        if (frame == null) return;
        android.graphics.Rect seen = hide ? new android.graphics.Rect(drawerPanel.getWidth(), 0, frame.getWidth(), frame.getHeight()) : null;
        for (int i = 0; i < frame.getChildCount(); i++)
            if (frame.getChildAt(i) != drawerOverlay) frame.getChildAt(i).setClipBounds(seen);
    }

    private Page top() {
        return pages.isEmpty() ? null : pages.get(pages.size() - 1);
    }
    private boolean drawerClosing;
    private final Runnable drawerTimeout = this::onTimeout;

    // System back mirrors the header's top-left button: a sub-page steps up one
    // level, a root below the menu returns to the menu, and the menu itself closes.
    public boolean back() {
        Page top = top();
        if (top != null && top.back != null) {
            stepBack();
            return true;
        }
        if (top != null && !appName().equals(top.title)) {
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
        drag = null;
        moving = false;
        pages.clear();
    }

    public void cancelTimeout() {
        host.handler.removeCallbacks(drawerTimeout);
    }

    public void applyBottomInset(int bottom) {
        if (drawerPanel != null) drawerPanel.setPadding(0, 0, 0, bottom);
    }

    private void removeDrawerImmediately() {
        drawerClosing = false;
        pages.clear();
        drag = null;
        host.handler.removeCallbacks(drawerTimeout);
        host.nav.external().setQueueOpen(false);
        moving = false;
        if (drawerOverlay != null) {
            hideUnderPanel(false);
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
        moving = false;
        hideUnderPanel(false);
        final FrameLayout overlay = drawerOverlay;
        final FrameLayout panel = drawerPanel;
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
        return page(title, null);
    }

    private LinearLayout openPanel(String title, Runnable back) {
        removeDrawerImmediately();
        drawerOverlay = new FrameLayout(activity) {
            private final int slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();
            private float downX, downY;

            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
                int action = event.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    downX = event.getX();
                    downY = event.getY();
                    return false;
                }
                if (action != android.view.MotionEvent.ACTION_MOVE || top() == null || top().back == null) return false;
                float dx = event.getX() - downX;
                if (dx < slop || dx < 1.5f * Math.abs(event.getY() - downY)) return false;
                if (pages.size() > 1) drag = new Drag(event.getX());
                else post(Drawers.this::back);
                return true;
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent event) {
                if (drag == null) return super.onTouchEvent(event);
                drag.move(event);
                return true;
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
        FrameLayout panel = new FrameLayout(activity);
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
        panel.animate().translationX(0f).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(() -> {
            if (drawerPanel == panel && !drawerClosing) hideUnderPanel(true);
        }).start();
        Page first = new Page(title);
        pages.add(first);
        return build(first, back, 0);
    }

    private LinearLayout build(Page page, Runnable back, int at) {
        page.back = back;
        page.view = ui.column();
        page.view.setBackgroundColor(Palette.NAV);
        header(page.view, page.title, back == null ? null : this::stepBack);
        ui.divider(page.view);
        page.scroll = new ScrollView(activity);
        LinearLayout list = ui.column();
        page.scroll.addView(list);
        page.view.addView(page.scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        drawerPanel.addView(page.view, at, new FrameLayout.LayoutParams(-1, -1));
        return list;
    }

    public String appName() {
        return activity.getApplicationInfo().loadLabel(activity.getPackageManager()).toString();
    }

    // Same look as the big player's header: icon, small centered title, close.
    private void header(LinearLayout panel, String title, Runnable back) {
        LinearLayout head = ui.row();
        head.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        if (back != null) ui.add(head, ui.icon("logo-back", true, back, "Back"), 48, 48);
        else ui.add(head, ui.icon(appName().equals(title) ? "logo" : "logo-menu", true, () -> {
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

    /** Runs the action with the panel left open, so the next page slides in over this one. */
    public void link(LinearLayout list, String label, Runnable action) {
        item(list, label, action);
        list.getChildAt(list.getChildCount() - 2).setOnClickListener(v -> action.run());
    }

    // A title already open means stepping back to it; the one on top again is a refresh in place.
    public LinearLayout page(String title, Runnable back) {
        if (drawerPanel == null || drawerClosing) return openPanel(title, back);
        host.nav.external().setQueueOpen(false);
        resetTimeout();
        settle();
        Page old = top(), next = null;
        for (Page p : pages) if (p.title.equals(title)) next = p;
        boolean returning = next != null;
        if (returning) {
            pages.subList(pages.indexOf(next) + 1, pages.size()).clear();
            int at = drawerPanel.indexOfChild(next.view), y = next.scroll.getScrollY();
            drawerPanel.removeView(next.view);
            LinearLayout list = build(next, back, at);
            ScrollView scroll = next.scroll;
            if (y > 0) scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    v.removeOnLayoutChangeListener(this);
                    scroll.scrollTo(0, y);
                }
            });
            if (next != old) slide(next, old, true);
            return list;
        }
        next = new Page(title);
        pages.add(next);
        LinearLayout list = build(next, back, drawerPanel.getChildCount());
        slide(next, old, false);
        return list;
    }

    /** Shows the page before this one, then lets it catch up with whatever changed. */
    private void stepBack() {
        Page old = top();
        if (old == null || drawerClosing) return;
        if (pages.size() < 2) {
            old.back.run();
            return;
        }
        resetTimeout();
        settle();
        pages.remove(old);
        Page under = top();
        place(old, under, 0);
        finish(old, under, true, SLIDE_MS, old.back);
    }

    private static final int SLIDE_MS = 240;
    private static final float UNDER = .25f;

    // Ends any slide at once, leaving only the page on top in view.
    private void settle() {
        drag = null;
        moving = false;
        for (int i = drawerPanel.getChildCount() - 1; i >= 0; i--) {
            View v = drawerPanel.getChildAt(i);
            v.animate().cancel();
            v.setTranslationX(0);
            boolean kept = false;
            for (Page p : pages) kept |= p.view == v;
            if (!kept) drawerPanel.removeView(v);
            else v.setVisibility(v == top().view ? View.VISIBLE : View.INVISIBLE);
        }
    }

    private void place(Page over, Page under, float x) {
        moving = true;
        over.view.setVisibility(View.VISIBLE);
        under.view.setVisibility(View.VISIBLE);
        over.view.setTranslationX(x);
        under.view.setTranslationX((x - drawerPanel.getWidth()) * UNDER);
    }

    // Starts once the new page has been laid out, so that work does not eat into the slide.
    private void slide(Page next, Page old, boolean returning) {
        Page over = returning ? old : next, under = returning ? next : old;
        place(over, under, returning ? 0 : drawerPanel.getWidth());
        next.view.postOnAnimation(() -> {
            if (top() == next && next.view.getParent() != null) finish(over, under, returning, SLIDE_MS, null);
        });
    }

    private void finish(Page over, Page under, boolean away, int ms, Runnable after) {
        float width = drawerPanel.getWidth();
        android.view.animation.Interpolator ease = new android.view.animation.DecelerateInterpolator(1.6f);
        under.view.animate().translationX(away ? 0 : -width * UNDER).setDuration(ms).withLayer().setInterpolator(ease).withEndAction(null).start();
        over.view.animate().translationX(away ? width : 0).setDuration(ms).withLayer().setInterpolator(ease).withEndAction(() -> {
            if (drawerPanel == null || drawerClosing || over.view.getParent() != drawerPanel) return;
            settle();
            if (after != null) after.run();
        }).start();
    }

    /** The page following the finger, with the one before it uncovered beneath. */
    private final class Drag {
        private final Page over = top(), under = pages.get(pages.size() - 2);
        private final float startX, width = drawerPanel.getWidth();
        private final android.view.VelocityTracker speed = android.view.VelocityTracker.obtain();

        Drag(float x) {
            settle();
            startX = x;
            place(over, under, 0);
            over.view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            under.view.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void move(android.view.MotionEvent event) {
            speed.addMovement(event);
            float x = Math.max(0, Math.min(width, event.getX() - startX));
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_MOVE) place(over, under, x);
            if (action != android.view.MotionEvent.ACTION_UP && action != android.view.MotionEvent.ACTION_CANCEL) return;
            speed.computeCurrentVelocity(1000);
            float v = speed.getXVelocity();
            speed.recycle();
            drag = null;
            over.view.setLayerType(View.LAYER_TYPE_NONE, null);
            under.view.setLayerType(View.LAYER_TYPE_NONE, null);
            boolean go = action == android.view.MotionEvent.ACTION_UP && (v > ui.dp(400) || x > width * .4f && v > -ui.dp(200));
            float left = go ? width - x : x;
            int ms = (int) Math.max(90, Math.min(SLIDE_MS, 1000 * left / Math.max(Math.abs(v), width * 3)));
            if (go) pages.remove(over);
            finish(over, under, go, ms, go ? over.back : null);
        }
    }
}
