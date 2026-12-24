package com.example.akplayer.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.ViewGroup;

/** Keeps a picture of the current screen on top while the next one is built, then fades it away. */
public final class Crossfade {
    private Crossfade() {
    }

    public static void run(Activity activity, Runnable change) {
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        if (decor.getWidth() == 0) {
            change.run();
            return;
        }
        Bitmap shot = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(activity.getWindow(), shot, result -> {
                if (activity.isDestroyed()) return;
                if (result == PixelCopy.SUCCESS) cover(decor, new BitmapDrawable(activity.getResources(), shot));
                change.run();
            }, new Handler(Looper.getMainLooper()));
        } catch (IllegalArgumentException e) {
            change.run();
        }
    }

    private static void cover(ViewGroup decor, BitmapDrawable picture) {
        picture.setBounds(0, 0, decor.getWidth(), decor.getHeight());
        decor.getOverlay().add(picture);
        ValueAnimator fade = ValueAnimator.ofInt(255, 0);
        fade.setDuration(280);
        fade.addUpdateListener(a -> {
            picture.setAlpha((int) a.getAnimatedValue());
            decor.invalidate();
        });
        fade.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                decor.getOverlay().remove(picture);
            }
        });
        // Two frames let the new screen lay out behind the picture first.
        decor.postOnAnimation(() -> decor.postOnAnimation(fade::start));
    }
}
