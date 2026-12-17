package com.example.akplayer.ui;

import android.os.SystemClock;
import android.view.View;

public final class RefreshSpinner {
    private View refreshIcon;
    private float refreshAngle = -1;
    private long refreshAt;
    private boolean refreshSpinning;

    public void capture() {
        refreshAngle = refreshIcon != null && refreshSpinning ? refreshIcon.getRotation() : -1;
        refreshAt = SystemClock.uptimeMillis();
        refreshIcon = null;
        refreshSpinning = false;
    }

    public void attach(View icon) {
        refreshIcon = icon;
    }

    public void start(View icon) {
        refreshIcon = icon;
        icon.animate().cancel();
        spinFrom(icon, 0);
    }

    public void restore(boolean loading) {
        if (SystemClock.uptimeMillis() - refreshAt > 500) refreshAngle = -1;
        if (refreshIcon != null) {
            if (loading) spinFrom(refreshIcon, Math.max(0, refreshAngle));
            else if (refreshAngle >= 0) settle(refreshIcon, refreshAngle);
        }
        refreshAngle = -1;
    }

    private void spinFrom(View v, float from) {
        refreshSpinning = true;
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, View.ROTATION, from, from + 360f);
        a.setDuration(850);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View x) {
            }

            public void onViewDetachedFromWindow(View x) {
                a.cancel();
            }
        });
        a.start();
    }

    private static void settle(View v, float from) {
        float a = ((from % 360) + 360) % 360;
        if (a < 1) {
            v.setRotation(0);
            return;
        }
        v.setRotation(a);
        v.animate().rotation(360).setDuration((long) (250 + (360 - a) * 1.6f)).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).withEndAction(() -> v.setRotation(0)).start();
    }

    public static void spin(View v, boolean once) {
        v.animate().cancel();
        v.setRotation(0);
        if (once) {
            v.animate().rotation(360).setDuration(700).setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator()).withEndAction(() -> v.setRotation(0)).start();
            return;
        }
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, View.ROTATION, 0f, 360f);
        a.setDuration(850);
        a.setInterpolator(new android.view.animation.LinearInterpolator());
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View x) {
            }

            public void onViewDetachedFromWindow(View x) {
                a.cancel();
            }
        });
        a.start();
    }
}
