package com.example.akplayer.ui;

import android.content.Context;
import android.view.Gravity;
import android.widget.Toast;

public final class Toasts {
    private Toasts() {
    }

    public static void show(Context context, CharSequence text, int duration) {
        Toast t = Toast.makeText(context, text, duration);
        // Sit above the bottom navigation and mini player instead of on top of them.
        int lift = Math.round(56 * context.getResources().getDisplayMetrics().density);
        t.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, t.getYOffset() + lift);
        t.show();
    }
}
