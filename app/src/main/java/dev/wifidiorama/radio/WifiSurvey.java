package dev.wifidiorama.radio;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Main-thread facade. Link telemetry is independent of user-initiated location scans. */
public final class WifiSurvey {
    public static final class Link {
        /** dBm. Frequency (MHz) and link speed (Mbps) are zero when unavailable. */
        public final int rssi, frequency, speed;

        private Link(WifiInfo info) {
            rssi = info.getRssi();
            frequency = Math.max(0, info.getFrequency());
            speed = Math.max(0, info.getLinkSpeed());
        }

        public Link(int rssi, int frequency, int speed) {
            this.rssi = rssi;
            this.frequency = Math.max(0, frequency);
            this.speed = Math.max(0, speed);
        }
    }

    /** Strictly aggregate channel congestion stats; never contains BSSIDs, SSIDs, or MACs. */
    public static final class ChannelSummary {
        public final int totalFreshAps;
        public final int band24Count;
        public final int band5Count;
        public final int band6Count;
        public final int strongestNeighborDbm;
        public final int busiest24Channel;
        public final int busiest24Count;
        public final int busiest5Channel;
        public final int busiest5Count;
        public final Map<Integer, Integer> channelCounts;
        public final long capturedAtMs;

        public ChannelSummary(
                int totalFreshAps,
                int band24Count,
                int band5Count,
                int band6Count,
                int strongestNeighborDbm,
                int busiest24Channel,
                int busiest24Count,
                int busiest5Channel,
                int busiest5Count,
                Map<Integer, Integer> channelCounts,
                long capturedAtMs) {
            this.totalFreshAps = totalFreshAps;
            this.band24Count = band24Count;
            this.band5Count = band5Count;
            this.band6Count = band6Count;
            this.strongestNeighborDbm = strongestNeighborDbm;
            this.busiest24Channel = busiest24Channel;
            this.busiest24Count = busiest24Count;
            this.busiest5Channel = busiest5Channel;
            this.busiest5Count = busiest5Count;
            this.channelCounts = Collections.unmodifiableMap(new LinkedHashMap<>(channelCounts));
            this.capturedAtMs = capturedAtMs;
        }
    }

    private static final int FIND = -1;
    private static final int SCAN_TIMEOUT_MS = 20_000;
    private static final int LINK_INTERVAL_MS = 2_000;
    private static final String NEED_PERMISSION = "请授予精确位置权限";
    private final Context app;
    private final WifiManager wifi;
    private final ConnectivityManager connectivity;
    private final Calibration calibration;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Long> requests = new ArrayDeque<>();
    private boolean running;
    private boolean listening;
    private int pendingRoom;
    private long requestUs;
    private int estimatedRoom = RadioMap.UNKNOWN;
    private Link currentLink;
    private ChannelSummary lastChannelSummary;
    private RadioMap.Diagnostics lastDiagnostics;
    private String message;

    public WifiSurvey(Context context, Runnable onChanged) {
        app = context.getApplicationContext();
        wifi = app.getSystemService(WifiManager.class);
        connectivity = app.getSystemService(ConnectivityManager.class);
        calibration =
                new Calibration(
                        app.getSharedPreferences("wifi_fingerprints_v1", Context.MODE_PRIVATE));
        changed = onChanged;
        message = hint();
    }

    private String hint() {
        if (rooms() == 0) return "请先在两个房间分别标定";
        if (rooms() == 1) return "请到另一个房间标定";
        return "可识别本机所在房间";
    }

    public Link link() {
        return currentLink;
    }

    public ChannelSummary channelSummary() {
        return lastChannelSummary;
    }

    public RadioMap.Diagnostics diagnostics() {
        return lastDiagnostics != null ? lastDiagnostics : calibration.map.diagnose(null);
    }

    public boolean busy() {
        return listening;
    }

    public int rooms() {
        return calibration.map.size();
    }

    public int count(int room) {
        return calibration.map.count(room);
    }

    public int estimate() {
        return estimatedRoom;
    }

    public String status() {
        return message;
    }

