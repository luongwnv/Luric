package com.example.akplayer.ui;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

import com.example.akplayer.playback.ImageLoader;
import com.example.akplayer.playback.Song;

import java.util.HashMap;
import java.util.List;
import java.util.function.IntConsumer;

/** A swipeable row of CD cases: the selected one faces the front, its neighbours turn towards it. */
public final class CoverFlow extends View {
    private static final int WINDOW = 4;
    private static final float ANGLE = 52f;

    private final List<Song> covers;
    private final ImageLoader images;
    private final IntConsumer onSelect, onOpen;
    private final HashMap<Integer, Bitmap> art = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();
    private final Rect source = new Rect();
    private final RectF box = new RectF(), cover = new RectF();
    private final float density;
    private final int slop;

    private float position, size, downX, lastX, downPosition;
    private int selected;
    private boolean dragging, scrubbing, caught, loadPosted;
    private VelocityTracker velocity;
    private ValueAnimator settle;

    public CoverFlow(Context context, ImageLoader images, List<Song> covers, int start, IntConsumer onSelect, IntConsumer onOpen) {
        super(context);
        this.images = images;
        this.covers = covers;
        this.onSelect = onSelect;
        this.onOpen = onOpen;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        position = selected = clampIndex(start);
        camera.setLocation(0, 0, -9 * density);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1, density * .8f));
        setClickable(true);
    }

    private int clampIndex(int i) {
        return Math.max(0, Math.min(covers.size() - 1, i));
    }

    private float scrubTop() {
        return getHeight() - 44 * density;
    }

    private float trackLeft() {
        return getWidth() / 2f - trackWidth() / 2;
    }

    private float trackWidth() {
        return Math.min(getWidth() * .72f, 420 * density);
    }

    private float thumbWidth() {
        return Math.max(26 * density, trackWidth() / covers.size());
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        size = Math.max(1, Math.min(w * .5f, (h - 44 * density) * .84f));
        art.clear();
        gloss.setShader(new LinearGradient(-size / 2, -size / 2, size / 4, size / 2,
                new int[]{0x38ffffff, 0x12ffffff, 0x00ffffff}, new float[]{0, .42f, .43f}, Shader.TileMode.CLAMP));
        loadArt();
    }

    private void loadArt() {
        loadPosted = false;
        if (size <= 1) return;
        int at = Math.round(position);
        art.keySet().removeIf(i -> Math.abs(i - at) > WINDOW);
        for (int d = 0; d <= WINDOW; d++) {
            request(at + d);
            if (d > 0) request(at - d);
        }
    }

    private void request(int i) {
        if (i < 0 || i >= covers.size() || art.containsKey(i)) return;
        art.put(i, null);
        images.bitmap(covers.get(i), Math.round(size), b -> {
            if (b == null || !art.containsKey(i)) return;
            art.put(i, b);
            invalidate();
        });
    }

    private void moveTo(float value) {
        position = value;
        int now = clampIndex(Math.round(value));
        if (now != selected) {
            selected = now;
            onSelect.accept(now);
        }
        if (!loadPosted) {
            loadPosted = true;
            postDelayed(this::loadArt, 70);
        }
        invalidate();
    }

    private void settleOn(int target) {
        stop();
        int to = clampIndex(target);
        float distance = Math.abs(to - position);
        if (distance < .001f) {
            moveTo(to);
            return;
        }
        settle = ValueAnimator.ofFloat(position, to);
        settle.setDuration((long) Math.min(1100, 260 + 90 * distance));
        settle.setInterpolator(new DecelerateInterpolator(1.8f));
        settle.addUpdateListener(a -> moveTo((float) a.getAnimatedValue()));
        settle.start();
    }

    private void stop() {
        if (settle != null) settle.cancel();
        settle = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    private void scrub(float x) {
        float room = trackWidth() - thumbWidth();
        if (room <= 0) return;
        float f = Math.max(0, Math.min(1, (x - trackLeft() - thumbWidth() / 2) / room));
        moveTo(f * (covers.size() - 1));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                caught = settle != null && settle.isRunning();
                stop();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                downX = lastX = e.getX();
                downPosition = position;
                dragging = false;
                scrubbing = covers.size() > 1 && e.getY() > scrubTop();
                getParent().requestDisallowInterceptTouchEvent(true);
                if (scrubbing) scrub(e.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (velocity != null) velocity.addMovement(e);
                if (scrubbing) {
                    scrub(e.getX());
                    return true;
                }
                if (!dragging && Math.abs(e.getX() - downX) > slop) {
                    dragging = true;
                    lastX = e.getX();
                }
                if (dragging) {
                    float step = (lastX - e.getX()) / (size * 1.12f);
                    boolean beyond = position + step < 0 || position + step > covers.size() - 1;
                    moveTo(Math.max(-.4f, Math.min(covers.size() - .6f, position + (beyond ? step * .35f : step))));
                    lastX = e.getX();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging && velocity != null) {
                    velocity.computeCurrentVelocity(1000);
                    float v = velocity.getXVelocity();
                    int target = Math.round(position - v / size * .22f);
                    int from = Math.round(downPosition);
                    if (target == from && Math.abs(v) > 250 * density) target = from + (v < 0 ? 1 : -1);
                    settleOn(target);
                } else if (scrubbing || caught) settleOn(Math.round(position));
                else tap(e.getX());
                release();
                return true;
            case MotionEvent.ACTION_CANCEL:
                settleOn(Math.round(position));
                release();
                return true;
        }
        return true;
    }

    private void release() {
        dragging = scrubbing = false;
        if (velocity != null) velocity.recycle();
        velocity = null;
        invalidate();
    }

    private void tap(float x) {
        float off = x - getWidth() / 2f;
        if (Math.abs(off) <= size * .58f) performClick();
        else settleOn(selected + (off > 0 ? 1 : -1));
    }

    @Override
    public boolean performClick() {
        super.performClick();
        onOpen.accept(selected);
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int near = clampIndex(Math.round(position));
        for (int d = WINDOW; d > 0; d--) {
            drawCase(canvas, near - d);
            drawCase(canvas, near + d);
        }
        drawCase(canvas, near);
        if (covers.size() > 1) drawTrack(canvas);
    }

    private void drawCase(Canvas canvas, int i) {
        if (i < 0 || i >= covers.size()) return;
        float d = i - position, side = Math.max(-1, Math.min(1, d)), turn = Math.abs(side);
        float x = getWidth() / 2f + side * size * 1.12f + (d - side) * size * .5f;
        if (x < -size || x > getWidth() + size) return;
        float scale = 1 - .1f * turn;

        canvas.save();
        canvas.translate(x, scrubTop() / 2);
        canvas.scale(scale, scale);
        camera.save();
        camera.rotateY(-side * ANGLE);
        camera.getMatrix(matrix);
        camera.restore();
        canvas.concat(matrix);

        float half = size / 2, hinge = size * .075f, rim = size * .018f, r = 2 * density;
        box.set(-half - hinge, -half - rim, half + rim, half + rim);
        fill.setColor(0xff2b2e33);
        canvas.drawRoundRect(box, r, r, fill);
        fill.setColor(0xff16181b);
        canvas.drawRect(-half - hinge * .72f, -half, -half - hinge * .22f, half, fill);

        cover.set(-half, -half, half, half);
        Bitmap b = art.get(i);
        if (b != null) {
            int s = Math.min(b.getWidth(), b.getHeight()), l = (b.getWidth() - s) / 2, t = (b.getHeight() - s) / 2;
            source.set(l, t, l + s, t + s);
            canvas.drawBitmap(b, source, cover, picture);
        } else {
            fill.setColor(0xff34373c);
            canvas.drawRect(cover, fill);
            line.setColor(0xff4a4e55);
            canvas.drawCircle(0, 0, size * .26f, line);
            canvas.drawCircle(0, 0, size * .06f, line);
        }
        canvas.drawRect(cover, gloss);
        line.setColor(0x66ffffff);
        canvas.drawRoundRect(box, r, r, line);
        if (turn > 0) {
            fill.setColor(((int) (turn * 110) << 24));
            canvas.drawRoundRect(box, r, r, fill);
        }
        canvas.restore();
    }

    private void drawTrack(Canvas canvas) {
        float y = scrubTop() + 22 * density, left = trackLeft(), h = 1.5f * density;
        fill.setColor(0xff33373b);
        canvas.drawRoundRect(left, y - h, left + trackWidth(), y + h, h, h, fill);
        float at = Math.max(0, Math.min(1, position / (covers.size() - 1)));
        float start = left + at * (trackWidth() - thumbWidth());
        fill.setColor(scrubbing ? Palette.PLAYER_TEXT : 0xff8b8e92);
        canvas.drawRoundRect(start, y - h * 1.5f, start + thumbWidth(), y + h * 1.5f, h, h, fill);
    }
}
