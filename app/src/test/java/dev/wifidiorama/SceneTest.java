package dev.wifidiorama;

import static org.junit.Assert.*;

import org.junit.Test;

public class SceneTest {
    @Test
    public void floorPickingMatchesRenderedPixelsEvenWhenZoomed() {
        for (float pitch : new float[] {.39f, .85f, 1.57f})
            for (float yaw = -3.14f; yaw < 3.14f; yaw += .32f) {
                Camera c = new Camera(1080, 1333, yaw, pitch, 1.72f, 4, 5);
                float[] m = c.matrix();
                for (int i = 0; i <= 11; i++)
                    for (int j = 0; j <= 8; j++) {
                        float screenX = (1 + m[0] * i + m[8] * j + m[12]) * 540;
                        float screenY = (1 - (m[1] * i + m[9] * j + m[13])) * 666.5f;
                        assertEquals(c.px(i, j), screenX, .001f);
                        assertEquals(c.py(i, 0, j), screenY, .001f);
                        float[] ground = c.ground(screenX, screenY);
                        assertEquals(i, ground[0], .00001f);
                        assertEquals(j, ground[1], .00001f);
                    }
            }
    }

    @Test
    public void pathsUseDoorsAndLoopWithoutPositionJumps() {
        for (int id = 0; id < 3; id++) {
            Motion.Pose prev = Motion.at(id, -.01f);
            for (int tick = 0; tick <= 6000; tick++) {
                Motion.Pose q = Motion.at(id, tick * .01f);
                assertTrue(Math.hypot(q.x - prev.x, q.z - prev.z) < .027);
                if (Math.abs(q.x - 6) < .08f)
                    assertTrue(q.z > 1.44f && q.z < 2.75f || q.z > 4.69f && q.z < 6);
                if (Math.abs(q.z - 3.6f) < .076f)
                    assertTrue(q.x > 3.82f && q.x < 5.85f || q.x > 6.19f && q.x < 7.70f);
                for (int j = id + 1; j < 3; j++) {
                    Motion.Pose other = Motion.at(j, tick * .01f);
                    assertTrue(
                            "Collision at " + tick,
                            Math.hypot(q.x - other.x, q.z - other.z) > (j == 2 ? .42 : .62));
                }
                assertTrue(q.z >= 0 && q.z <= 8 && q.x >= 0 && q.x <= 11);
                prev = q;
            }
        }
    }

    @Test
    public void geometryContainsOnlyFiniteTriangles() {
        Shapes s = Apartment.model(null);
        assertTrue(s.size > 21 * 10000);
        assertEquals(0, s.size % 21);
        for (int i = 0; i < s.size; i++) assertTrue(Float.isFinite(s.data[i]));
    }

    @Test
    public void signalBandsAreOrderedAtBoundaries() {
        assertEquals(Readings.hue(-55), Readings.hue(-30));
        assertNotEquals(Readings.hue(-55), Readings.hue(-56));
        assertNotEquals(Readings.hue(-67), Readings.hue(-68));
        assertNotEquals(Readings.hue(-77), Readings.hue(-78));
    }
}
