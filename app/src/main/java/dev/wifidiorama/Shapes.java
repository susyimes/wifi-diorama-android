package dev.wifidiorama;

import java.util.Arrays;

/** Small procedural mesh builder. Each vertex is position, lit linear approximation and opacity. */
public final class Shapes {
    public static final int STRIDE = 7;
    public float[] data = new float[8192];
    public int size;
    private static final float TAU = (float) (2 * Math.PI);
    private final float[] px = new float[24], pz = new float[24];

    private static float cos(float a) {
        return (float) Math.cos(a);
    }

    private static float sin(float a) {
        return (float) Math.sin(a);
    }

    private void v(float x, float y, float z, int color, float light, float a) {
        if (size + STRIDE > data.length) data = Arrays.copyOf(data, data.length * 2);
        data[size++] = x;
        data[size++] = y;
        data[size++] = z;
        data[size++] = (color >> 16 & 255) * light / 255f;
        data[size++] = (color >> 8 & 255) * light / 255f;
        data[size++] = (color & 255) * light / 255f;
        data[size++] = a;
    }

    private void quad(
            float ax,
            float ay,
            float az,
            float bx,
            float by,
            float bz,
            float cx,
            float cy,
            float cz,
            float dx,
            float dy,
            float dz,
            int color,
            float light) {
        v(ax, ay, az, color, light, 1);
        v(bx, by, bz, color, light, 1);
        v(cx, cy, cz, color, light, 1);
        v(ax, ay, az, color, light, 1);
        v(dx, dy, dz, color, light, 1);
        v(cx, cy, cz, color, light, 1);
    }

    void box(float x, float y, float z, float w, float h, float d, int rgb) {
        float l = x - w / 2,
                r = x + w / 2,
                b = y - h / 2,
                t = y + h / 2,
                f = z + d / 2,
                k = z - d / 2;
        quad(l, t, k, r, t, k, r, t, f, l, t, f, rgb, 1.035f);
        quad(l, b, k, r, b, k, r, b, f, l, b, f, rgb, .64f);
        quad(l, b, k, r, b, k, r, t, k, l, t, k, rgb, .78f);
        quad(l, b, f, r, b, f, r, t, f, l, t, f, rgb, .90f);
        quad(l, b, f, l, b, k, l, t, k, l, t, f, rgb, .93f);
        quad(r, b, f, r, b, k, r, t, k, r, t, f, rgb, .76f);
    }

    void roundBox(float x, float y, float z, float w, float h, float d, float corner, int rgb) {
        float r = Math.min(Math.min(w, d) / 2, corner);
        if (r <= .001f) {
            box(x, y, z, w, h, d, rgb);
            return;
        }
        int n = 0;
        for (int i = 0; i < 4; i++) {
            float cx = x + (i == 0 || i == 3 ? 1 : -1) * (w / 2 - r),
                    cz = z + (i < 2 ? 1 : -1) * (d / 2 - r);
            for (int j = 0; j <= 4; j++) {
                float a = (4 * i + j) * TAU / 16;
                px[n] = cx + r * cos(a);
                pz[n++] = cz + r * sin(a);
            }
        }
        extrude(x, y, z, n, h, rgb, false);
    }

