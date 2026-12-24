package com.example.akplayer.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import android.graphics.SweepGradient;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

import java.util.HashMap;
import java.util.function.Consumer;

/** A swipeable row of CD cases: the selected one faces the front, its neighbours turn towards it. */
public final class CoverFlow extends View {
    public interface Covers {
        int count();

        void load(int i, int size, Consumer<Bitmap> ready);

        /** Shows the pictures alone, without a CD case around them. */
        default boolean bare() {
            return false;
        }
    }

    /** Follows the covers; {@link #target} says where a chosen one lands, or null to grow in place. */
    public interface Listener {
        void selected(int i);

        RectF target(int i);

        void lifting(float t);

        void open(int i);
    }

    private static final int WINDOW = 4;
    private static final float ANGLE = 52f;

    private final Covers covers;
    private final Listener listener;
    private final HashMap<Integer, Bitmap> art = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Camera camera = new Camera();
    private final Matrix matrix = new Matrix();
    private final Rect source = new Rect();
    private Shader disc;
    private final RectF box = new RectF(), cover = new RectF();
    private final float density;
    private final int slop;

    private float position, size, downX, lastX, downPosition;
    private int selected;
    private boolean dragging, scrubbing, caught, loadPosted;
    private VelocityTracker velocity;
    private ValueAnimator settle, rise;
    private RectF target;
    private float lift;

