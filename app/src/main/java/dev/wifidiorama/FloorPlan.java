package dev.wifidiorama;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.Locale;

/**
 * Geometry in the same 11 x 8 coordinate system as the showroom. Editable instances are private
 * copies owned by the dialog. A saved plan is never mutated while the render thread reads it.
 */
public final class FloorPlan {
    public static final int W = 11, D = 8, SIZE = W * D;
    public static final int SOFA = 1, TABLE = 2, BED = 3, PLANT = 4, TURNED = 4;
    public static final int WALL_DEFAULT = 0, WALL_DRYWALL = 1, WALL_CONCRETE = 2, WALL_GLASS = 3;
    public static final int[] COLORS = {0xC4E8DC, 0xF8DBB5, 0xC9E0F3, 0xE5D8EC};
    public static final int[] INK = {0x116754, 0x854713, 0x265E8F, 0x744587};
    private static final String PREFS = "user_floor_plan";
    private final int[] room = new int[SIZE], items = new int[SIZE];
    private final String[] names = {"客厅", "餐厨", "书房", "卧室"};
    private final int[] wallMaterials = new int[7];
    private final boolean custom;
    private float routerX = Float.NaN, routerZ = Float.NaN;

    private FloorPlan(boolean custom) {
        this.custom = custom;
        Arrays.fill(room, -1);
    }

    public static FloorPlan blank() {
        return new FloorPlan(true);
    }

    public static FloorPlan showroom() {
        return new FloorPlan(false);
    }

    public FloorPlan copy() {
        FloorPlan p = new FloorPlan(custom);
        System.arraycopy(room, 0, p.room, 0, SIZE);
        System.arraycopy(items, 0, p.items, 0, SIZE);
        System.arraycopy(names, 0, p.names, 0, names.length);
        System.arraycopy(wallMaterials, 0, p.wallMaterials, 0, wallMaterials.length);
        p.routerX = routerX;
        p.routerZ = routerZ;
        return p;
    }

    public boolean custom() {
        return custom;
    }

    public int roomAt(float x, float z) {
        // A boundary tap at the right or bottom edge belongs to its last tile.
        if (!(x >= 0 && x <= W && z >= 0 && z <= D)) return -1;
        if (!custom) return x < 6 ? (z < 3.6f ? 1 : 0) : (z < 3.6f ? 2 : 3);
        return tile(Math.min(W - 1, (int) x), Math.min(D - 1, (int) z));
    }

    public int tile(int x, int z) {
        return x >= 0 && x < W && z >= 0 && z < D ? room[x + z * W] : -1;
    }

    public boolean hasRoom(int id) {
        if (id < 0 || id > 3) return false;
        if (!custom) return true;
        for (int r : room) if (id == r) return true;
        return false;
    }

    public String roomName(int id) {
        return id >= 0 && id < 4 ? names[id] : "未分区";
    }

    public boolean rename(int id, String name) {
        if (id < 0 || id > 3 || !validName(name)) return false;
        for (int i = 0; i < 4; i++) if (i != id && name.equals(names[i])) return false;
        names[id] = name;
        return true;
    }

