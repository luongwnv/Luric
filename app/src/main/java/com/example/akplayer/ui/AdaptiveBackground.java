package com.example.akplayer.ui;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** The artwork melted into soft colour at the top of the screen, fading to black towards the controls. */
public final class AdaptiveBackground extends Drawable {
    private static final int GRID = 32;
    private static final int EMPTY = 0xff35393c;
    private static final float MAX_LUMA = 82f;

    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint shade = new Paint(Paint.DITHER_FLAG);
    private Bitmap from, to;
    private float mix = 1;
    private ValueAnimator fade;

    public AdaptiveBackground(Bitmap current) {
        to = current;
    }

    public void change(Bitmap next) {
        // A change during a fade starts from the colours on screen, so quick swipes never jump.
        from = mix < 1 ? blend(from, to, mix) : to;
        if (fade != null) fade.cancel();
        to = next;
        mix = 0;
        fade = ValueAnimator.ofFloat(0, 1);
        fade.setDuration(600);
        fade.addUpdateListener(a -> {
            mix = (float) a.getAnimatedValue();
            invalidateSelf();
        });
        fade.start();
    }

    private static Bitmap blend(Bitmap a, Bitmap b, float t) {
        int[] x = pixels(a), y = pixels(b);
        for (int i = 0; i < x.length; i++)
            x[i] = Color.rgb(Math.round(Color.red(x[i]) * (1 - t) + Color.red(y[i]) * t),
                    Math.round(Color.green(x[i]) * (1 - t) + Color.green(y[i]) * t),
                    Math.round(Color.blue(x[i]) * (1 - t) + Color.blue(y[i]) * t));
        return Bitmap.createBitmap(x, GRID, GRID, Bitmap.Config.ARGB_8888);
    }

    private static int[] pixels(Bitmap b) {
        int[] px = new int[GRID * GRID];
        if (b == null) java.util.Arrays.fill(px, EMPTY);
        else b.getPixels(px, 0, GRID, 0, 0, GRID, GRID);
        return px;
    }

    public static Bitmap melt(Bitmap art) {
        Bitmap small = art;
        while (small.getWidth() / 2 >= GRID && small.getHeight() / 2 >= GRID)
            small = Bitmap.createScaledBitmap(small, small.getWidth() / 2, small.getHeight() / 2, true);
        small = Bitmap.createScaledBitmap(small, GRID, GRID, true);
        int[] px = new int[GRID * GRID];
        small.getPixels(px, 0, GRID, 0, 0, GRID, GRID);
        for (int pass = 0; pass < 3; pass++) px = blurRows(blurRows(px));

        float luma = 0;
        for (int c : px) luma += luma(c);
        luma /= px.length;
        float light = Math.min(.8f, MAX_LUMA / Math.max(1, luma));
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            float grey = luma(c);
            px[i] = Color.rgb(tone(Color.red(c), grey, light), tone(Color.green(c), grey, light), tone(Color.blue(c), grey, light));
        }
        return Bitmap.createBitmap(px, GRID, GRID, Bitmap.Config.ARGB_8888);
    }

    private static float luma(int c) {
        return .299f * Color.red(c) + .587f * Color.green(c) + .114f * Color.blue(c);
    }

    private static int tone(int channel, float grey, float light) {
        return Math.max(0, Math.min(255, Math.round((grey + (channel - grey) * 1.35f) * light)));
    }

    // Blurs along rows and returns the grid transposed, so calling it twice blurs both ways.
    private static int[] blurRows(int[] in) {
        int[] out = new int[in.length];
        int radius = 4, n = radius * 2 + 1;
        for (int y = 0; y < GRID; y++)
            for (int x = 0; x < GRID; x++) {
                int r = 0, g = 0, b = 0;
                for (int k = -radius; k <= radius; k++) {
                    int c = in[y * GRID + Math.max(0, Math.min(GRID - 1, x + k))];
                    r += Color.red(c);
                    g += Color.green(c);
                    b += Color.blue(c);
                }
                out[x * GRID + y] = Color.rgb(r / n, g / n, b / n);
            }
        return out;
    }

    @Override
    protected void onBoundsChange(Rect b) {
        shade.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                new int[]{0x26000000, 0x40000000, 0xb8000000, 0xf0000000, 0xff000000},
                new float[]{0, .3f, .58f, .76f, .9f}, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        if (mix < 1) paint(canvas, from, 255);
        paint(canvas, to, Math.round(mix * 255));
        canvas.drawRect(getBounds(), shade);
    }

    private void paint(Canvas canvas, Bitmap b, int alpha) {
        if (b == null) {
            canvas.drawColor((alpha << 24) | (EMPTY & 0xffffff));
            return;
        }
        picture.setAlpha(alpha);
        canvas.drawBitmap(b, null, getBounds(), picture);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
