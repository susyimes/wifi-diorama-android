package dev.wifidiorama;

/** Orthographic camera, shared by the model, the annotations and touch picking. */
final class Camera {
    final float cx, cz, cy, sy, cp, sp, scale, width, height;

    Camera(float w, float h, float yaw, float pitch, float zoom, float x, float z) {
        width = Math.max(1, w);
        height = Math.max(1, h);
        cx = x;
        cz = z;
        cy = (float) Math.cos(yaw);
        sy = (float) Math.sin(yaw);
        cp = (float) Math.cos(pitch);
        sp = (float) Math.sin(pitch);
        float spanX = 11.6f * Math.abs(cy) + 8.6f * Math.abs(sy);
        float spanY = (11.6f * Math.abs(sy) + 8.6f * Math.abs(cy)) * sp + 2.9f * cp;
        scale = Math.min(width * .934f / spanX, height * .86f / spanY) * zoom;
    }

    float px(float x, float z) {
        return width * .5f + scale * ((x - cx) * cy - (z - cz) * sy);
    }

    float py(float x, float y, float z) {
        return height * .5f + scale * (((x - cx) * sy + (z - cz) * cy) * sp - (y - .71f) * cp);
    }

    float[] ground(float px, float py) {
        float u = (px - width * .5f) / scale, v = ((py - height * .5f) / scale - .71f * cp) / sp;
        return new float[] {cx + cy * u + sy * v, cz - sy * u + cy * v};
    }

    float[] matrix() {
        float u = 2 * scale / width, v = 2 * scale / height;
        return new float[] {
            cy * u,
            -sy * sp * v,
            -sy * cp / 32,
            0,
            0,
            cp * v,
            -sp / 32,
            0,
            -sy * u,
            -cy * sp * v,
            -cy * cp / 32,
            0,
            (cz * sy - cx * cy) * u,
            ((cx * sy + cz * cy) * sp - .71f * cp) * v,
            0,
            1
        };
    }
}
