package com.example.akplayer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.text.Layout;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

public final class KaraokeText extends TextView {
    private static final float IDLE_SCALE = 0.95f;
    private float progress, glow;
    private final int baseColor, sungColor;
    private final boolean karaoke;
    private final Path clip = new Path();
    private ValueAnimator fade;

    public KaraokeText(Context context, int baseColor, int sungColor, boolean karaoke) {
        super(context);
        this.baseColor = baseColor;
        this.sungColor = sungColor;
        this.karaoke = karaoke;
        if (karaoke) {
            setScaleX(IDLE_SCALE);
            setScaleY(IDLE_SCALE);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        setPivotX(w / 2f);
        setPivotY(h / 2f);
    }

    public void setProgress(float value) {
        value = Math.max(0f, Math.min(1f, value));
        if (Math.abs(value - progress) < 0.001f) return;
        progress = value;
        invalidate();
    }

    public void setActive(boolean active, boolean animate) {
        if (fade != null) fade.cancel();
        float target = active ? 1f : 0f, scale = active ? 1f : IDLE_SCALE;
        if (!animate) {
            glow = target;
            if (!active) progress = 0f;
            setScaleX(scale);
            setScaleY(scale);
            invalidate();
            return;
        }
        if (!active) progress = Math.max(progress, 1f);
        fade = ValueAnimator.ofFloat(glow, target);
        fade.setDuration(active ? 220 : 520);
        fade.setInterpolator(new PathInterpolator(0.25f, 0.1f, 0.25f, 1f));
        fade.addUpdateListener(a -> {
            glow = (float) a.getAnimatedValue();
            if (!active && glow <= 0.001f) progress = 0f;
            invalidate();
        });
        fade.start();
        animate().scaleX(scale).scaleY(scale).setDuration(active ? 420 : 520).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    private static int blend(int a, int b, float t) {
        int aa = a >>> 24, ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int ba = b >>> 24, br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Layout layout = getLayout();
        if (layout == null || !karaoke) {
            super.onDraw(canvas);
            return;
        }
        canvas.save();
        canvas.translate(getCompoundPaddingLeft(), getExtendedPaddingTop());
        getPaint().setColor(blend(baseColor, blend(baseColor, sungColor, 0.35f), glow));
        layout.draw(canvas);
        if (progress > 0f && glow > 0f) {
            float chars = progress * layout.getText().length();
            clip.reset();
            for (int line = 0; line < layout.getLineCount(); line++) {
                int start = layout.getLineStart(line), end = layout.getLineEnd(line);
                if (chars <= start) break;
                float left = layout.getLineLeft(line), right = layout.getLineRight(line);
                float x;
                if (chars >= end) x = right + 4;
                else {
                    int i = (int) chars;
                    float a = layout.getPrimaryHorizontal(i), b = i + 1 < end ? layout.getPrimaryHorizontal(i + 1) : right;
                    x = a + (b - a) * (chars - i);
                }
                clip.addRect(left - 4, layout.getLineTop(line), x, layout.getLineBottom(line), Path.Direction.CW);
            }
            canvas.clipPath(clip);
            getPaint().setColor(blend(baseColor, sungColor, glow));
            layout.draw(canvas);
        }
        canvas.restore();
    }
}
