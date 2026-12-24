package com.example.akplayer.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Scroller;

import java.util.function.IntConsumer;

/** Cells laid out in full pages that turn sideways, with a dot for each page. */
public final class PagedGrid extends ViewGroup {
    private final int columns, cellHeight, dots, slop;
    private final Scroller scroller;
    private final IntConsumer turned;
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private int rows = 1, page;
    private float downX, downY, lastX;
    private boolean dragging;
    private VelocityTracker velocity;

    public PagedGrid(Context context, int columns, int cellHeight, int page, IntConsumer turned) {
        super(context);
        this.columns = columns;
        this.cellHeight = cellHeight;
        this.page = page;
        this.turned = turned;
        density = getResources().getDisplayMetrics().density;
        dots = Math.round(28 * density);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        scroller = new Scroller(context, new DecelerateInterpolator(1.8f));
        setWillNotDraw(false);
    }

    private int pages() {
        return Math.max(1, (getChildCount() + rows * columns - 1) / (rows * columns));
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        rows = Math.max(1, (h - dots) / cellHeight);
        int cw = MeasureSpec.makeMeasureSpec(w / columns, MeasureSpec.EXACTLY), ch = MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(cw, ch);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, cell = w / columns, each = rows * columns, pitch = Math.max(cellHeight, (b - t - dots) / rows);
        for (int i = 0; i < getChildCount(); i++) {
            int at = i % each, x = i / each * w + at % columns * cell, y = at / columns * pitch + (pitch - cellHeight) / 2;
            getChildAt(i).layout(x, y, x + cell, y + cellHeight);
        }
        page = Math.min(page, pages() - 1);
        if (!dragging && scroller.isFinished()) scrollTo(page * w, 0);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        track(e);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            dragging = !scroller.isFinished();
            scroller.abortAnimation();
            downX = lastX = e.getX();
            downY = e.getY();
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) startDrag(e);
        return dragging;
    }

    private void startDrag(MotionEvent e) {
        float dx = Math.abs(e.getX() - downX);
        if (dragging || dx <= slop || dx <= Math.abs(e.getY() - downY)) return;
        dragging = true;
        lastX = e.getX();
        getParent().requestDisallowInterceptTouchEvent(true);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        track(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                startDrag(e);
                if (!dragging) return true;
                int end = (pages() - 1) * getWidth();
                float step = lastX - e.getX();
                if (getScrollX() + step < 0 || getScrollX() + step > end) step *= .35f;
                scrollBy(Math.round(step), 0);
                lastX = e.getX();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) settle(e.getActionMasked() == MotionEvent.ACTION_UP);
                dragging = false;
                return true;
        }
        return true;
    }

    private void track(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (velocity != null) velocity.recycle();
            velocity = VelocityTracker.obtain();
        }
        if (velocity != null) velocity.addMovement(e);
    }

    private void settle(boolean fling) {
        int w = Math.max(1, getWidth()), to = Math.round(getScrollX() / (float) w);
        if (fling && velocity != null) {
            velocity.computeCurrentVelocity(1000);
            float v = velocity.getXVelocity();
            if (Math.abs(v) > 300 * density) to = page + (v < 0 ? 1 : -1);
        }
        page = Math.max(0, Math.min(pages() - 1, to));
        turned.accept(page);
        scroller.startScroll(getScrollX(), 0, page * w - getScrollX(), 0, 320);
        postInvalidateOnAnimation();
    }

    @Override
    public void computeScroll() {
        if (!scroller.computeScrollOffset()) return;
        scrollTo(scroller.getCurrX(), 0);
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int n = pages();
        if (n < 2) return;
        float gap = 12 * density, at = getScrollX() / (float) Math.max(1, getWidth());
        float x = getScrollX() + getWidth() / 2f - gap * (n - 1) / 2, y = getHeight() - dots / 2f;
        for (int i = 0; i < n; i++) {
            float near = Math.max(0, 1 - Math.abs(i - at));
            dot.setColor(Palette.PLAYER_TEXT & 0xffffff | Math.round(70 + 185 * near) << 24);
            canvas.drawCircle(x + i * gap, y, (2.2f + near) * density, dot);
        }
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return true;
    }
}
