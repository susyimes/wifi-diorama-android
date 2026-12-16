package dev.wifidiorama.radio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Pure Java model. No hardware identifiers survive ingestion. */
public final class RadioMap {
    public static final int UNKNOWN = -1;
    public static final int MIN_APS = 2;
    public static final int MAX_APS = 12;
    public static final int PER_ROOM = 5;
    private static final double MAX_COST = 11;
    private static final double MIN_LEAD = 3;
    private final Map<Integer, List<Map<String, Integer>>> rooms = new HashMap<>();

    /** Privacy-safe diagnostics summary with zero BSSIDs or hashed tokens. */
    public static final class Diagnostics {
        public final Map<Integer, Integer> roomSampleCounts;
        public final Map<String, Double> pairwiseRoomDistance;
        public final int observedApCount;
        public final int bestRoom;
        public final double bestCost;
        public final int bestSharedAps;
        public final double bestOverlap;
        public final int secondRoom;
        public final double secondCost;
        public final double margin;
        public final int acceptedRoom;
        public final String rejectReason;

        Diagnostics(
                Map<Integer, Integer> roomSampleCounts,
                Map<String, Double> pairwiseRoomDistance,
                int observedApCount,
                int bestRoom,
                double bestCost,
                int bestSharedAps,
                double bestOverlap,
                int secondRoom,
                double secondCost,
                int acceptedRoom,
                String rejectReason) {
            this.roomSampleCounts = Collections.unmodifiableMap(roomSampleCounts);
            this.pairwiseRoomDistance = Collections.unmodifiableMap(pairwiseRoomDistance);
            this.observedApCount = observedApCount;
            this.bestRoom = bestRoom;
            this.bestCost = bestCost;
            this.bestSharedAps = bestSharedAps;
            this.bestOverlap = bestOverlap;
            this.secondRoom = secondRoom;
            this.secondCost = secondCost;
            this.margin =
                    Double.isFinite(bestCost) && Double.isFinite(secondCost)
                            ? secondCost - bestCost
                            : Double.NaN;
            this.acceptedRoom = acceptedRoom;
            this.rejectReason = rejectReason;
        }
    }

    /** Only accept APs observed during this request. A successful broadcast can contain old APs. */
    public static final class Scan {
        private static final Pattern MAC = Pattern.compile("[0-9a-f]{2}(:[0-9a-f]{2}){5}");
        private final Map<String, Integer> levels = new HashMap<>();
        private final long startUs;
        private final long endUs;
        private final byte[] salt;
        private final MessageDigest digest;

        public Scan(long startUs, long endUs, byte[] salt) {
            this.startUs = startUs;
            this.endUs = endUs;
            this.salt = salt;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        public void add(String bssid, int dbm, long timestampUs) {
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

        public Map<String, Integer> strongest() {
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

    public int size() {
        return rooms.size();
    }

    public int count(int room) {
        return samples(room).size();
    }

    public List<Map<String, Integer>> samples(int room) {
        return rooms.getOrDefault(room, Collections.emptyList());
    }

    public void clear() {
        rooms.clear();
    }

    public void learn(int room, Map<String, Integer> sample) {
        if (room < 0 || sample.size() < MIN_APS || sample.size() > MAX_APS) return;
        List<Map<String, Integer>> list = rooms.computeIfAbsent(room, key -> new ArrayList<>());
        if (list.size() == PER_ROOM) list.remove(0);
        list.add(new HashMap<>(sample));
    }

    public int estimate(Map<String, Integer> current) {
        return diagnose(current).acceptedRoom;
    }

    public Diagnostics diagnose(Map<String, Integer> current) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        List<Integer> ids = new ArrayList<>(rooms.keySet());
        Collections.sort(ids);
        for (int id : ids) counts.put(id, rooms.get(id).size());

        Map<String, Double> pairwise = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            for (int j = i + 1; j < ids.size(); j++) {
                int a = ids.get(i), b = ids.get(j);
                double minDist = Double.POSITIVE_INFINITY;
                for (Map<String, Integer> sa : rooms.get(a)) {
                    for (Map<String, Integer> sb : rooms.get(b)) {
                        minDist = Math.min(minDist, distance(sa, sb));
                    }
                }
                pairwise.put(a + "-" + b, minDist);
            }
        }

        int observed = current == null ? 0 : current.size();
        if (size() < 2) {
            return new Diagnostics(
                    counts,
                    pairwise,
                    observed,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    0,
                    0,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    UNKNOWN,
                    "NOT_ENOUGH_ROOMS");
        }
        if (current == null) {
            return new Diagnostics(
                    counts,
                    pairwise,
                    0,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    0,
                    0,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    UNKNOWN,
                    "NO_QUERY_SCAN");
        }
        if (current.size() < MIN_APS) {
            return new Diagnostics(
                    counts,
                    pairwise,
                    observed,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    0,
                    0,
                    UNKNOWN,
                    Double.POSITIVE_INFINITY,
                    UNKNOWN,
                    "NOT_ENOUGH_APS");
        }

        int closest = UNKNOWN, runnerUp = UNKNOWN;
        double best = Double.POSITIVE_INFINITY, second = Double.POSITIVE_INFINITY;
        int bestShared = 0;
        double bestOverlap = 0;
        for (Map.Entry<Integer, List<Map<String, Integer>>> entry : rooms.entrySet()) {
            // Compare runners-up across rooms, not across samples from the same room.
            double cost = Double.POSITIVE_INFINITY;
            int roomShared = 0;
            double roomOverlap = 0;
            for (Map<String, Integer> trained : entry.getValue()) {
                PairMetrics m = measure(trained, current);
                if (m.cost < cost) {
                    cost = m.cost;
                    roomShared = m.shared;
                    roomOverlap = m.overlap;
                }
            }
            if (cost < best) {
                second = best;
                runnerUp = closest;
                best = cost;
                closest = entry.getKey();
                bestShared = roomShared;
                bestOverlap = roomOverlap;
            } else if (cost < second) {
                second = cost;
                runnerUp = entry.getKey();
            }
        }

        int accepted = UNKNOWN;
        String reason;
        if (!Double.isFinite(best)) {
            reason = "NO_OVERLAP";
        } else if (best > MAX_COST) {
            reason = "COST_TOO_HIGH";
        } else if (second - best < MIN_LEAD) {
            reason = "MARGIN_TOO_SMALL";
        } else {
            accepted = closest;
            reason = "NONE";
        }
        return new Diagnostics(
                counts,
                pairwise,
                observed,
                closest,
                best,
                bestShared,
                bestOverlap,
                runnerUp,
                second,
                accepted,
                reason);
    }

    private static final class PairMetrics {
        final double cost;
        final int shared;
        final double overlap;

        PairMetrics(double cost, int shared, double overlap) {
            this.cost = cost;
            this.shared = shared;
            this.overlap = overlap;
        }
    }

    private static PairMetrics measure(Map<String, Integer> a, Map<String, Integer> b) {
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
        if (shared < MIN_APS || overlap < .5) {
            return new PairMetrics(Double.POSITIVE_INFINITY, shared, overlap);
        }
        return new PairMetrics(Math.sqrt(squared / shared) + 10 * (1 - overlap), shared, overlap);
    }

    private static double distance(Map<String, Integer> a, Map<String, Integer> b) {
        return measure(a, b).cost;
    }
}
