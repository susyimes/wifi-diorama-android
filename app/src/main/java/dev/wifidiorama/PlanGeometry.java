package dev.wifidiorama;

import static dev.wifidiorama.FloorPlan.*;

import java.util.ArrayList;
import java.util.List;

/** Turns the painted grid into a low cutaway model. All floor tops are at y=0. */
public final class PlanGeometry {
    private PlanGeometry() {}

    /** Describes a doorway opening between two adjacent rooms, matching rendered geometry. */
    public static final class Doorway {
        public final boolean horizontal;
        public final float line, from, to, midX, midZ;
        public final int roomA, roomB;

        Doorway(boolean horizontal, float line, float from, float to, int roomA, int roomB) {
            this.horizontal = horizontal;
            this.line = line;
            this.from = from;
            this.to = to;
            float mid = (from + to) * .5f;
            this.midX = horizontal ? mid : line;
            this.midZ = horizontal ? line : mid;
            this.roomA = roomA;
            this.roomB = roomB;
        }
    }

    public static List<Doorway> doorways(FloorPlan plan) {
        List<Doorway> result = new ArrayList<>();
        if (!plan.custom()) {
            // Showroom doorways matching Apartment.java wall gaps and SceneTest assertions.
            result.add(new Doorway(false, 6f, 1.44f, 2.75f, 1, 2));
            result.add(new Doorway(false, 6f, 4.69f, 6.0f, 0, 3));
            result.add(new Doorway(true, 3.6f, 3.82f, 5.85f, 1, 0));
            result.add(new Doorway(true, 3.6f, 6.19f, 7.70f, 2, 3));
            return result;
        }
        collectDoorways(plan, true, W, D, result);
        collectDoorways(plan, false, D, W, result);
        return result;
    }

    private static void collectDoorways(
            FloorPlan p, boolean horizontal, int along, int across, List<Doorway> out) {
        for (int row = 0; row <= across; row++) {
            int col = 0;
            while (col < along) {
                int a = tile(p, horizontal, col, row - 1), b = tile(p, horizontal, col, row);
                int end = col + 1;
                while (end < along
                        && tile(p, horizontal, end, row - 1) == a
                        && tile(p, horizontal, end, row) == b) end++;
                if (a >= 0 && b >= 0 && a != b) {
                    float mid = (col + end) * .5f, halfDoor = Math.min(.43f, (end - col) * .31f);
                    out.add(new Doorway(horizontal, row, mid - halfDoor, mid + halfDoor, a, b));
                }
                col = end;
            }
        }
    }

    static void build(FloorPlan plan, Shapes s) {
        // Merge consecutive runs. Empty tiles intentionally have no slab or wall.
        for (int z = 0; z < D; z++) {
            int start = 0;
            while (start < W) {
                int id = plan.tile(start, z), end = start + 1;
                while (end < W && plan.tile(end, z) == id) end++;
                if (id >= 0) {
                    float x = (start + end) * .5f, size = end - start;
                    s.box(x, -.185f, z + .5f, size, .19f, 1, 0xA4BCB7);
                    s.box(x, -.045f, z + .5f, size, .09f, 1, COLORS[id]);
                }
                start = end;
            }
        }
        boundaries(s, plan, true, W, D);
        boundaries(s, plan, false, D, W);
        for (int i = 0; i < SIZE; i++) {
            int code = plan.item(i);
            if (code == 0) continue;
            float x = i % W + width(code) * .5f, z = i / W + depth(code) * .5f;
            new ObjectModel(s, x, z, code > TURNED).draw(code > TURNED ? code - TURNED : code);
        }
        if (plan.hasRouter()) {
            float rx = plan.routerX(), rz = plan.routerZ();
            int cx = Math.min(W - 1, Math.max(0, (int) rx));
            int cz = Math.min(D - 1, Math.max(0, (int) rz));
            int anchor = plan.anchor(cx + cz * W);
            float baseY = anchor >= 0 && (plan.item(anchor) == TABLE) ? .75f : .05f;
            drawRouter(s, rx, baseY, rz);
        }
    }

    private static void drawRouter(Shapes s, float rx, float baseY, float rz) {
        s.shadow(rx, rz, .30f, .22f, .24f);
        s.roundBox(rx, baseY + .046f, rz, .39f, .09f, .25f, .04f, 0x153C40);
        s.roundBox(rx, baseY + .09f, rz, .37f, .021f, .23f, .045f, 0xFAFAE9);
        for (float dir : new float[] {-1, 1}) {
            s.rod(
                    rx + dir * .13f,
                    baseY + .07f,
                    rz - .09f,
                    rx + dir * .20f,
                    baseY + .37f,
                    rz - .09f,
                    .021f,
                    0x224A51);
        }
        s.box(rx, baseY + .052f, rz + .126f, .19f, .028f, .01f, 0x55FFBB);
    }

