package dev.wifidiorama;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;

import java.util.ArrayList;

/** User-placed readings. Interpolate only in the measured room, within two grid units. */
final class Readings {
    static final class Point {
        final float x, z;
        final int rssi;

        Point(float x, float z, int rssi) {
            this.x = x;
            this.z = z;
            this.rssi = rssi;
        }
    }

    final ArrayList<Point> points = new ArrayList<>();
    final SharedPreferences store;
    Bitmap texture;

    Readings(Context c, FloorPlan plan) {
        store = c.getSharedPreferences("diomap_v1", Context.MODE_PRIVATE);
        for (String record : store.getString("points", "").split(";")) {
            String[] fields = record.split(",");
            if (fields.length != 3) continue;
            try {
                float x = Float.parseFloat(fields[0]), z = Float.parseFloat(fields[1]);
                int rssi = Integer.parseInt(fields[2]);
                if (plan.roomAt(x, z) >= 0 && rssi < 0 && rssi > -127)
                    points.add(new Point(x, z, rssi));
            } catch (NumberFormatException ignore) {
                /* Skip incomplete records. */
            }
        }
        bake(plan);
    }

    void add(FloorPlan plan, float x, float z, int rssi) {
        if (plan.roomAt(x, z) < 0 || rssi >= 0 || rssi <= -127) return;
        if (points.size() >= 160) points.remove(0);
        points.add(new Point(x, z, rssi));
        save(plan);
    }

    void undo(FloorPlan plan) {
        if (!points.isEmpty()) points.remove(points.size() - 1);
        save(plan);
    }

    void clear(FloorPlan plan) {
        points.clear();
        save(plan);
    }

    private void save(FloorPlan plan) {
        StringBuilder out = new StringBuilder();
        for (Point p : points)
            out.append(p.x).append(',').append(p.z).append(',').append(p.rssi).append(';');
        store.edit().putString("points", out.toString()).apply();
        bake(plan);
    }

    static int hue(float db) {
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
