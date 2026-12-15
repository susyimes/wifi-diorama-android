package dev.wifidiorama.radio;

import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Private app storage, one JSON array per room. Clearing also rotates the local salt. */
final class Calibration {
    private static final String SALT = "salt";
    private static final String ROOM = "room_";
    private final SharedPreferences prefs;
    final RadioMap map = new RadioMap();
    private byte[] salt;

    Calibration(SharedPreferences prefs) {
        this.prefs = prefs;
        try {
            String encoded = prefs.getString(SALT, null);
            if (encoded != null) salt = Base64.decode(encoded, Base64.NO_WRAP);
        } catch (IllegalArgumentException | ClassCastException invalid) {
            salt = null;
        }
        if (salt == null || salt.length != 16) {
            if (prefs.contains(SALT)) prefs.edit().clear().apply();
            salt = randomSalt();
            return;
        }
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (!entry.getKey().startsWith(ROOM)) continue;
            try {
                int room = Integer.parseInt(entry.getKey().substring(ROOM.length()));
                JSONArray array = new JSONArray((String) entry.getValue());
                for (int i = 0; i < array.length(); i++) {
                    JSONObject object = array.getJSONObject(i);
                    Map<String, Integer> sample = new HashMap<>();
                    for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                        String token = keys.next();
                        int dbm = object.getInt(token);
                        if (dbm >= -90 && dbm < 0 && token.matches("[0-9a-f]{32}")) {
                            sample.put(token, dbm);
                        }
                    }
                    map.learn(room, sample);
                }
            } catch (NumberFormatException | JSONException | ClassCastException invalid) {
                // Keep independently stored rooms usable if one entry is malformed.
            }
        }
    }

    RadioMap.Scan scan(long startUs, long endUs) {
        return new RadioMap.Scan(startUs, endUs, salt);
    }

    void save(int room, Map<String, Integer> sample) {
        map.learn(room, sample);
        JSONArray array = new JSONArray();
        for (Map<String, Integer> row : map.samples(room)) {
            array.put(new JSONObject(row));
        }
        prefs.edit()
                .putString(SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(ROOM + room, array.toString())
                .apply();
    }

    void clear() {
        prefs.edit().clear().apply();
        map.clear();
        salt = randomSalt();
    }

    private static byte[] randomSalt() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
