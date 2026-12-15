package dev.wifidiorama;

import static dev.wifidiorama.FloorPlan.*;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Random;

public class FloorPlanTest {
    @Test
    public void showroomUsesExactPartitionAndRejectsOutside() {
        FloorPlan p = FloorPlan.showroom();
        assertEquals(0, p.roomAt(5.999f, 3.6f));
        assertEquals(1, p.roomAt(5.999f, 3.599f));
        assertEquals(2, p.roomAt(6, 3.599f));
        assertEquals(3, p.roomAt(6, 3.6f));
        assertEquals(3, p.roomAt(W, D));
        assertEquals(-1, p.roomAt(-.001f, 2));
        assertEquals(-1, p.roomAt(W, D + .01f));
        assertEquals(-1, p.roomAt(Float.NaN, 2));
        assertEquals(-1, p.roomAt(5, Float.POSITIVE_INFINITY));
        for (int id = 0; id < 4; id++) assertInside(p, id);
    }

    @Test
    public void customRoomsExcludeHolesAndAlwaysHaveAnInsideMarker() {
        FloorPlan p = FloorPlan.blank();
        for (int x = 0; x < W; x++) {
            p.paint(x, 2);
            p.paint(x + W * (D - 1), 2);
        }
        for (int z = 1; z < D - 1; z++) p.paint(W * z, 2);
        assertEquals(-1, p.roomAt(5, 4));
        assertEquals(2, p.roomAt(W, D));
        assertFalse(p.hasRoom(1));
        assertNull(p.center(1));
        assertNull(p.center(4));
        assertInside(p, 2);
    }

    @Test
    public void furnitureRotatesAndNeverClipsThroughWalls() {
        FloorPlan p = FloorPlan.blank();
        assertFalse(p.place(0, BED));
        p.paint(0, 0);
        p.paint(1, 1);
        p.paint(W, 0);
        p.paint(W + 1, 0);
        assertFalse(p.place(0, BED));
        assertTrue(p.place(0, SOFA));
        assertEquals(SOFA + TURNED, p.item(0));
        assertFalse(p.place(0, SOFA));
        assertEquals(SOFA + TURNED, p.item(0));
        p.paint(1, 0);
        assertTrue(p.place(0, SOFA));
        assertEquals(SOFA, p.item(0));
        assertTrue(p.place(1, BED));
        assertEquals(BED, p.item(0));
        assertTrue(p.place(W + 1, BED));
        assertEquals(BED + TURNED, p.item(0));
        assertEquals(0, p.anchor(W + 1));
        assertTrue(p.paint(W + 1, 1));
        assertEquals(-1, p.anchor(0));
    }

    @Test
    public void edgePlacementsAndEraseRespectFootprints() {
        FloorPlan p = FloorPlan.blank();
        assertTrue(p.paint(W - 1, 2));
        assertTrue(p.paint(W, 2));
        assertFalse(p.place(W - 1, SOFA));
        assertTrue(p.paint(W - 2, 2));
        assertTrue(p.place(W - 1, SOFA));
        assertEquals(W - 2, p.anchor(W - 1));
        assertFalse(p.erase(W, true));
        assertTrue(p.erase(W - 1, true));
        assertEquals(-1, p.anchor(W - 2));
        assertEquals(3, p.area());
        assertTrue(p.erase(W - 1, false));
        assertEquals(2, p.area());
        assertFalse(p.place(W - 1, TABLE));
    }

    @Test
    public void duplicateNamesAndCorruptStorageCannotChangeSavedLayout() {
        FloorPlan p = FloorPlan.blank();
        p.fillExample();
        assertFalse(p.rename(0, "书房"));
        assertFalse(p.rename(0, "主|卧"));
        assertFalse(p.rename(0, "名称超过四字"));
        assertTrue(p.rename(0, "茶室"));
        FloorPlan copy = p.copy();
        assertTrue(copy.rename(0, "花园"));
        assertTrue(copy.erase(0, false));
        assertEquals("茶室", p.roomName(0));
        assertEquals(SIZE, p.area());
        String raw = p.encode();
        assertEquals(raw, FloorPlan.decode(raw).encode());
        assertFalse(FloorPlan.decode(raw.substring(1)).custom());
        assertFalse(FloorPlan.decode(raw.replace("茶室", "餐厨")).custom());
        assertFalse(FloorPlan.decode(raw.substring(0, raw.length() - 1) + "3").custom());
        assertFalse(FloorPlan.decode(FloorPlan.blank().encode()).custom());
    }

    @Test
    public void randomizedBrushEditsAlwaysRoundTripAndProduceValidTriangles() {
        Random random = new Random(20261215);
        FloorPlan p = FloorPlan.blank();
        p.fillExample();
        for (int n = 0; n < 1200; n++) {
            int i = random.nextInt(SIZE);
            switch (random.nextInt(3)) {
                case 0:
                    p.paint(i, random.nextInt(4));
                    break;
                case 1:
                    p.erase(i, random.nextBoolean());
                    break;
                default:
                    p.place(i, 1 + random.nextInt(4));
                    break;
            }
            String raw = p.encode();
            assertEquals(raw, FloorPlan.decode(raw).encode());
        }
        Shapes mesh = new Shapes();
        p.build(mesh);
        assertTrue(mesh.size > 0);
        assertEquals(0, mesh.size % (3 * Shapes.STRIDE));
        for (int i = 0; i < mesh.size; i++) assertTrue(Float.isFinite(mesh.data[i]));
    }

    private static void assertInside(FloorPlan p, int id) {
        float[] marker = p.center(id);
        assertNotNull(marker);
        assertEquals(id, p.roomAt(marker[0], marker[1]));
    }
}