    private static boolean validName(String name) {
        if (name == null || name.trim().isEmpty() || name.codePointCount(0, name.length()) > 4)
            return false;
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch == '|' || Character.isISOControl(ch)) return false;
        }
        return true;
    }

    public boolean hasRouter() {
        if (!custom) return true;
        return !Float.isNaN(routerX)
                && !Float.isNaN(routerZ)
                && roomAt(routerX, routerZ) >= 0;
    }

    public float routerX() {
        return custom ? routerX : Apartment.TX;
    }

    public float routerZ() {
        return custom ? routerZ : Apartment.TZ;
    }

    public boolean setRouter(float x, float z) {
        if (!custom || !Float.isFinite(x) || !Float.isFinite(z) || roomAt(x, z) < 0) return false;
        routerX = Math.max(.2f, Math.min(W - .2f, x));
        routerZ = Math.max(.2f, Math.min(D - .2f, z));
        return true;
    }

    public void clearRouter() {
        routerX = Float.NaN;
        routerZ = Float.NaN;
    }

    public static int wallPairIndex(int a, int b) {
        if (a == b) return -1;
        if (a == -1 && b >= 0 && b < 4) return 6;
        if (b == -1 && a >= 0 && a < 4) return 6;
        if (a < 0 || a > 3 || b < 0 || b > 3) return -1;
        int lo = Math.min(a, b), hi = Math.max(a, b);
        if (lo == 0 && hi == 1) return 0;
        if (lo == 0 && hi == 2) return 1;
        if (lo == 0 && hi == 3) return 2;
        if (lo == 1 && hi == 2) return 3;
        if (lo == 1 && hi == 3) return 4;
        return 5;
    }

    public int wallMaterial(int a, int b) {
        int idx = wallPairIndex(a, b);
        return idx < 0 ? WALL_DEFAULT : wallMaterials[idx];
    }

    public boolean setWallMaterial(int a, int b, int material) {
        int idx = wallPairIndex(a, b);
        if (idx < 0 || material < WALL_DEFAULT || material > WALL_GLASS) return false;
        wallMaterials[idx] = material;
        return true;
    }

    public static String wallMaterialName(int material) {
        return switch (material) {
            case WALL_DRYWALL -> "轻质隔墙";
            case WALL_CONCRETE -> "承重混凝土墙";
            case WALL_GLASS -> "玻璃隔断";
            default -> "标准墙体";
        };
    }

    public boolean hasCustomMeta() {
        if (!Float.isNaN(routerX) && !Float.isNaN(routerZ)) return true;
        for (int m : wallMaterials) if (m != WALL_DEFAULT) return true;
        return false;
    }

    /** The centroid of a concave room can lie outside it. Snap to a room cell. */
    public float[] center(int id) {
        if (!hasRoom(id)) return null;
        if (!custom) return new float[] {id < 2 ? 3f : 8.5f, id == 0 || id == 3 ? 5.8f : 1.8f};
        float cx = 0, cz = 0;
        int n = 0;
        for (int i = 0; i < SIZE; i++) {
            if (room[i] != id) continue;
            cx += i % W;
            cz += i / W;
            n++;
        }
        float best = Float.MAX_VALUE;
        int index = 0;
        for (int i = 0; i < SIZE; i++) {
            if (room[i] != id) continue;
            float dx = i % W - cx / n, dz = i / W - cz / n;
            float d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                index = i;
            }
        }
        return new float[] {index % W + .5f, index / W + .5f};
    }

    public int area() {
        int n = 0;
        for (int i : room) if (i >= 0) n++;
        return n;
    }

    public void fillExample() {
        for (int z = 0; z < D; z++) {
            for (int x = 0; x < W; x++) {
                room[x + W * z] = x < 6 ? (z < 4 ? 1 : 0) : (z < 4 ? 2 : 3);
            }
        }
        Arrays.fill(items, 0);
        items[1 + 6 * W] = SOFA;
        items[4 + 6 * W] = PLANT;
        items[3 + 2 * W] = TABLE;
        items[8 + W] = TABLE;
        items[10] = PLANT;
        items[8 + 5 * W] = BED;
        clearRouter();
        Arrays.fill(wallMaterials, WALL_DEFAULT);
    }

    public int item(int cell) {
        return items[cell];
    }

    public static int width(int item) {
        return item == SOFA || item == BED || item == BED + TURNED ? 2 : 1;
    }

    public static int depth(int item) {
        return item == SOFA + TURNED || item == BED || item == BED + TURNED ? 2 : 1;
    }

    /** The north-west corner holds each piece. No duplicate copies in other cells. */
    public int anchor(int cell) {
        int x = cell % W, z = cell / W;
        for (int j = z; j >= Math.max(0, z - 1); j--) {
            for (int i = x; i >= Math.max(0, x - 1); i--) {
                int at = i + j * W, type = items[at];
                if (type != 0 && i + width(type) > x && j + depth(type) > z) return at;
            }
        }
        return -1;
    }

    public boolean paint(int cell, int id) {
        if (room[cell] == id) return false;
        int at = anchor(cell);
        if (at != -1) items[at] = 0;
        room[cell] = id;
        if (!Float.isNaN(routerX) && roomAt(routerX, routerZ) < 0) clearRouter();
        return true;
    }

    public boolean erase(int cell, boolean itemsOnly) {
        int at = anchor(cell);
        if (at != -1) {
            items[at] = 0;
            if (!itemsOnly) {
                room[cell] = -1;
                if (!Float.isNaN(routerX) && roomAt(routerX, routerZ) < 0) clearRouter();
            }
            return true;
        }
        return !itemsOnly && paint(cell, -1);
    }

    /** Prefer the tapped corner, then try other placements covering the same tap. */
    public boolean place(int cell, int type) {
        if (room[cell] == -1 || type < SOFA || type > PLANT) return false;
        int at = anchor(cell);
        if (at != -1) {
            if (type == BED && (items[at] == BED || items[at] == BED + TURNED)) {
                // A square bed rotates in place even if a non-anchor tile was tapped.
                items[at] = items[at] == BED ? BED + TURNED : BED;
                return true;
            }
            if (items[at] == type && type == SOFA) type += TURNED;
            else if (items[at] == type) return false;
        }
        int attempts = type == SOFA && at == -1 ? 2 : 1;
        for (int direction = 0; direction < attempts; direction++) {
            for (int dz = 0; dz < depth(type); dz++) {
                for (int dx = 0; dx < width(type); dx++) {
                    int x = cell % W - dx, z = cell / W - dz;
                    if (!fits(x, z, type, at)) continue;
                    if (at != -1) items[at] = 0;
                    items[x + z * W] = type;
                    return true;
                }
            }
            type += TURNED;
        }
        return false;
    }

    private boolean fits(int x, int z, int type, int ignore) {
        int id = tile(x, z);
        if (id == -1) return false;
        for (int j = z; j < z + depth(type); j++) {
            for (int i = x; i < x + width(type); i++) {
                if (tile(i, j) != id) return false;
                int occupied = anchor(i + W * j);
                if (occupied != -1 && occupied != ignore) return false;
            }
        }
        return true;
    }

    public static FloorPlan load(Context c) {
        return decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("layout", ""));
    }

    public void save(Context c) {
        SharedPreferences.Editor edit = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (custom) edit.putString("layout", encode());
        else edit.remove("layout");
        edit.apply();
    }

    public String encode() {
        if (!custom) return "";
        boolean v2 = hasCustomMeta();
        StringBuilder b = new StringBuilder(v2 ? "2" : "1");
        for (String name : names) b.append('|').append(name);
        b.append('|');
        for (int r : room) b.append((char) ('0' + r + 1));
        for (int item : items) b.append((char) ('0' + item));
        if (v2) {
            b.append('|');
            if (hasRouter()) {
                b.append(String.format(Locale.ROOT, "%.2f,%.2f", routerX, routerZ));
            }
            b.append('|');
            for (int m : wallMaterials) b.append((char) ('0' + m));
        }
        return b.toString();
    }

    public static FloorPlan decode(String encoded) {
        if (encoded == null || encoded.length() > 512) return showroom();
        String[] fields = encoded.split("[|]", -1);
        boolean v1 = fields.length == 6 && fields[0].equals("1") && encoded.length() <= 256;
        boolean v2 = fields.length == 8 && fields[0].equals("2");
        if ((!v1 && !v2) || fields[5].length() != SIZE * 2) return showroom();
        FloorPlan plan = blank();
        for (int i = 0; i < 4; i++) {
            String name = fields[i + 1];
            if (!validName(name)) return showroom();
            for (int j = 0; j < i; j++) if (name.equals(plan.names[j])) return showroom();
            plan.names[i] = name;
        }
        for (int i = 0; i < SIZE; i++) {
            int r = fields[5].charAt(i) - '0' - 1;
            if (r < -1 || r > 3) return showroom();
            plan.room[i] = r;
        }
        if (plan.area() == 0) return showroom();
        for (int i = 0; i < SIZE; i++) {
            int it = fields[5].charAt(SIZE + i) - '0';
            if (it == 0) continue;
            if (it < 1
                    || (it > PLANT && it != SOFA + TURNED && it != BED + TURNED)
                    || !plan.fits(i % W, i / W, it, -1)) return showroom();
            plan.items[i] = it;
        }
        if (v2) {
            if (!fields[6].isEmpty()) {
                String[] xy = fields[6].split(",", -1);
                if (xy.length != 2) return showroom();
                try {
                    float rx = Float.parseFloat(xy[0]), rz = Float.parseFloat(xy[1]);
                    if (!plan.setRouter(rx, rz)) return showroom();
                } catch (NumberFormatException invalid) {
                    return showroom();
                }
            }
            if (fields[7].length() != plan.wallMaterials.length) return showroom();
            for (int i = 0; i < plan.wallMaterials.length; i++) {
                int m = fields[7].charAt(i) - '0';
                if (m < WALL_DEFAULT || m > WALL_GLASS) return showroom();
                plan.wallMaterials[i] = m;
            }
        }
        return plan;
    }

    public void build(Shapes s) {
        if (custom) PlanGeometry.build(this, s);
    }
}