    public CoverFlow(Context context, Covers covers, int start, Listener listener) {
        super(context);
        this.covers = covers;
        this.listener = listener;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        position = selected = clampIndex(start);
        camera.setLocation(0, 0, -9 * density);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1, density * .8f));
        setClickable(true);
    }

    private int clampIndex(int i) {
        return Math.max(0, Math.min(covers.count() - 1, i));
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
        return Math.max(26 * density, trackWidth() / covers.count());
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        size = Math.max(1, Math.min(w * .5f, (h - 44 * density) * .84f));
        art.clear();
        gloss.setShader(new LinearGradient(-size / 2, -size / 2, size / 4, size / 2,
                new int[]{0x38ffffff, 0x12ffffff, 0x00ffffff}, new float[]{0, .42f, .43f}, Shader.TileMode.CLAMP));
        disc = new SweepGradient(0, 0, new int[]{0xffc9ced6, 0xff8d95a3, 0xffe9ecf2, 0xff9aa6b8, 0xffd9cfe0, 0xff8d95a3, 0xffc9ced6}, null);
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
        if (i < 0 || i >= covers.count() || art.containsKey(i)) return;
        art.put(i, null);
        covers.load(i, Math.round(size), b -> {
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
            listener.selected(now);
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
        if (rise != null) rise.cancel();
        super.onDetachedFromWindow();
    }

    private void scrub(float x) {
        float room = trackWidth() - thumbWidth();
        if (room <= 0) return;
        float f = Math.max(0, Math.min(1, (x - trackLeft() - thumbWidth() / 2) / room));
        moveTo(f * (covers.count() - 1));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (rise != null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                caught = settle != null && settle.isRunning();
                stop();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(e);
                downX = lastX = e.getX();
                downPosition = position;
                dragging = false;
                scrubbing = covers.count() > 1 && e.getY() > scrubTop();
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
                    boolean beyond = position + step < 0 || position + step > covers.count() - 1;
                    moveTo(Math.max(-.4f, Math.min(covers.count() - .6f, position + (beyond ? step * .35f : step))));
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
        raise();
        return true;
    }

    private void raise() {
        if (rise != null) return;
        int chosen = selected;
        target = listener.target(chosen);
        rise = ValueAnimator.ofFloat(0, 1);
        rise.setDuration(560);
        rise.setInterpolator(new PathInterpolator(.4f, 0, .15f, 1));
        rise.addUpdateListener(a -> {
            lift = (float) a.getAnimatedValue();
            listener.lifting(lift);
            invalidate();
        });
        rise.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) listener.open(chosen);
            }
        });
        rise.start();
    }

    /** Puts a raised cover back in the row. */
    public void lower() {
        rise = null;
        lift = 0;
        listener.lifting(0);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int near = clampIndex(Math.round(position));
        for (int d = WINDOW; d > 0; d--) {
            drawCase(canvas, near - d);
            drawCase(canvas, near + d);
        }
        drawCase(canvas, near);
        if (covers.count() > 1 && lift < 1) drawTrack(canvas);
    }

    private void drawCase(Canvas canvas, int i) {
        if (i < 0 || i >= covers.count()) return;
        float d = i - position, side = Math.max(-1, Math.min(1, d)), turn = Math.abs(side);
        float x = getWidth() / 2f + side * size * 1.12f + (d - side) * size * .5f;
        if (x < -size || x > getWidth() + size) return;
        float scale = 1 - .1f * turn, y = scrubTop() / 2, frame = 1;
        boolean raised = lift > 0 && i == selected;
        if (raised) {
            if (target != null) {
                x += (target.centerX() - x) * lift;
                y += (target.centerY() - y) * lift;
                scale += (target.width() / size - 1) * lift;
                frame = 1 - Math.max(0, (lift - .6f) / .4f);
            } else scale += .14f * lift;
        } else if (lift > 0) {
            x += Math.signum(d) * size * lift;
            if (lift >= .98f) return;
        }

        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        camera.save();
        camera.rotateY(-side * ANGLE);
        if (raised && !covers.bare()) camera.rotateX(360 * lift);
        camera.getMatrix(matrix);
        camera.restore();
        canvas.concat(matrix);

        if (covers.bare()) {
            Bitmap icon = art.get(i);
            if (icon != null) {
                cover.set(-size * .38f, -size * .38f, size * .38f, size * .38f);
                picture.setAlpha(Math.round(255 * (1 - .55f * turn)));
                canvas.drawBitmap(icon, null, cover, picture);
                picture.setAlpha(255);
            }
            canvas.restore();
            return;
        }

        float half = size / 2, hinge = size * .075f, rim = size * .018f, r = 2 * density;
        box.set(-half - hinge, -half - rim, half + rim, half + rim);
        int alpha = Math.round(255 * frame);
        if (raised && lift > .25f && lift < .75f) {
            drawBack(canvas, r);
            canvas.restore();
            return;
        }
        fill.setColor(alpha << 24 | 0x2b2e33);
        canvas.drawRoundRect(box, r, r, fill);
        fill.setColor(alpha << 24 | 0x16181b);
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
        gloss.setAlpha(alpha);
        canvas.drawRect(cover, gloss);
        line.setColor(Math.round(0x66 * frame) << 24 | 0xffffff);
        canvas.drawRoundRect(box, r, r, line);
        if (turn > 0) {
            fill.setColor(((int) (turn * 110) << 24));
            canvas.drawRoundRect(box, r, r, fill);
        }
        canvas.restore();
    }

    private void drawBack(Canvas canvas, float r) {
        fill.setColor(0xff22252a);
        canvas.drawRoundRect(box, r, r, fill);
        fill.setShader(disc);
        canvas.drawCircle(0, 0, size * .46f, fill);
        fill.setShader(null);
        fill.setColor(0xff22252a);
        canvas.drawCircle(0, 0, size * .07f, fill);
        line.setColor(0x55ffffff);
        canvas.drawCircle(0, 0, size * .16f, line);
        canvas.drawCircle(0, 0, size * .46f, line);
        canvas.drawRoundRect(box, r, r, line);
    }

    private void drawTrack(Canvas canvas) {
        int alpha = Math.round(255 * Math.max(0, 1 - lift * 2));
        float y = scrubTop() + 22 * density, left = trackLeft(), h = 1.5f * density;
        fill.setColor(alpha / 4 << 24 | 0xffffff);
        canvas.drawRoundRect(left, y - h, left + trackWidth(), y + h, h, h, fill);
        float at = Math.max(0, Math.min(1, position / (covers.count() - 1)));
        float start = left + at * (trackWidth() - thumbWidth());
        fill.setColor(alpha << 24 | (scrubbing ? Palette.PLAYER_TEXT : 0xffa4a7ab) & 0xffffff);
        canvas.drawRoundRect(start, y - h * 1.5f, start + thumbWidth(), y + h * 1.5f, h, h, fill);
    }
}
