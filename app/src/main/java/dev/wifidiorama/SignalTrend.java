package dev.wifidiorama;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import dev.wifidiorama.radio.WifiSurvey;

import java.util.Arrays;

/** Up to 30 foreground link readings. No padding with synthetic measurements. */
public final class SignalTrend extends View {
    public static final class TrendStats {
        public final int count,
                minRssi,
                maxRssi,
                latestRssi,
                latestFreqMHz,
                latestSpeedMbps,
                maxDropDb,
                bandSwitches;
        public final float avgRssi, stdDevRssi;
        public final int[] recentRssi;

        TrendStats(
                int count,
                int minRssi,
                int maxRssi,
                int latestRssi,
                int latestFreqMHz,
                int latestSpeedMbps,
                int maxDropDb,
                int bandSwitches,
                float avgRssi,
                float stdDevRssi,
                int[] recentRssi) {
            this.count = count;
            this.minRssi = minRssi;
            this.maxRssi = maxRssi;
            this.latestRssi = latestRssi;
            this.latestFreqMHz = latestFreqMHz;
            this.latestSpeedMbps = latestSpeedMbps;
            this.maxDropDb = maxDropDb;
            this.bandSwitches = bandSwitches;
            this.avgRssi = avgRssi;
            this.stdDevRssi = stdDevRssi;
            this.recentRssi = recentRssi;
        }
    }

    private final int[] values = new int[30];
    private final int[] freqs = new int[30];
    private final int[] speeds = new int[30];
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
                System.arraycopy(freqs, 1, freqs, 0, size - 1);
                System.arraycopy(speeds, 1, speeds, 0, size - 1);
                size--;
            }
            values[size] = link.rssi;
            freqs[size] = link.frequency;
            speeds[size] = link.speed;
            size++;
        }
        invalidate();
    }

    private static int bandOf(int freqMHz) {
        if (freqMHz <= 0) return 0;
        if (freqMHz < 3000) return 24;
        if (freqMHz < 5925) return 50;
        return 60;
    }

    public TrendStats stats() {
        if (size == 0) {
            return new TrendStats(0, 0, 0, 0, 0, 0, 0, 0, 0f, 0f, new int[0]);
        }
        int min = values[0], max = values[0], maxDrop = 0, switches = 0;
        double sum = 0;
        int prevBand = bandOf(freqs[0]);
        for (int i = 0; i < size; i++) {
            int v = values[i];
            if (v < min) min = v;
            if (v > max) max = v;
            sum += v;
            if (i > 0) {
                int drop = values[i - 1] - v;
                if (drop > maxDrop) maxDrop = drop;
                int b = bandOf(freqs[i]);
                if (prevBand > 0 && b > 0 && b != prevBand) switches++;
                if (b > 0) prevBand = b;
            }
        }
        double avg = sum / size, sq = 0;
        for (int i = 0; i < size; i++) {
            double d = values[i] - avg;
            sq += d * d;
        }
        float std = (float) Math.sqrt(sq / size);
        return new TrendStats(
                size,
                min,
                max,
                values[size - 1],
                freqs[size - 1],
                speeds[size - 1],
                maxDrop,
                switches,
                (float) avg,
                std,
                Arrays.copyOf(values, size));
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