    private void extrude(float x, float y, float z, int n, float h, int rgb, boolean cone) {
        float t = y + h / 2, b = y - h / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float dx = px[i] - px[j], dz = pz[i] - pz[j];
            float len = (float) Math.sqrt(dx * dx + dz * dz);
            if (len < .00001f) continue;
            float l = .844f - (.094f * dz + .052f * dx) / len;
            v(x, b, z, rgb, .65f, 1);
            v(px[i], b, pz[i], rgb, .65f, 1);
            v(px[j], b, pz[j], rgb, .65f, 1);
            if (cone) {
                v(x, t, z, rgb, l, 1);
                v(px[i], b, pz[i], rgb, l, 1);
                v(px[j], b, pz[j], rgb, l, 1);
            } else {
                v(x, t, z, rgb, 1.03f, 1);
                v(px[i], t, pz[i], rgb, 1.03f, 1);
                v(px[j], t, pz[j], rgb, 1.03f, 1);
                quad(px[i], b, pz[i], px[j], b, pz[j], px[j], t, pz[j], px[i], t, pz[i], rgb, l);
            }
        }
    }

    private void circular(float x, float y, float z, float r, float h, int color, boolean cone) {
        int n = r < .09f ? 10 : 20;
        for (int i = 0; i < n; i++) {
            px[i] = x + r * cos(i * TAU / n);
            pz[i] = z + r * sin(i * TAU / n);
        }
        extrude(x, y, z, n, h, color, cone);
    }

    void cylinder(float x, float y, float z, float r, float h, int rgb) {
        circular(x, y, z, r, h, rgb, false);
    }

    void cone(float x, float y, float z, float r, float h, int rgb) {
        circular(x, y, z, r, h, rgb, true);
    }

    void ellipsoid(float x, float y, float z, float rx, float ry, float rz, int color) {
        int n = rx + ry + rz > .45f ? 14 : 9, m = n / 2 + 1;
        for (int j = 0; j < m; j++) {
            float t0 = (j / (float) m - .5f) * TAU * .5f,
                    t1 = ((j + 1) / (float) m - .5f) * TAU * .5f;
            float y0 = sin(t0), y1 = sin(t1), r0 = cos(t0), r1 = cos(t1);
            for (int i = 0; i < n; i++) {
                float a = TAU * i / n,
                        b = TAU * (i + 1) / n,
                        xa = cos(a),
                        za = sin(a),
                        xb = cos(b),
                        zb = sin(b);
                float l0 = light(xa * r0, y0, za * r0), l1 = light(xb * r0, y0, zb * r0);
                float l2 = light(xb * r1, y1, zb * r1), l3 = light(xa * r1, y1, za * r1);
                v(x + rx * xa * r0, y + ry * y0, z + rz * za * r0, color, l0, 1);
                v(x + rx * xb * r0, y + ry * y0, z + rz * zb * r0, color, l1, 1);
                v(x + rx * xb * r1, y + ry * y1, z + rz * zb * r1, color, l2, 1);
                v(x + rx * xb * r1, y + ry * y1, z + rz * zb * r1, color, l2, 1);
                v(x + rx * xa * r1, y + ry * y1, z + rz * za * r1, color, l3, 1);
                v(x + rx * xa * r0, y + ry * y0, z + rz * za * r0, color, l0, 1);
            }
        }
    }

    private static float light(float x, float y, float z) {
        return .845f + .18f * y - .11f * x + .07f * z;
    }

    void rod(float x, float y, float z, float x2, float y2, float z2, float r, int color) {
        float dx = x2 - x, dy = y2 - y, dz = z2 - z;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < .0001f) return;
        dx /= len;
        dy /= len;
        dz /= len;
        float ux = dz, uz = -dx, q = (float) Math.hypot(ux, uz);
        if (q < .00001f) {
            ux = 1;
            uz = 0;
        } else {
            ux /= q;
            uz /= q;
        }
        float vx = dy * uz, vy = dz * ux - dx * uz, vz = -dy * ux;
        for (int i = 0; i < 8; i++) {
            float a = i * TAU / 8, b = (i + 1) * TAU / 8;
            float ax = r * (ux * cos(a) + vx * sin(a)),
                    ay = r * vy * sin(a),
                    az = r * (uz * cos(a) + vz * sin(a));
            float bx = r * (ux * cos(b) + vx * sin(b)),
                    by = r * vy * sin(b),
                    bz = r * (uz * cos(b) + vz * sin(b));
            float l = light(ax / r, ay / r, az / r);
            quad(
                    x + ax, y + ay, z + az, x + bx, y + by, z + bz, x2 + bx, y2 + by, z2 + bz,
                    x2 + ax, y2 + ay, z2 + az, color, l);
            v(x, y, z, color, .78f, 1);
            v(x + ax, y + ay, z + az, color, l, 1);
            v(x + bx, y + by, z + bz, color, l, 1);
            v(x2, y2, z2, color, .95f, 1);
            v(x2 + ax, y2 + ay, z2 + az, color, l, 1);
            v(x2 + bx, y2 + by, z2 + bz, color, l, 1);
        }
    }

    void shadow(float x, float z, float rx, float rz, float alpha) {
        for (int i = 0; i < 24; i++) {
            float a = i * TAU / 24, b = (i + 1) * TAU / 24;
            v(x, .031f, z, 0x372A25, 1, alpha);
            v(x + cos(a) * rx, .031f, z + sin(a) * rz, 0x372A25, 1, 0);
            v(x + cos(b) * rx, .031f, z + sin(b) * rz, 0x372A25, 1, 0);
        }
    }
}
