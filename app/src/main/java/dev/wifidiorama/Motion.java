package dev.wifidiorama;

/** Routes use keyframes [time, x, z]. Identical adjacent locations are intentional pauses. */
public final class Motion {
    public static final int DURATION = 60;
    private static final float[][][] PATHS = {
        {
            {0, 4.17f, 1.55f},
            {3, 4.17f, 1.55f},
            {4, 4.17f, 2.1f},
            {6, 5.15f, 2.1f},
            {10, 5.15f, 5.35f},
            {12, 3.91f, 5.35f},
            {13, 3.91f, 6.1f},
            {16, 3.91f, 6.1f},
            {17, 3.91f, 5.35f},
            {21, 6.72f, 5.35f},
            {24, 6.72f, 2.1f},
            {26, 7.62f, 2.1f},
            {30, 7.62f, 2.1f},
            {32, 6.72f, 2.1f},
            {34, 5.14f, 2.1f},
            {38, 5.14f, 5.35f},
            {40, 3.91f, 5.35f},
            {41, 3.91f, 6.12f},
            {45, 3.91f, 6.12f},
            {46, 3.91f, 5.35f},
            {48, 5.17f, 5.35f},
            {53, 5.17f, 2.1f},
            {55, 4.17f, 2.1f},
            {56, 4.17f, 1.55f},
            {60, 4.17f, 1.55f}
        },
        {
            {0, 9.8f, 7.16f}, {3, 7.52f, 7.16f}, {6, 7.52f, 5.35f}, {7, 6.72f, 5.35f},
            {11, 6.72f, 2.1f}, {13, 7.62f, 2.1f}, {15, 7.62f, 2.1f}, {17, 6.72f, 2.1f},
            {19, 5.15f, 2.1f}, {21, 4.17f, 2.1f}, {23, 4.17f, 1.55f}, {34, 4.17f, 1.55f},
            {35, 4.17f, 2.1f}, {39, 6.72f, 2.1f}, {42, 7.62f, 2.1f}, {44, 7.62f, 2.1f},
            {46, 6.72f, 2.1f}, {50, 6.72f, 5.35f}, {51, 7.52f, 5.35f}, {54, 7.52f, 7.16f},
            {57, 9.8f, 7.16f}, {60, 9.8f, 7.16f}
        },
        {
            {0, 3.28f, 6.14f},
            {1, 3.9f, 6.14f},
            {2, 3.9f, 5.74f},
            {5, 6.48f, 5.74f},
            {7, 6.48f, 7.15f},
            {11, 9.8f, 7.15f},
            {15, 9.8f, 7.15f},
            {19, 6.48f, 7.15f},
            {25, 6.48f, 7.15f},
            {28, 6.48f, 5.72f},
            {30, 5.59f, 5.72f},
            {34, 5.59f, 3.05f},
            {37, 5.59f, 3.05f},
            {38, 5.59f, 2.43f},
            {39, 4.32f, 2.43f},
            {42, 6.98f, 2.43f},
            {45, 6.98f, 5.72f},
            {48, 6.98f, 6.58f},
            {53, 6.98f, 6.58f},
            {54, 6.98f, 5.75f},
            {57, 3.91f, 5.75f},
            {58, 3.91f, 6.14f},
            {59, 3.28f, 6.14f},
            {60, 3.28f, 6.14f}
        }
    };

    public static final class Pose {
        public final float x, z, angle, phase;
        public final boolean moving;

        public Pose(float x, float z, float angle, float phase, boolean moving) {
            this.x = x;
            this.z = z;
            this.angle = angle;
            this.phase = phase;
            this.moving = moving;
        }
    }

    public static Pose at(int id, float seconds) {
        return sampleRoute(PATHS[id], seconds, id == 2 ? 22f : 9.4f, id == 0 ? 2.8f : -1.57f);
    }

    public static Pose sampleRoute(
            float[][] route, float seconds, float phaseScale, float initialAngle) {
        if (!Float.isFinite(seconds)) throw new IllegalArgumentException("Non-finite time");
        if (route == null || route.length == 0) {
            return new Pose(5.5f, 4f, initialAngle, 0f, false);
        }
        if (route.length == 1) {
            return new Pose(route[0][1], route[0][2], initialAngle, 0f, false);
        }
        float duration = route[route.length - 1][0];
        if (duration <= 0f) duration = DURATION;
        float t = ((seconds % duration) + duration) % duration;
        float dist = 0, angle = initialAngle;
        for (int i = 1; i < route.length; i++) {
            float[] a = route[i - 1], b = route[i];
            float dx = b[1] - a[1], dz = b[2] - a[2], d = (float) Math.hypot(dx, dz);
            float heading = d > 0 ? (float) Math.atan2(dx, dz) : angle;
            if (t < b[0]) {
                float span = Math.max(.0001f, b[0] - a[0]);
                float u = (t - a[0]) / span;
                float turn = Math.min(1, (t - a[0]) / .22f);
                angle +=
                        turn
                                * (float)
                                        Math.atan2(
                                                Math.sin(heading - angle),
                                                Math.cos(heading - angle));
                return new Pose(
                        a[1] + u * dx,
                        a[2] + u * dz,
                        angle,
                        (dist + d * u) * phaseScale,
                        d > 0);
            }
            dist += d;
            angle = heading;
        }
        float[] last = route[route.length - 1];
        return new Pose(last[1], last[2], angle, dist * phaseScale, false);
    }
}
