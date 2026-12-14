package com.example.akplayer.ui;

import android.content.Context;
import android.widget.HorizontalScrollView;

public final class SwipeScroll extends HorizontalScrollView {
    int page;
    private float downX, downY;
    private int startX;
    private boolean locked;
    private android.view.VelocityTracker vt;
    private final int slop, minFling;

    public SwipeScroll(Context context) {
        super(context);
        slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        minFling = android.view.ViewConfiguration.get(context).getScaledMinimumFlingVelocity() * 4;
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        int action = e.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            downX = e.getRawX();
            downY = e.getRawY();
            startX = getScrollX();
            locked = false;
            if (vt != null) vt.recycle();
            vt = android.view.VelocityTracker.obtain();
        }
        if (vt != null) {
            android.view.MotionEvent copy = android.view.MotionEvent.obtain(e);
            copy.setLocation(e.getRawX(), e.getRawY());
            vt.addMovement(copy);
            copy.recycle();
        }
        if (action == android.view.MotionEvent.ACTION_MOVE && !locked) {
            float dx = Math.abs(e.getRawX() - downX), dy = Math.abs(e.getRawY() - downY);
            if (dx > slop * 0.5f && dx > dy * 1.1f) {
                locked = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
        }
        boolean result = super.dispatchTouchEvent(e);
        if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
            float vx = 0;
            if (vt != null) {
                vt.computeCurrentVelocity(1000);
                vx = vt.getXVelocity();
                vt.recycle();
                vt = null;
            }
            if (page > 0 && locked) {
                int start = Math.round(startX / (float) page);
                int moved = getScrollX() - startX;
                int target = start;
                if (vx < -minFling || moved > page * 0.18f) target = start + 1;
                else if (vx > minFling || moved < -page * 0.18f) target = start - 1;
                int max = Math.max(0, (getChildAt(0).getWidth() - getWidth() + page - 1) / page);
                int to = Math.max(0, Math.min(max, target)) * page;
                post(() -> smoothScrollTo(to, 0));
            }
        }
        return result;
    }
}
