package dev.wifidiorama.radio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Pure Java model. No hardware identifiers survive ingestion. */
final class RadioMap {
    static final int UNKNOWN = -1;
    static final int MIN_APS = 2;
    static final int MAX_APS = 12;
    static final int PER_ROOM = 5;
    private static final double MAX_COST = 11;
    private static final double MIN_LEAD = 3;
    private final Map<Integer, List<Map<String, Integer>>> rooms = new HashMap<>();

    /** Only accept APs observed during this request. A successful broadcast can contain old APs. */
    static final class Scan {
        private static final Pattern MAC = Pattern.compile("[0-9a-f]{2}(:[0-9a-f]{2}){5}");
        private final Map<String, Integer> levels = new HashMap<>();
        private final long startUs;
        private final long endUs;
        private final byte[] salt;
        private final MessageDigest digest;

        Scan(long startUs, long endUs, byte[] salt) {
            this.startUs = startUs;
            this.endUs = endUs;
            this.salt = salt;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        void add(String bssid, int dbm, long timestampUs) {
            if (timestampUs <= startUs
                    || timestampUs > endUs
                    || bssid == null
                    || dbm < -90
                    || dbm >= 0) return;
            String mac = bssid.toLowerCase(Locale.ROOT);
            if (!MAC.matcher(mac).matches()
                    || mac.equals("02:00:00:00:00:00")
                    || mac.equals("00:00:00:00:00:00")
                    || mac.equals("ff:ff:ff:ff:ff:ff")) return;
            digest.update(salt);
            byte[] token = digest.digest(mac.getBytes(StandardCharsets.US_ASCII));
            // 128 bits suffice to distinguish this installation's small set of access points.
            StringBuilder key = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                key.append(Character.forDigit((token[i] >> 4) & 15, 16));
                key.append(Character.forDigit(token[i] & 15, 16));
            }
            levels.merge(key.toString(), dbm, Math::max);
        }

        Map<String, Integer> strongest() {
            List<String> keys = new ArrayList<>(levels.keySet());
            keys.sort(
                    (a, b) -> {
                        int order = Integer.compare(levels.get(b), levels.get(a));
                        return order == 0 ? a.compareTo(b) : order;
                    });
            Map<String, Integer> result = new HashMap<>();
            for (int i = 0; i < Math.min(MAX_APS, keys.size()); i++) {
                String key = keys.get(i);
                result.put(key, levels.get(key));
            }
            return result;
        }
    }

    int size() {
        return rooms.size();
    }

    int count(int room) {
        return samples(room).size();
    }

    List<Map<String, Integer>> samples(int room) {
        return rooms.getOrDefault(room, Collections.emptyList());
    }

    void clear() {
        rooms.clear();
    }

    void learn(int room, Map<String, Integer> sample) {
        if (room < 0 || sample.size() < MIN_APS || sample.size() > MAX_APS) return;
        List<Map<String, Integer>> list = rooms.computeIfAbsent(room, key -> new ArrayList<>());
        if (list.size() == PER_ROOM) list.remove(0);
        list.add(new HashMap<>(sample));
    }

    int estimate(Map<String, Integer> current) {
        if (size() < 2 || current.size() < MIN_APS) return UNKNOWN;
        int closest = UNKNOWN;
        double best = Double.POSITIVE_INFINITY;
        double second = best;
        for (Map.Entry<Integer, List<Map<String, Integer>>> entry : rooms.entrySet()) {
            // Compare runners-up across rooms, not across samples from the same room.
            double cost = Double.POSITIVE_INFINITY;
            for (Map<String, Integer> trained : entry.getValue()) {
                cost = Math.min(cost, distance(trained, current));
            }
            if (cost < best) {
                second = best;
                best = cost;
                closest = entry.getKey();
            } else {
                second = Math.min(second, cost);
            }
        }
        return best <= MAX_COST && second - best >= MIN_LEAD ? closest : UNKNOWN;
    }

    private static double distance(Map<String, Integer> a, Map<String, Integer> b) {
        int shared = 0;
        double squared = 0;
        for (Map.Entry<String, Integer> reading : a.entrySet()) {
            Integer other = b.get(reading.getKey());
            if (other == null) continue;
            double delta = other - reading.getValue();
            shared++;
            squared += delta * delta;
        }
        double overlap = (double) shared / Math.max(a.size(), b.size());
        if (shared < MIN_APS || overlap < .5) return Double.POSITIVE_INFINITY;
        return Math.sqrt(squared / shared) + 10 * (1 - overlap);
    }
}
