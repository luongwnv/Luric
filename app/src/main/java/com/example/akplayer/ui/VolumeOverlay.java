package com.example.akplayer.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The volume drawn as a tent of light that rises with the level; dragging up or down changes it. */
@SuppressLint("ViewConstructor")
public final class VolumeOverlay extends View {
    private static final int LINES = 36;
    private static final int DASHES = 20;
    private static final long STAY = 1600;
    private static final int PINK = 0xffff3fc8, PALE = 0xfff3dcff;

    private final Activity activity;
    private final AudioManager audio;
    private final Ui ui;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tint = new Paint();
    private final ExecutorService setter = Executors.newSingleThreadExecutor();
    private final Runnable leave = this::leave;
    private final float slop;
    private Shader rays;
    private float shown, speed;
    private long frame;
    private volatile int volume;
    private int max = 1;
    private float downX, downY;
    private int downVolume;
    private boolean dragging;

    public VolumeOverlay(Activity activity, Ui ui) {
        super(activity);
        this.activity = activity;
        this.ui = ui;
        audio = activity.getSystemService(AudioManager.class);
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        text.setTextAlign(Paint.Align.CENTER);
        line.setStrokeCap(Paint.Cap.ROUND);
    }

    /** Moves the volume one step and shows it. Returns false when the system should handle the key instead. */
    public boolean step(int direction) {
        if (audio == null || audio.isVolumeFixed()) return false;
        if (getParent() == null) volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        appear();
        set(volume + (direction > 0 ? 1 : -1));
        return true;
    }

    private void appear() {
        if (getParent() == null) {
            max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            shown = volume;
            speed = 0;
            setAlpha(0);
            ((ViewGroup) activity.getWindow().getDecorView()).addView(this, new ViewGroup.LayoutParams(-1, -1));
        }
        animate().cancel();
        animate().alpha(1).setDuration(140).withEndAction(null).start();
        stay();
    }

    private void stay() {
        removeCallbacks(leave);
        postDelayed(leave, STAY);
    }

    private void leave() {
        removeCallbacks(leave);
        animate().cancel();
        animate().alpha(0).setDuration(260).withEndAction(() -> {
            if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
        }).start();
    }

    /** Eases towards the level like a spring, keeping its speed when the level changes on the way. */
    private void climb(long now) {
        float dt = frame == 0 ? 1 / 60f : Math.min(.034f, (now - frame) / 1000f);
        frame = now;
        float gap = volume - shown, stiffness = 20;
        speed += (stiffness * stiffness * gap - 2 * stiffness * speed) * dt;
        shown = Math.max(0, Math.min(max, shown + speed * dt));
        if (Math.abs(volume - shown) < .02f && Math.abs(speed) < .5f) {
            shown = volume;
            speed = 0;
            frame = 0;
        } else postInvalidateOnAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(leave);
        super.onDetachedFromWindow();
    }