    private static void boundaries(
            Shapes s, FloorPlan p, boolean horizontal, int along, int across) {
        for (int row = 0; row <= across; row++) {
            int col = 0;
            while (col < along) {
                int a = tile(p, horizontal, col, row - 1), b = tile(p, horizontal, col, row);
                int end = col + 1;
                while (end < along
                        && tile(p, horizontal, end, row - 1) == a
                        && tile(p, horizontal, end, row) == b) end++;
                if (a != b) {
                    int material = p.wallMaterial(a, b);
                    int wallColor = wallBodyColor(a >= 0 && b >= 0, material);
                    int capColor = wallCapColor(material);
                    float thickness = material == WALL_CONCRETE ? .15f : .12f;
                    // Leave a central doorway for each pair of adjacent rooms.
                    if (a >= 0 && b >= 0) {
                        float mid = (col + end) * .5f,
                                halfDoor = Math.min(.43f, (end - col) * .31f);
                        wall(
                                s,
                                horizontal,
                                row,
                                col,
                                mid - halfDoor,
                                .43f,
                                thickness,
                                wallColor,
                                capColor);
                        wall(
                                s,
                                horizontal,
                                row,
                                mid + halfDoor,
                                end,
                                .43f,
                                thickness,
                                wallColor,
                                capColor);
                    } else {
                        wall(
                                s,
                                horizontal,
                                row,
                                col,
                                end,
                                a == -1 ? .86f : .28f,
                                thickness,
                                wallColor,
                                capColor);
                    }
                }
                col = end;
            }
        }
    }

    private static int wallBodyColor(boolean interior, int material) {
        return switch (material) {
            case WALL_CONCRETE -> 0xDCE4DF;
            case WALL_GLASS -> 0xB4DCE0;
            case WALL_DRYWALL -> 0xFAF9F2;
            default -> interior ? 0xF7FAF3 : 0xEFF4EB;
        };
    }

    private static int wallCapColor(int material) {
        return switch (material) {
            case WALL_CONCRETE -> 0x3D595C;
            case WALL_GLASS -> 0x5C99A0;
            case WALL_DRYWALL -> 0x8BA59E;
            default -> 0x60847D;
        };
    }

    private static int tile(FloorPlan p, boolean horizontal, int col, int row) {
        return horizontal ? p.tile(col, row) : p.tile(row, col);
    }

    private static void wall(
            Shapes s,
            boolean horizontal,
            float line,
            float a,
            float b,
            float h,
            float thickness,
            int color,
            int capColor) {
        if (b - a <= .005f) return;
        float mid = (a + b) * .5f;
        float x = horizontal ? mid : line, z = horizontal ? line : mid;
        float w = horizontal ? b - a : thickness * .97f, d = horizontal ? thickness : b - a;
        if (!horizontal) h += .007f;
        s.box(x, h * .5f, z, w, h, d, color);
        s.box(x, h + .023f, z, w, .046f, d, capColor);
    }

    /** Furniture dimensions are relative to the footprint, not the world axes. */
    private static final class ObjectModel {
        final Shapes s;
        final float x, z;
        final boolean turned;

        ObjectModel(Shapes s, float x, float z, boolean turned) {
            this.s = s;
            this.x = x;
            this.z = z;
            this.turned = turned;
        }

        void piece(float dx, float y, float dz, float w, float h, float d, float r, int rgb) {
            if (turned) s.roundBox(x - dz, y, z + dx, d, h, w, r, rgb);
            else s.roundBox(x + dx, y, z + dz, w, h, d, r, rgb);
        }

        void draw(int kind) {
            switch (kind) {
                case SOFA:
                    s.shadow(x, z, turned ? .50f : 1f, turned ? 1f : .50f, .27f);
                    piece(0, .14f, 0, 1.71f, .24f, .69f, .05f, 0x43706B);
                    piece(0, .54f, -.30f, 1.74f, .59f, .17f, .07f, 0x4D8F84);
                    for (int sign : new int[] {-1, 1}) {
                        piece(.82f * sign, .36f, .015f, .16f, .44f, .73f, .064f, 0x529D92);
                        piece(.365f * sign, .33f, .07f, .705f, .19f, .59f, .065f, 0x7EBDB0);
                    }
                    piece(-.44f, .56f, -.111f, .36f, .26f, .19f, .075f, 0xF3BF65);
                    break;
                case BED:
                    s.shadow(x, z, 1f, 1f, .26f);
                    piece(0, .16f, 0, 1.69f, .30f, 1.82f, .07f, 0xBB8759);
                    piece(0, .48f, -.84f, 1.73f, .81f, .11f, .05f, 0xD2A575);
                    piece(0, .38f, .04f, 1.64f, .20f, 1.68f, .08f, 0xFFFCF1);
                    piece(0, .525f, .29f, 1.65f, .13f, 1.20f, .07f, 0x95B3CE);
                    piece(0, .607f, .56f, 1.66f, .05f, .31f, .02f, 0x5B7FA0);
                    for (int sign : new int[] {-1, 1})
                        piece(.381f * sign, .56f, -.53f, .65f, .165f, .39f, .12f, 0xFFF9F1);
                    break;
                case TABLE:
                    s.shadow(x, z, .49f, .49f, .30f);
                    s.cylinder(x, .052f, z, .20f, .10f, 0x7D533B);
                    s.cylinder(x, .36f, z, .074f, .66f, 0x986443);
                    s.cylinder(x, .704f, z, .414f, .08f, 0xDDAB79);
                    s.cylinder(x + .17f, .82f, z, .085f, .15f, 0xFCF6E6);
                    s.cylinder(x + .17f, .899f, z, .066f, .008f, 0x7D4B2B);
                    break;
                case PLANT:
                    s.shadow(x, z, .4f, .42f, .25f);
                    s.cylinder(x, .205f, z, .19f, .40f, 0xD17D4E);
                    s.cylinder(x, .392f, z, .214f, .09f, 0xF4C59E);
                    s.ellipsoid(x, .76f, z, .207f, .39f, .20f, 0x448865);
                    s.ellipsoid(x + .163f, .64f, z + .09f, .145f, .241f, .16f, 0x8DB94D);
                    s.ellipsoid(x - .132f, .622f, z - .115f, .167f, .28f, .17f, 0x5E9E66);
                    break;
                default:
                    break;
            }
        }
    }
}
