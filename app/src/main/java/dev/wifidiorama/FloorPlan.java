package dev.wifidiorama;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;

/**
 * Geometry in the same 11 x 8 coordinate system as the showroom. Editable instances are private
 * copies owned by the dialog. A saved plan is never mutated while the render thread reads it.
 */
final class FloorPlan {
    static final int W = 11, D = 8, SIZE = W * D;
    static final int SOFA = 1, TABLE = 2, BED = 3, PLANT = 4, TURNED = 4;
    static final int[] COLORS = {0xC4E8DC, 0xF8DBB5, 0xC9E0F3, 0xE5D8EC};
    static final int[] INK = {0x116754, 0x854713, 0x265E8F, 0x744587};
    private static final String PREFS = "user_floor_plan";
    private final int[] room = new int[SIZE], items = new int[SIZE];
    private final String[] names = {"客厅", "餐厨", "书房", "卧室"};
    private final boolean custom;

    private FloorPlan(boolean custom) {
        this.custom = custom;
        Arrays.fill(room, -1);
    }

    static FloorPlan blank() {
        return new FloorPlan(true);
    }

    static FloorPlan showroom() {
        return new FloorPlan(false);
    }

    FloorPlan copy() {
        FloorPlan p = new FloorPlan(custom);
        System.arraycopy(room, 0, p.room, 0, SIZE);
        System.arraycopy(items, 0, p.items, 0, SIZE);
        System.arraycopy(names, 0, p.names, 0, names.length);
        return p;
    }

    boolean custom() {
        return custom;
    }

    int roomAt(float x, float z) {
        // A boundary tap at the right or bottom edge belongs to its last tile.
        if (!(x >= 0 && x <= W && z >= 0 && z <= D)) return -1;
        if (!custom) return x < 6 ? (z < 3.6f ? 1 : 0) : (z < 3.6f ? 2 : 3);
        return tile(Math.min(W - 1, (int) x), Math.min(D - 1, (int) z));
    }

    int tile(int x, int z) {
        return x >= 0 && x < W && z >= 0 && z < D ? room[x + z * W] : -1;
    }

    boolean hasRoom(int id) {
        if (id < 0 || id > 3) return false;
        if (!custom) return true;
        for (int r : room) if (id == r) return true;
        return false;
    }

    String roomName(int id) {
        return id >= 0 && id < 4 ? names[id] : "未分区";
    }

    boolean rename(int id, String name) {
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

    /** The centroid of a concave room can lie outside it. Snap to a room cell. */
    float[] center(int id) {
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

    int area() {
        int n = 0;
        for (int i : room) if (i >= 0) n++;
        return n;
    }

    void fillExample() {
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
    }

    int item(int cell) {
        return items[cell];
    }

    static int width(int item) {
        return item == SOFA || item == BED || item == BED + TURNED ? 2 : 1;
    }

    static int depth(int item) {
        return item == SOFA + TURNED || item == BED || item == BED + TURNED ? 2 : 1;
    }

    /** The north-west corner holds each piece. No duplicate copies in other cells. */
    int anchor(int cell) {
        int x = cell % W, z = cell / W;
        for (int j = z; j >= Math.max(0, z - 1); j--) {
            for (int i = x; i >= Math.max(0, x - 1); i--) {
                int at = i + j * W, type = items[at];
                if (type != 0 && i + width(type) > x && j + depth(type) > z) return at;
            }
        }
        return -1;
    }

    boolean paint(int cell, int id) {
        if (room[cell] == id) return false;
        int at = anchor(cell);
        if (at != -1) items[at] = 0;
        room[cell] = id;
        return true;
    }

    boolean erase(int cell, boolean itemsOnly) {
        int at = anchor(cell);
        if (at != -1) {
            items[at] = 0;
            if (!itemsOnly) room[cell] = -1;
            return true;
        }
        return !itemsOnly && paint(cell, -1);
    }

    /** Prefer the tapped corner, then try other placements covering the same tap. */
    boolean place(int cell, int type) {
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

    static FloorPlan load(Context c) {
        return decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("layout", ""));
    }

    void save(Context c) {
        SharedPreferences.Editor edit = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (custom) edit.putString("layout", encode());
        else edit.remove("layout");
        edit.apply();
    }

    String encode() {
        if (!custom) return "";
        StringBuilder b = new StringBuilder("1");
        for (String name : names) b.append('|').append(name);
        b.append('|');
        for (int r : room) b.append((char) ('0' + r + 1));
        for (int item : items) b.append((char) ('0' + item));
        return b.toString();
    }

    static FloorPlan decode(String encoded) {
        if (encoded == null || encoded.length() > 256) return showroom();
        String[] fields = encoded.split("[|]", -1);
        if (fields.length != 6 || !fields[0].equals("1") || fields[5].length() != SIZE * 2)
            return showroom();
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
        return plan;
    }

    void build(Shapes s) {
        if (custom) PlanGeometry.build(this, s);
    }
}
