package dev.wifidiorama.radio;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class RadioMapTest {
    private static final String A = "aa:11:22:33:44:55";
    private static final String B = "aa:11:22:33:44:56";
    private static final Map<String, Integer> SOFA = Map.of("x", -42, "y", -68, "z", -57);
    private static final Map<String, Integer> BED = Map.of("x", -72, "y", -48, "z", -61);

    private static RadioMap trained() {
        RadioMap map = new RadioMap();
        map.learn(0, SOFA);
        map.learn(2, BED);
        return map;
    }

    @Test
    public void staleEntriesFromCalibrationCannotBeReusedToLocate() {
        RadioMap.Scan first = new RadioMap.Scan(100, 200, new byte[16]);
        first.add(A, -60, 130);
        first.add(B, -50, 200);
        assertEquals(2, first.strongest().size());

        RadioMap.Scan later = new RadioMap.Scan(200, 300, new byte[16]);
        later.add(A, -60, 130);
        later.add(B, -50, 200);
        later.add("aa:11:22:33:44:57", -70, 301);
        assertTrue(later.strongest().isEmpty());
        later.add(A, -63, 250);
        assertEquals(1, later.strongest().size());
    }

    @Test
    public void keysAreSaltedAndDuplicateApsDoNotInflateCount() {
        RadioMap.Scan scan = new RadioMap.Scan(100, 200, new byte[16]);
        scan.add(A, -55, 150);
        scan.add(A.toUpperCase(Locale.ROOT), -42, 160);
        scan.add(A, -59, 170);
        Map<String, Integer> levels = scan.strongest();
        assertEquals(1, levels.size());
        String token = levels.keySet().iterator().next();
        assertTrue(token.matches("[0-9a-f]{32}"));
        assertEquals(Integer.valueOf(-42), levels.get(token));

        byte[] salt = new byte[16];
        salt[0] = 1;
        RadioMap.Scan otherDevice = new RadioMap.Scan(100, 200, salt);
        otherDevice.add(A, -42, 150);
        assertFalse(otherDevice.strongest().containsKey(token));
    }

    @Test
    public void ignoresMaskedIdentifiersAndInvalidOrVeryWeakSignals() {
        RadioMap.Scan scan = new RadioMap.Scan(100, 200, new byte[16]);
        scan.add(null, -50, 150);
        scan.add("", -50, 150);
        scan.add("02:00:00:00:00:00", -50, 150);
        scan.add("00:00:00:00:00:00", -50, 150);
        scan.add("ff:ff:ff:ff:ff:ff", -50, 150);
        scan.add(A, -127, 150);
        scan.add(A, -91, 150);
        scan.add(B, 0, 150);
        assertTrue(scan.strongest().isEmpty());
    }

    @Test
    public void denseNeighborhoodOnlyRetainsStrongestTwelve() {
        RadioMap.Scan scan = new RadioMap.Scan(100, 200, new byte[16]);
        for (int i = 0; i < 32; i++) {
            scan.add(String.format(Locale.ROOT, "aa:11:22:33:44:%02x", i), -80 + i, 150);
        }
        assertEquals(12, scan.strongest().size());
        for (int dbm : scan.strongest().values()) assertTrue(dbm >= -60);
    }

    @Test
    public void requiresTwoRoomsAndTwoAps() {
        RadioMap map = new RadioMap();
        map.learn(0, SOFA);
        map.learn(0, SOFA);
        map.learn(2, Map.of("x", -72));
        assertEquals(1, map.size());
        assertEquals(RadioMap.UNKNOWN, map.estimate(SOFA));
        map.learn(2, BED);
        assertEquals(RadioMap.UNKNOWN, map.estimate(Map.of("x", -72)));
    }

    @Test
    public void choosesNearestRoomDespiteNoiseAndRepeatedSamples() {
        RadioMap map = trained();
        map.learn(0, Map.of("x", -41, "y", -69, "z", -55));
        assertEquals(0, map.estimate(Map.of("x", -44, "y", -66, "z", -57)));
        assertEquals(2, map.estimate(Map.of("x", -69, "y", -50)));
    }

    @Test
    public void refusesInconclusiveAndUnseenRooms() {
        RadioMap map = trained();
        assertEquals(RadioMap.UNKNOWN, map.estimate(Map.of("m", -39, "n", -68)));
        assertEquals(RadioMap.UNKNOWN, map.estimate(Map.of("x", -42, "m", -68)));
        assertEquals(RadioMap.UNKNOWN, map.estimate(Map.of("x", -21, "y", -25, "z", -26)));
        assertEquals(
                RadioMap.UNKNOWN,
                map.estimate(Map.of("x", -42, "y", -68, "a", -42, "b", -68, "c", -40)));
        map.learn(3, Map.of("x", -43, "y", -67, "z", -57));
        assertEquals(RadioMap.UNKNOWN, map.estimate(SOFA));
        map.learn(3, SOFA);
        assertEquals(RadioMap.UNKNOWN, map.estimate(SOFA));
    }

    @Test
    public void boundedHistoryCopiesInputAndClearsAllRooms() {
        RadioMap map = trained();
        Map<String, Integer> mutable = new HashMap<>(SOFA);
        for (int i = 0; i < 20; i++) {
            mutable.put("x", -60 + i);
            map.learn(0, mutable);
        }
        mutable.clear();
        assertEquals(5, map.count(0));
        assertEquals(Integer.valueOf(-45), map.samples(0).get(0).get("x"));
        assertEquals(Integer.valueOf(-41), map.samples(0).get(4).get("x"));
        map.clear();
        assertEquals(0, map.size());
        assertEquals(0, map.count(2));
        assertEquals(RadioMap.UNKNOWN, map.estimate(BED));
    }
}