    @Override
    @SuppressLint("ClickableViewAccessibility")
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downVolume = volume;
                dragging = false;
                removeCallbacks(leave);
                break;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(e.getY() - downY) < slop) break;
                dragging = true;
                // Relative to where the finger started, so touching near the top never jumps to a loud level.
                int wanted = Math.round(downVolume + (downY - e.getY()) / (apex(0) - apex(1)) * max);
                set(wanted);
                break;
            case MotionEvent.ACTION_UP:
                if (dragging) stay();
                else tap();
                dragging = false;
                break;
            case MotionEvent.ACTION_CANCEL:
                stay();
                break;
        }
        return true;
    }

    private void tap() {
        boolean bar = Math.abs(downY - barY()) < ui.dp(28);
        if (bar && downX < ui.dp(64)) step(AudioManager.ADJUST_LOWER);
        else if (bar && downX > getWidth() - ui.dp(64)) step(AudioManager.ADJUST_RAISE);
        else leave();
    }

    private void set(int level) {
        int wanted = Math.max(0, Math.min(max, level));
        if (wanted == volume) return;
        volume = wanted;
        setter.execute(() -> {
            // Only the newest level matters when changes come faster than the system answers.
            if (wanted != volume) return;
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, wanted, 0);
            } catch (SecurityException ignored) {
            }
            int real = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (real != wanted) post(() -> {
                if (volume != wanted) return;
                volume = real;
                invalidate();
            });
        });
        if (dragging) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        tint.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xe60a1a5c, 0xe6102a86, 0xf0050d38}, null, Shader.TileMode.CLAMP));
        rays = new LinearGradient(0, 0, w, 0, new int[]{PINK, 0xffd98cf5, PALE, 0xffd98cf5, PINK},
                new float[]{0, .22f, .5f, .78f, 1}, Shader.TileMode.CLAMP);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    /** Ends the background thread along with the screen. */
    public void release() {
        setter.shutdown();
    }

    private float apex(float level) {
        return getHeight() * (.79f - .54f * level);
    }

    private float base() {
        return getHeight() * .855f;
    }

    private float barY() {
        return getHeight() * .9f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        climb(getDrawingTime());
        int w = getWidth(), h = getHeight();
        canvas.drawRect(0, 0, w, h, tint);
        float level = Math.min(1, shown / max);

        drawScale(canvas, w);
        line.setShader(rays);
        for (int i = 0; i <= LINES; i++) {
            float at = i / (float) LINES;
            // Each line brightens gradually as the level passes it.
            float lit = Math.max(0, Math.min(1, (level - at) * LINES + .5f));
            line.setStrokeWidth(ui.dp(1) * (.6f + .3f * lit));
            line.setAlpha(Math.round(38 + lit * (72 + 110 * Math.min(1, level == 0 ? 1 : at / level))));
            tent(canvas, w, apex(at));
        }
        for (int glow = 3; glow >= 0; glow--) {
            line.setStrokeWidth(ui.dp(1) * (1.6f + glow * 2.6f));
            line.setAlpha(glow == 0 ? 255 : 46 / glow);
            tent(canvas, w, apex(level));
        }
        drawBar(canvas, w, level);

        float big = Math.min(ui.dp(46), h * .09f), small = Math.min(ui.dp(15), h * .034f);
        text.setColor(Palette.WHITE);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(small);
        text.setLetterSpacing(.04f);
        canvas.drawText("VOLUME", w / 2f, h * .085f, text);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(big);
        text.setLetterSpacing(0);
        canvas.drawText(String.valueOf(volume), w / 2f, h * .1f + big * .8f, text);
        text.setTextSize(small * .75f);
        canvas.drawText("MAX", w / 2f, apex(1) - ui.dp(7), text);
        canvas.drawText("MIN", w / 2f, base() - ui.dp(4), text);
    }

    private void tent(Canvas canvas, int w, float top) {
        canvas.drawLine(0, base(), w / 2f, top, line);
        canvas.drawLine(w / 2f, top, w, base(), line);
    }

    private void drawScale(Canvas canvas, int w) {
        line.setShader(null);
        line.setStrokeWidth(ui.dp(1) * .8f);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(ui.dp(11));
        text.setColor(0xe0ffffff);
        text.setTextAlign(Paint.Align.RIGHT);
        for (int third = 1; third <= 3; third++) {
            float y = apex(third / 3f);
            line.setColor(0x90ff5fd0);
            canvas.drawLine(w / 2f, y, w - ui.dp(42), y, line);
            canvas.drawText(String.valueOf(Math.round(max * third / 3f)), w - ui.dp(14), y + ui.dp(4), text);
        }
        text.setTextAlign(Paint.Align.CENTER);
    }

    private void drawBar(Canvas canvas, int w, float level) {
        float y = barY(), left = ui.dp(56), slot = (w - left * 2) / DASHES, gap = ui.dp(3);
        line.setShader(null);
        line.setStrokeWidth(ui.dp(2));
        for (int i = 0; i < DASHES; i++) {
            float lit = Math.max(0, Math.min(1, level * DASHES - i));
            line.setColor(0x50ffffff);
            if (lit > 0) line.setColor(Math.round(0x50 + (0xff - 0x50) * lit) << 24 | 0xff << 16
                    | Math.round(0xff - (0xff - 0x3f) * lit) << 8 | Math.round(0xff - (0xff - 0xc8) * lit));
            canvas.drawLine(left + i * slot + gap, y, left + (i + 1) * slot - gap, y, line);
        }
        line.setColor(Palette.WHITE);
        float arm = ui.dp(6), minus = ui.dp(30), plus = w - ui.dp(30);
        canvas.drawLine(minus - arm, y, minus + arm, y, line);
        canvas.drawLine(plus - arm, y, plus + arm, y, line);
        canvas.drawLine(plus, y - arm, plus, y + arm, line);
    }
}
