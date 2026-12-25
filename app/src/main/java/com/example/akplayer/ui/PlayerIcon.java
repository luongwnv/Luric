package com.example.akplayer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Simple line and transport icons matching the player's monochrome controls.
 */
public class PlayerIcon extends View {
    private String icon;
    private float iconScale = 1f;
    private int color;
    private float glow = 0f;
    private ValueAnimator glowAnim;
    private final Paint p = new Paint(3);

    public PlayerIcon(Context c, String icon, int color, Runnable action, String description) {
        super(c);
        this.icon = icon;
        this.color = color;
        setContentDescription(description);
        setOnClickListener(v -> {
            action.run();
            pulse();
        });
    }

    // A tap brightens the icon, then eases back to its resting colour.
    private void pulse() {
        glow = 1f;
        fade();
    }

    private void fade() {
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofFloat(glow, 0f);
        glowAnim.setStartDelay(60);
        glowAnim.setDuration(360);
        glowAnim.setInterpolator(new DecelerateInterpolator());
        glowAnim.addUpdateListener(a -> {
            glow = (float) a.getAnimatedValue();
            invalidate();
        });
        glowAnim.start();
    }

    private static int blend(int from, int to, float t) {
        int fr = (from >> 16) & 0xff, fg = (from >> 8) & 0xff, fb = from & 0xff;
        int tr = (to >> 16) & 0xff, tg = (to >> 8) & 0xff, tb = to & 0xff;
        int r = (int) (fr + (tr - fr) * t), g = (int) (fg + (tg - fg) * t), b = (int) (fb + (tb - fb) * t);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    public void setColor(int value) {
        color = value;
        invalidate();
    }

    public void setIconScale(float value) {
        iconScale = value;
        invalidate();
    }

    public void setIcon(String value) {
        if (!icon.equals(value)) {
            icon = value;
            invalidate();
        }
    }

    private void cutout(Canvas canvas, String text, float w, float h, float size) {
        int layer = canvas.saveLayer(-w / 2 - 1, -h / 2 - 1, w / 2 + 1, h / 2 + 1, null);
        p.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(-w / 2, -h / 2, w / 2, h / 2, 5, 5, p);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size);
        Paint.FontMetrics m = p.getFontMetrics();
        canvas.drawText(text, 0, -(m.ascent + m.descent) / 2, p);
        p.setXfermode(null);
        p.setTypeface(null);
        p.setTextAlign(Paint.Align.LEFT);
        canvas.restoreToCount(layer);
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        if (pressed) {
            if (glowAnim != null) glowAnim.cancel();
            glow = 1f;
            invalidate();
        } else {
            fade();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        float scale = Math.min(getWidth(), getHeight()) / 48f * iconScale;
        canvas.scale(scale, scale);
        p.setColor(glow <= 0f ? color : blend(color, color == Palette.PLAYER_TEXT ? 0xffffffff : Palette.PLAYER_TEXT, glow));
        p.setStrokeWidth(1.7f);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        switch (icon) {
            case "hamburger":
                p.setStrokeWidth(2.3f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(-11, -8, 11, -8, p);
                canvas.drawLine(-11, 0, 11, 0, p);
                canvas.drawLine(-11, 8, 11, 8, p);
                break;
            case "history":
                p.setStrokeWidth(2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(0, 0, 10, p);
                canvas.drawLine(0, 0, 0, -6, p);
                canvas.drawLine(0, 0, 4.5f, 3, p);
                break;
            case "lyrics":
                p.setStrokeWidth(1.9f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(-10, -7, 0.5f, -7, p);
                canvas.drawLine(-10, -1, 0.5f, -1, p);
                canvas.drawLine(-10, 5, -4.5f, 5, p);
                canvas.drawLine(7.5f, -9, 7.5f, 5, p);
                canvas.drawLine(7.5f, -9, 11, -7, p);
                p.setStyle(Paint.Style.FILL);
                canvas.drawOval(2.4f, 2.6f, 8.2f, 7.4f, p);
                p.setStyle(Paint.Style.STROKE);
                break;
            case "download":
                p.setStrokeWidth(2.2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                canvas.drawLine(0, -11, 0, 4, p);
                path.moveTo(-6, -2);
                path.lineTo(0, 4);
                path.lineTo(6, -2);
                canvas.drawPath(path, p);
                canvas.drawLine(-10, 10, 10, 10, p);
                break;
            case "north_west":
                p.setStrokeWidth(2.2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                canvas.drawLine(8, 8, -7, -7, p);
                path.moveTo(-7, 4);
                path.lineTo(-7, -7);
                path.lineTo(4, -7);
                canvas.drawPath(path, p);
                break;
            case "search":
                p.setStrokeWidth(2.3f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(-2, -2, 9, p);
                canvas.drawLine(4.5f, 4.5f, 11, 11, p);
                break;
            case "refresh":
                p.setStrokeWidth(1.7f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                canvas.drawArc(-9, -9, 9, 9, -45, 300, false, p);
                path.moveTo(-4.22f, -11.52f);
                path.lineTo(-0.78f, -9.11f);
                path.lineTo(-2.56f, -5.30f);
                canvas.drawPath(path, p);
                break;
            case "next_small":
                p.setStrokeWidth(1.8f);
                path.moveTo(-4, -7);
                path.lineTo(3, 0);
                path.lineTo(-4, 7);
                canvas.drawPath(path, p);
                break;
            case "down":
                p.setStrokeWidth(1.8f);
                path.moveTo(-7, -3);
                path.lineTo(0, 4);
                path.lineTo(7, -3);
                canvas.drawPath(path, p);
                break;
            case "radio":
                p.setStrokeWidth(2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(0, 0, 2.2f, p);
                canvas.drawArc(-7, -7, 7, 7, -40, 80, false, p);
                canvas.drawArc(-7, -7, 7, 7, 140, 80, false, p);
                canvas.drawArc(-12, -12, 12, 12, -40, 80, false, p);
                canvas.drawArc(-12, -12, 12, 12, 140, 80, false, p);
                break;
            case "done":
                p.setStrokeWidth(2f);
                path.moveTo(-9, 0);
                path.lineTo(-3, 6);
                path.lineTo(10, -8);
                canvas.drawPath(path, p);
                break;
            case "check":
                p.setColor(0xff9ccad4);
                p.setStrokeWidth(2f);
                path.moveTo(-9, 0);
                path.lineTo(-3, 6);
                path.lineTo(10, -8);
                canvas.drawPath(path, p);
                break;
            case "home":
                path.moveTo(-11, -1);
                path.lineTo(0, -10);
                path.lineTo(11, -1);
                path.lineTo(11, 10);
                path.lineTo(-11, 10);
                path.close();
                canvas.drawPath(path, p);
                break;
            case "playing":
                path.moveTo(-11, -8);
                path.lineTo(7, -8);
                path.lineTo(11, 8);
                path.lineTo(-7, 8);
                path.close();
                canvas.drawPath(path, p);
                canvas.drawLine(0, -4, -3, 4, p);
                canvas.drawLine(-3, 4, 2, 4, p);
                break;
            case "menu":
                for (int x = -1; x <= 1; x += 2)
                    for (int y = -1; y <= 1; y += 2) {
                        float cx = x * 5.8f, cy = y * 5.8f;
                        canvas.drawRect(cx - 4.2f, cy - 4.2f, cx + 4.2f, cy + 4.2f, p);
                    }
                break;
            case "close":
                p.setStrokeWidth(2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(-7, -7, 7, 7, p);
                canvas.drawLine(7, -7, -7, 7, p);
                break;
            case "back":
                canvas.drawLine(5, -10, -5, 0, p);
                canvas.drawLine(-5, 0, 5, 10, p);
                break;
            case "wordmarkA":
                p.setStyle(Paint.Style.FILL);
                path.setFillType(Path.FillType.EVEN_ODD);
                path.moveTo(-21, 17);
                path.lineTo(-3, -18);
                path.lineTo(2, -18);
                path.lineTo(19, 17);
                path.lineTo(14, 17);
                path.lineTo(9, 7);
                path.lineTo(-9, 7);
                path.close();
                path.moveTo(-6, 2);
                path.lineTo(6, 2);
                path.lineTo(0, -11);
                path.close();
                canvas.drawPath(path, p);
                break;
            case "logo-back":
            case "logo-menu":
                p.setStrokeWidth(1.9f);
                p.setStrokeCap(Paint.Cap.ROUND);
                if (icon.equals("logo-back")) {
                    canvas.drawLine(-14, -7, -21, 0, p);
                    canvas.drawLine(-21, 0, -14, 7, p);
                } else {
                    for (int y = -5; y <= 5; y += 5) canvas.drawLine(-21.5f, y, -13, y, p);
                }
                canvas.translate(5.5f, 0);
                canvas.scale(.86f, .86f);
            case "logo":
                p.setStyle(Paint.Style.FILL);
                p.setColor(Palette.WHITE);
                path.setFillType(Path.FillType.EVEN_ODD);
                path.moveTo(-5.51f, -8.81f);
                path.lineTo(-4.31f, -8.81f);
                path.lineTo(3.68f, 8.81f);
                path.lineTo(1.03f, 8.81f);
                path.lineTo(-1.73f, 2.70f);
                path.lineTo(-12.65f, 8.81f);
                path.lineTo(-13.49f, 8.81f);
                path.close();
                path.moveTo(-4.91f, -4.30f);
                path.lineTo(-2.56f, 0.88f);
                path.lineTo(-8.85f, 4.40f);
                path.close();
                canvas.drawPath(path, p);
                path.rewind();
                p.setColor(Palette.LOGO_RED);
                path.moveTo(4.31f, -8.81f);
                path.lineTo(5.51f, -8.81f);
                path.lineTo(13.49f, 8.81f);
                path.lineTo(10.85f, 8.81f);
                path.lineTo(4.91f, -4.30f);
                path.lineTo(1.32f, 3.61f);
                path.lineTo(0.00f, 0.69f);
                path.close();
                canvas.drawPath(path, p);
                break;
            case "play":
                p.setStyle(Paint.Style.FILL);
                path.moveTo(-7, -12);
                path.lineTo(11, 0);
                path.lineTo(-7, 12);
                path.close();
                canvas.drawPath(path, p);
                break;
            case "pause":
                p.setStyle(Paint.Style.FILL);
                canvas.drawRect(-8, -11, -3, 11, p);
                canvas.drawRect(3, -11, 8, 11, p);
                break;
            case "previous":
            case "next":
                boolean prev = icon.equals("previous");
                canvas.scale(prev ? -1 : 1, 1);
                p.setStyle(Paint.Style.FILL);
                path.moveTo(-8, -9);
                path.lineTo(5, 0);
                path.lineTo(-8, 9);
                path.close();
                canvas.drawPath(path, p);
                canvas.drawRect(7, -9, 9, 9, p);
                break;
            case "queue":
                canvas.drawLine(-11, -8, 9, -8, p);
                canvas.drawLine(-11, -2, 9, -2, p);
                canvas.drawLine(-11, 4, 4, 4, p);
                p.setStyle(Paint.Style.FILL);
                path.moveTo(7, 2);
                path.lineTo(12, 6);
                path.lineTo(7, 10);
                path.close();
                canvas.drawPath(path, p);
                break;
            case "star":
                for (int i = 0; i < 10; i++) {
                    double a = Math.PI * i / 5 - Math.PI / 2;
                    float radius = i % 2 == 0 ? 11 : 5.5f;
                    float x = (float) Math.cos(a) * radius, y = (float) Math.sin(a) * radius;
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                canvas.drawPath(path, p);
                break;
            case "plus_bold":
                p.setStrokeWidth(3.4f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(-9, 0, 9, 0, p);
                canvas.drawLine(0, -9, 0, 9, p);
                break;
            case "plus":
                canvas.drawLine(-10, 0, 10, 0, p);
                canvas.drawLine(0, -10, 0, 10, p);
                break;
            case "repeat_one":
                p.setStyle(Paint.Style.FILL);
                p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(8);
                canvas.drawText("1", 0, 3, p);
                p.setTypeface(null);
                p.setTextAlign(Paint.Align.LEFT);
                p.setStyle(Paint.Style.STROKE);
            case "repeat":
                canvas.drawLine(-9, -5, 8, -5, p);
                canvas.drawLine(8, -5, 5, -8, p);
                canvas.drawLine(8, -5, 5, -2, p);
                canvas.drawLine(9, 5, -8, 5, p);
                canvas.drawLine(-8, 5, -5, 2, p);
                canvas.drawLine(-8, 5, -5, 8, p);
                break;
            case "shuffle":
                p.setStrokeWidth(2f);
                p.setStrokeCap(Paint.Cap.ROUND);
                path.moveTo(-10, -7);
                path.lineTo(-7, -7);
                path.cubicTo(-2, -7, 1, 7, 7, 7);
                path.lineTo(10, 7);
                canvas.drawPath(path, p);
                path.reset();
                path.moveTo(6, 3);
                path.lineTo(10, 7);
                path.lineTo(6, 11);
                canvas.drawPath(path, p);
                path.reset();
                path.moveTo(-10, 7);
                path.lineTo(-7, 7);
                path.cubicTo(-5, 7, -3, 5, -2, 3);
                path.moveTo(2, -3);
                path.cubicTo(4, -6, 5, -7, 7, -7);
                path.lineTo(10, -7);
                canvas.drawPath(path, p);
                path.reset();
                path.moveTo(6, -11);
                path.lineTo(10, -7);
                path.lineTo(6, -3);
                canvas.drawPath(path, p);
                break;
            case "grid":
                for (int gx = -8; gx <= 2; gx += 10)
                    for (int gy = -8; gy <= 2; gy += 10) canvas.drawRect(gx, gy, gx + 6, gy + 6, p);
                break;
            case "covers":
                canvas.drawRect(-6, -7, 6, 7, p);
                canvas.drawLine(-10, -5, -10, 5, p);
                canvas.drawLine(10, -5, 10, 5, p);
                break;
            case "expand":
                canvas.drawRect(-9, -9, 9, 9, p);
                canvas.drawLine(-6, -6, 4, 4, p);
                canvas.drawLine(4, 4, 4, -1, p);
                canvas.drawLine(4, 4, -1, 4, p);
                break;
            case "dim": {
                Path crescent = new Path();
                crescent.addCircle(0, 0, 9, Path.Direction.CW);
                Path cut = new Path();
                cut.addCircle(5f, -3.5f, 8.2f, Path.Direction.CW);
                crescent.op(cut, Path.Op.DIFFERENCE);
                canvas.drawPath(crescent, p);
                break;
            }
            case "q_sd":
            case "q_hd":
                cutout(canvas, icon.equals("q_hd") ? "HD" : "SD", 57, 36, 25);
                break;
            case "more":
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(-7, 0, 1.5f, p);
                canvas.drawCircle(0, 0, 1.5f, p);
                canvas.drawCircle(7, 0, 1.5f, p);
                break;
        }
        canvas.restore();
    }
}
