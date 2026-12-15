package com.example.akplayer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.util.function.BooleanSupplier;

/**
 * Three bars that bounce while the song plays and rest low while it is paused.
 */
public final class PlayingBars extends View {
    private static final float[] SPEED = {1.9f, 2.7f, 2.2f};
    private static final float[] PHASE = {0f, 1.3f, 2.6f};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final BooleanSupplier playing;
    private final float density;

    public PlayingBars(Context context, int color, BooleanSupplier playing) {
        super(context);
        this.playing = playing;
        density = context.getResources().getDisplayMetrics().density;
        paint.setColor(color);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        boolean on = playing.getAsBoolean();
        float bar = 3.5f * density, gap = 3f * density, maxH = 16f * density;
        float total = bar * 3 + gap * 2;
        float left = (getWidth() - total) / 2f, bottom = (getHeight() + maxH) / 2f;
        double t = SystemClock.uptimeMillis() / 1000.0;
        for (int i = 0; i < 3; i++) {
            float level = on ? 0.3f + 0.7f * (float) Math.abs(Math.sin(t * SPEED[i] + PHASE[i])) : 0.25f;
            float x = left + i * (bar + gap);
            canvas.drawRoundRect(x, bottom - maxH * level, x + bar, bottom, bar / 2, bar / 2, paint);
        }
        if (isAttachedToWindow()) postInvalidateDelayed(on ? 50 : 500);
    }
}
