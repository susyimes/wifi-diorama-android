package dev.wifidiorama;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

/** User-placed readings. Interpolate only in the measured room, within two grid units. */
public final class Readings {
    public static final class Point {
        public final float x, z;
        public final int rssi, frequencyMHz, speedMbps;
        public final long timestampMs;

        public Point(float x, float z, int rssi) {
            this(x, z, rssi, 0, 0, 0L);
        }

        public Point(
                float x, float z, int rssi, int frequencyMHz, int speedMbps, long timestampMs) {
            this.x = x;
            this.z = z;
            this.rssi = rssi;
            this.frequencyMHz = Math.max(0, frequencyMHz);
            this.speedMbps = Math.max(0, speedMbps);
            this.timestampMs = Math.max(0L, timestampMs);
        }
    }

    public final ArrayList<Point> points = new ArrayList<>();
    final SharedPreferences store;
    public Bitmap texture;

    public Readings(Context c, FloorPlan plan) {
        store = c.getSharedPreferences("diomap_v1", Context.MODE_PRIVATE);
        points.addAll(decodePoints(store.getString("points", ""), plan));
        bake(plan);
    }

    public static List<Point> decodePoints(String raw, FloorPlan plan) {
        List<Point> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String record : raw.split(";")) {
            if (record.isEmpty()) continue;
            String[] fields = record.split(",");
            if (fields.length != 3 && fields.length != 6) continue;
            try {
                float x = Float.parseFloat(fields[0]), z = Float.parseFloat(fields[1]);
                int rssi = Integer.parseInt(fields[2]);
                int freq = fields.length == 6 ? Integer.parseInt(fields[3]) : 0;
                int speed = fields.length == 6 ? Integer.parseInt(fields[4]) : 0;
                long ts = fields.length == 6 ? Long.parseLong(fields[5]) : 0L;
                if (plan.roomAt(x, z) >= 0 && rssi < 0 && rssi > -127)
                    out.add(new Point(x, z, rssi, freq, speed, ts));
            } catch (NumberFormatException ignore) {
                /* Skip incomplete records. */
            }
        }
        return out;
    }

    public static String encodePoints(List<Point> list) {
        StringBuilder out = new StringBuilder();
        for (Point p : list) {
            out.append(p.x).append(',').append(p.z).append(',').append(p.rssi);
            if (p.frequencyMHz > 0 || p.speedMbps > 0 || p.timestampMs > 0L) {
                out.append(',')
                        .append(p.frequencyMHz)
                        .append(',')
                        .append(p.speedMbps)
                        .append(',')
                        .append(p.timestampMs);
            }
            out.append(';');
        }
        return out.toString();
    }

    public void add(FloorPlan plan, float x, float z, int rssi) {
        add(plan, x, z, rssi, 0, 0, System.currentTimeMillis());
    }

    public void add(
            FloorPlan plan,
            float x,
            float z,
            int rssi,
            int frequencyMHz,
            int speedMbps,
            long timestampMs) {
        if (plan.roomAt(x, z) < 0 || rssi >= 0 || rssi <= -127) return;
        if (points.size() >= 160) points.remove(0);
        points.add(new Point(x, z, rssi, frequencyMHz, speedMbps, timestampMs));
        save(plan);
    }

    public void undo(FloorPlan plan) {
        if (!points.isEmpty()) points.remove(points.size() - 1);
        save(plan);
    }

    public void clear(FloorPlan plan) {
        points.clear();
        save(plan);
    }

    private void save(FloorPlan plan) {
        store.edit().putString("points", encodePoints(points)).apply();
        bake(plan);
    }

    public static int hue(float db) {
        if (db >= -55) return 0xFF009C7C;
        if (db >= -67) return 0xFF55BD40;
        if (db >= -77) return 0xFFF29B27;
        return 0xFFE35342;
    }

    private void bake(FloorPlan plan) {
        if (points.isEmpty()) {
            texture = null;
            return;
        }
        int w = 110, h = 80;
        int[] pixels = new int[w * h], rooms = new int[points.size()];
        for (int k = 0; k < rooms.length; k++) {
            Point p = points.get(k);
            rooms[k] = plan.roomAt(p.x, p.z);
        }
        for (int i = 0; i < w * h; i++) {
            float x = (i % w + .5f) / 10, z = (i / w + .5f) / 10, weight = 0, total = 0, min = 4;
            int id = plan.roomAt(x, z);
            if (id == -1) continue;
            for (int k = 0; k < rooms.length; k++) {
                if (rooms[k] != id) continue;
                Point p = points.get(k);
                float dx = p.x - x, dz = p.z - z, q = dx * dx + dz * dz;
                if (q >= 4) continue;
                float influence = (4 - q) / (.05f + q);
                weight += influence;
                total += p.rssi * influence;
                min = Math.min(q, min);
            }
            if (weight > 0)
                pixels[i] =
                        (hue(total / weight) & 0xFFFFFF) | (Math.round(157 * (1 - min / 4)) << 24);
        }
        texture = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
    }
}