    public boolean hasPermission() {
        return app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public void start() {
        if (running) return;
        running = true;
        refresh.run();
    }

    public void stop() {
        running = false;
        main.removeCallbacks(refresh);
        cancelScan();
        currentLink = null;
        discardEstimate();
        message = hint();
    }

    public void clear() {
        cancelScan();
        discardEstimate();
        lastChannelSummary = null;
        lastDiagnostics = null;
        calibration.clear();
        update("已清空房间指纹");
    }

    public void learn(int room) {
        if (room < 0) throw new IllegalArgumentException("Room ID must be non-negative");
        request(room);
    }

    public void locate() {
        request(FIND);
    }

    public static int frequencyToChannel(int freqMHz) {
        if (freqMHz == 2484) return 14;
        if (freqMHz >= 2412 && freqMHz <= 2472) return (freqMHz - 2407) / 5;
        if (freqMHz >= 5180 && freqMHz <= 5885) return (freqMHz - 5000) / 5;
        if (freqMHz >= 5955 && freqMHz <= 7115) return (freqMHz - 5950) / 5;
        return 0;
    }

    private final Runnable refresh =
            new Runnable() {
                @Override
                public void run() {
                    if (!running) return;
                    currentLink = readLink();
                    main.postDelayed(this, LINK_INTERVAL_MS);
                    changed.run();
                }
            };

    @SuppressWarnings("deprecation")
    private Link readLink() {
        try {
            if (wifi == null || !wifi.isWifiEnabled()) return null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && connectivity != null) {
                Network network = connectivity.getActiveNetwork();
                NetworkCapabilities caps =
                        network == null ? null : connectivity.getNetworkCapabilities(network);
                if (caps != null
                        && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && caps.getTransportInfo() instanceof WifiInfo) {
                    WifiInfo info = (WifiInfo) caps.getTransportInfo();
                    if (validRssi(info)) return new Link(info);
                }
            }
            // Also covers a VPN or cellular default route with a secondary Wi-Fi link.
            WifiInfo info = wifi.getConnectionInfo();
            return info != null
                            && info.getSupplicantState() == SupplicantState.COMPLETED
                            && validRssi(info)
                    ? new Link(info)
                    : null;
        } catch (SecurityException
                | IllegalStateException
                | UnsupportedOperationException unavailable) {
            return null;
        }
    }

    private static boolean validRssi(WifiInfo info) {
        // Exclude Android's -127 sentinel and unsigned/absent driver values.
        return info.getRssi() > -127 && info.getRssi() < 0;
    }

