package com.example.akplayer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.ViewGroup;

/**
 * A smooth line through the band handles, drawn behind the sliders.
 */
public final class EqCurveView extends View {
    private final ViewGroup bands;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path area = new Path();

    public EqCurveView(Context context, ViewGroup bands, int color) {
        super(context);
        this.bands = bands;
        float d = context.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * d);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(color);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor((color & 0x00ffffff) | 0x2e000000);
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = bands.getChildCount();
        if (n < 2) return;
        float[] x = new float[n], y = new float[n];
        float zero = 0;
        for (int i = 0; i < n; i++) {
            EqBandView b = (EqBandView) bands.getChildAt(i);
            x[i] = bands.getLeft() + b.getLeft() + b.getWidth() / 2f;
            y[i] = bands.getTop() + b.getTop() + b.thumbY();
            zero = bands.getTop() + b.getTop() + b.zeroY();
        }
        path.reset();
        path.moveTo(x[0], y[0]);
        for (int i = 0; i < n - 1; i++) {
            float x0 = i > 0 ? x[i - 1] : x[i], y0 = i > 0 ? y[i - 1] : y[i];
            float x3 = i + 2 < n ? x[i + 2] : x[i + 1], y3 = i + 2 < n ? y[i + 2] : y[i + 1];
            path.cubicTo(x[i] + (x[i + 1] - x0) / 6f, y[i] + (y[i + 1] - y0) / 6f,
                    x[i + 1] - (x3 - x[i]) / 6f, y[i + 1] - (y3 - y[i]) / 6f, x[i + 1], y[i + 1]);
        }
        area.set(path);
        area.lineTo(x[n - 1], zero);
        area.lineTo(x[0], zero);
        area.close();
        c.drawPath(area, fill);
        c.drawPath(path, line);
    }
}
