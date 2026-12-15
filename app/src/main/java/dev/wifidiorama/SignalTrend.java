package dev.wifidiorama;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import dev.wifidiorama.radio.WifiSurvey;

/** Up to 30 foreground link readings. No padding with synthetic measurements. */
final class SignalTrend extends View {
    private final int[] values = new int[30];
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int size;
    private WifiSurvey.Link previous;

    SignalTrend(Context c) {
        super(c);
        setContentDescription("最近 30 次连接信号读数，向上表示增强");
        p.setStrokeWidth(1.65f * getResources().getDisplayMetrics().density);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    void receive(WifiSurvey.Link link) {
        if (previous == link) return;
        previous = link;
        if (link == null) size = 0;
        else {
            if (size == values.length) {
                System.arraycopy(values, 1, values, 0, size - 1);
                size--;
            }
            values[size++] = link.rssi;
        }
        invalidate();
    }

    private float y(int v) {
        return getHeight() * (.83f - .66f * Math.max(0, Math.min(1, (v + 95) / 65f)));
    }

    @Override
    protected void onDraw(Canvas c) {
        if (size == 0) return;
        float end = getWidth() - p.getStrokeWidth() * 2,
                delta = (end - p.getStrokeWidth() * 2) / (values.length - 1);
        p.setColor(0xFFD7EAE4);
        c.drawLine(0, getHeight() * .5f, end, getHeight() * .5f, p);
        for (int i = 1; i < size; i++) {
            float x = end - (size - i) * delta;
            p.setColor(Readings.hue(values[i]));
            c.drawLine(x, y(values[i - 1]), x + delta, y(values[i]), p);
        }
        p.setColor(Readings.hue(values[size - 1]));
        c.drawCircle(end, y(values[size - 1]), p.getStrokeWidth() * 1.45f, p);
    }
}