    @SuppressLint("MissingPermission") // hasPermission() immediately before any active scan.
    @SuppressWarnings("deprecation")
    private void request(int room) {
        if (!running || busy()) return;
        discardEstimate();
        if (room == FIND && rooms() < 2) {
            update(hint());
            return;
        }
        if (!hasPermission()) {
            update(NEED_PERMISSION);
            return;
        }
        try {
            if (wifi == null || !wifi.isWifiEnabled()) {
                update("请先打开 Wi-Fi");
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                LocationManager location = app.getSystemService(LocationManager.class);
                if (location == null || !location.isLocationEnabled()) {
                    update("请打开系统定位服务");
                    return;
                }
                long now = SystemClock.elapsedRealtime();
                while (!requests.isEmpty() && now - requests.peekFirst() >= 120_000) {
                    requests.removeFirst();
                }
                if (requests.size() >= 4) {
                    long seconds = (requests.peekFirst() + 120_000 - now + 999) / 1000;
                    update("扫描频繁，" + seconds + " 秒后再试");
                    return;
                }
            }
            IntentFilter filter = new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                app.registerReceiver(receiver, filter);
            }
            listening = true;
            pendingRoom = room;
            requestUs = SystemClock.elapsedRealtimeNanos() / 1000;
            if (!wifi.startScan()) {
                finish("系统暂未扫描，请稍后重试");
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) requests.addLast(requestUs / 1000);
            main.postDelayed(timeout, SCAN_TIMEOUT_MS);
        } catch (SecurityException denied) {
            finish(NEED_PERMISSION);
            return;
        } catch (IllegalStateException | UnsupportedOperationException unavailable) {
            finish("本机暂时无法扫描");
            return;
        }
        update(room == FIND ? "识别中，请在原地稍候" : "标定中，请在原地稍候");
    }

    private final BroadcastReceiver receiver =
            new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (!listening
                            || !WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(
                                    intent.getAction())) {
                        return;
                    }
                    if (!intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) {
                        finish("扫描未更新，请稍后重试");
                        return;
                    }
                    consumeScan();
                }
            };

    @SuppressLint(
            "MissingPermission") // Permission may have changed while waiting for the callback.
    private void consumeScan() {
        if (!hasPermission()) {
            finish(NEED_PERMISSION);
            return;
        }
        List<ScanResult> results;
        try {
            results = wifi.getScanResults();
        } catch (SecurityException denied) {
            finish(NEED_PERMISSION);
            return;
        } catch (IllegalStateException | UnsupportedOperationException unavailable) {
            finish("无法读取本次扫描");
            return;
        }
        long endUs = SystemClock.elapsedRealtimeNanos() / 1000;
        if (endUs - requestUs > SCAN_TIMEOUT_MS * 1000L) {
            timeout.run();
            return;
        }
        RadioMap.Scan scan = calibration.scan(requestUs, endUs);
        int fresh = 0, band24 = 0, band5 = 0, band6 = 0, strongest = -127;
        Map<Integer, Integer> chCounts = new TreeMap<>();
        int busy24Ch = 0, busy24Cnt = 0, busy5Ch = 0, busy5Cnt = 0;
        for (ScanResult result : results) {
            scan.add(result.BSSID, result.level, result.timestamp);
            if (result.timestamp > requestUs
                    && result.timestamp <= endUs
                    && result.level >= -90
                    && result.level < 0) {
                fresh++;
                if (result.level > strongest) strongest = result.level;
                int freq = result.frequency;
                int ch = frequencyToChannel(freq);
                if (ch > 0) {
                    int cnt = chCounts.getOrDefault(ch, 0) + 1;
                    chCounts.put(ch, cnt);
                    if (freq < 3000) {
                        band24++;
                        if (cnt > busy24Cnt) {
                            busy24Cnt = cnt;
                            busy24Ch = ch;
                        }
                    } else if (freq < 5925) {
                        band5++;
                        if (cnt > busy5Cnt) {
                            busy5Cnt = cnt;
                            busy5Ch = ch;
                        }
                    } else {
                        band6++;
                    }
                }
            }
        }
        if (fresh > 0) {
            lastChannelSummary =
                    new ChannelSummary(
                            fresh,
                            band24,
                            band5,
                            band6,
                            strongest,
                            busy24Ch,
                            busy24Cnt,
                            busy5Ch,
                            busy5Cnt,
                            chCounts,
                            System.currentTimeMillis());
        }
        Map<String, Integer> sample = scan.strongest();
        if (sample.isEmpty()) {
            finish("没有新鲜信号，请稍后重试");
        } else if (sample.size() < RadioMap.MIN_APS) {
            finish("需要至少 2 个有效热点");
        } else if (pendingRoom != FIND) {
            calibration.save(pendingRoom, sample);
            lastDiagnostics = calibration.map.diagnose(null);
            finish("已标定 " + sample.size() + " 个热点 · " + rooms() + " 间");
        } else {
            lastDiagnostics = calibration.map.diagnose(sample);
            estimatedRoom = lastDiagnostics.acceptedRoom;
            if (estimatedRoom == RadioMap.UNKNOWN) {
                finish("匹配不确定，建议补充标定");
            } else {
                main.postDelayed(expire, 60_000);
                finish("本次估计 · " + sample.size() + " 个热点");
            }
        }
    }

    private final Runnable timeout = () -> finish("扫描超时，请稍后重试");
    private final Runnable expire =
            () -> {
                estimatedRoom = RadioMap.UNKNOWN;
                update("估计已过期，请重新识别");
            };

    private void discardEstimate() {
        main.removeCallbacks(expire);
        estimatedRoom = RadioMap.UNKNOWN;
    }

    private void cancelScan() {
        main.removeCallbacks(timeout);
        if (listening) app.unregisterReceiver(receiver);
        listening = false;
    }

    private void finish(String status) {
        cancelScan();
        update(status);
    }

    private void update(String status) {
        message = status;
        changed.run();
    }
}
