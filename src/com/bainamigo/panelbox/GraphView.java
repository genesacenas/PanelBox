package com.bainamigo.panelbox;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** Rolling 60-sample sparkline with a soft gradient fill. */
final class GraphView extends View {
    private static final int N = 60;

    private final float[] v = new float[N];
    private int count = 0;
    private final boolean auto;
    private final int color;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    /** auto = scale to the largest recent value; otherwise fixed 0..100. */
    GraphView(Context c, int color, boolean auto) {
        super(c);
        this.color = color;
        this.auto = auto;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(color);
        fill.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        int rgb = color & 0x00FFFFFF;
        fill.setShader(new LinearGradient(0, 0, 0, h, rgb | 0x55000000, rgb, Shader.TileMode.CLAMP));
    }

    void push(float x) {
        System.arraycopy(v, 1, v, 0, N - 1);
        v[N - 1] = x;
        if (count < N) count++;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        if (count < 2) return;
        float w = getWidth();
        float h = getHeight();
        float pad = line.getStrokeWidth();
        float max = 100f;
        if (auto) {
            max = 1f;
            for (int i = N - count; i < N; i++) if (v[i] > max) max = v[i];
            max *= 1.15f;
        }
        float step = w / (N - 1);
        linePath.reset();
        fillPath.reset();
        int first = N - count;
        for (int i = first; i < N; i++) {
            float x = i * step;
            float y = h - pad - (Math.min(v[i], max) / max) * (h - 2 * pad);
            if (i == first) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, h);
                fillPath.lineTo(x, y);
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }
        fillPath.lineTo((N - 1) * step, h);
        fillPath.close();
        cv.drawPath(fillPath, fill);
        cv.drawPath(linePath, line);
    }
}
