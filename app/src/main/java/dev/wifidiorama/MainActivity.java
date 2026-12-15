package dev.wifidiorama;

import static android.view.Gravity.*;
import static android.view.ViewGroup.LayoutParams.*;

import android.Manifest;
import android.app.*;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

import dev.wifidiorama.radio.WifiSurvey;

import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int GONE = View.GONE, VISIBLE = View.VISIBLE;
    private static final int PAPER = 0xFFF1F6F5,
            INK = 0xFF152F31,
            SUB = 0xFF587173,
            MINT = 0xFF087B65,
            PALE = 0xFFE0F2EA,
            GRAY = 0xFFE7EFED,
            WHITE = Color.WHITE;
    private static final int SCAN = 43;
    private Stage stage;
    private FloorPlan plan;
    private WifiSurvey radio;
    private SignalTrend trend;
    private boolean denied;
    private Readings readings;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean paused, scrubbing, compact, wide, full, inForeground, roaming;
    private final Runnable roamTick =
            new Runnable() {
                @Override
                public void run() {
                    if (!roaming || !stage.real || !inForeground) return;
                    if (!radio.hasPermission() || radio.rooms() < 2) {
                        stopRoaming();
                        return;
                    }
                    if (!radio.busy()) radio.locate();
                    main.postDelayed(this, 35_000);
                }
            };

    private void stopRoaming() {
        main.removeCallbacks(roamTick);
        roaming = false;
    }

    private long last;
    private int pending = -2, lastSecond = -1;
    private LinearLayout switches, footer, controlRow, demo, measure, head;
    private TextView badge,
            modeDemo,
            modeRadio,
            link,
            trail,
            wave,
            hint,
            overview,
            clock,
            sceneCaption,
            edit,
            stat;
    private TextView sampleCount, storePoint, fingerprint, picked, detail;
    private ImageView play, undo;
    private final TextView[] names = new TextView[3], places = new TextView[3];
    private final LinearLayout[] subjects = new LinearLayout[3];
    private TextView scanStatus;
    private SeekBar position;
    private AlertDialog scanDialog;
    private boolean settingPosition;
    private final Runnable advance =
            new Runnable() {
                @Override
                public void run() {
                    if (!inForeground) return;
                    long now = SystemClock.elapsedRealtime();
                    if (!stage.real && !paused && !scrubbing) {
                        stage.seconds = (stage.seconds + (now - last) / 1000f) % Motion.DURATION;
                        stage.drawScene();
                        if ((int) stage.seconds != lastSecond) updateSubjects();
                        if (!settingPosition) position.setProgress((int) (stage.seconds * 100));
                    }
                    last = now;
                    main.postDelayed(this, stage.real || paused ? 170 : 33);
                }
            };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getDecorView().getWindowInsetsController();
            if (controller != null) {
                int lights =
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(lights, lights);
            }
        } else {
            window.getDecorView()
                    .setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                    | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        plan = FloorPlan.load(this);
        readings = new Readings(this, plan);
        radio = new WifiSurvey(this, this::syncRadio);
        int screenH = getResources().getConfiguration().screenHeightDp;
        wide = getResources().getConfiguration().screenWidthDp > screenH;
        compact = screenH < 730 || wide;
        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener(
                (v, insets) -> {
                    if (Build.VERSION.SDK_INT >= 30) {
                        Insets sys =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout());
                        v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                    } else
                        v.setPadding(
                                insets.getSystemWindowInsetLeft(),
                                insets.getSystemWindowInsetTop(),
                                insets.getSystemWindowInsetRight(),
                                insets.getSystemWindowInsetBottom());
                    return insets;
                });
        head = row();
        head.setPadding(dp(19), 0, dp(10), 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_home);
        head.addView(logo, lp(33, 33));
        TextView title = label("上帝视角", 21, INK, true);
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, flex());
        link = button("未连接", "wifi", MINT, PALE, 16, () -> switchPage(true));
        link.setTextSize(12);
        link.setPadding(dp(11), 0, dp(11), 0);
        head.addView(link, lp(WRAP_CONTENT, 33));
        head.addView(icon("info", "关于空间感知", this::about), lp(42, 42));
        root.addView(head, lp(MATCH_PARENT, compact ? 50 : 66));
        switches = row();
        switches.setPadding(dp(4), dp(4), dp(4), dp(4));
        switches.setBackground(bg(0xFFE1EBE9, 16));
        modeDemo = button("立体沙盘", "box", MINT, WHITE, 13, () -> switchPage(false));
        modeRadio = button("Wi-Fi 实测", "wifi", SUB, 0, 13, () -> switchPage(true));
        switches.addView(modeDemo, flex());
        switches.addView(modeRadio, flex());
        LinearLayout.LayoutParams sw = lp(MATCH_PARENT, compact ? 42 : 48);
        sw.setMargins(dp(18), 0, dp(18), dp(wide ? 3 : 5));
        root.addView(switches, sw);

        LinearLayout content = wide ? row() : column();
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        stage = new Stage(this);
        stage.data = readings;
        stage.changed = this::syncAll;
        stage.seconds = state != null ? state.getFloat("seconds") : 2.15f;
        paused = state != null && state.getBoolean("paused");
        pending = state == null ? -2 : state.getInt("pending", -2);
        content.addView(
                stage,
                wide
                        ? new LinearLayout.LayoutParams(0, -1, 1)
                        : new LinearLayout.LayoutParams(-1, 0, 1));
        badge = label("", 12, MINT, true);
        mark(badge, "dot", MINT, 14);
        badge.setGravity(CENTER);
        badge.setPadding(dp(9), 0, dp(12), 0);
        badge.setBackground(bg(0xEFFFFFFF, 15));
        floatView(badge, WRAP_CONTENT, 31, TOP | START, 16, 9);
        edit = button("画户型", "edit", INK, WHITE, 15, this::editPlan);
        edit.setTextSize(12);
        floatView(edit, 92, 33, TOP | END, 16, 9);
        controlRow = row();
        controlRow.setBackground(bg(0xF5FFFFFF, 17));
        controlRow.addView(
                icon(
                        "plane",
                        "垂直俯视",
                        () -> {
                            stage.overhead();
                            syncAll();
                        }),
                lp(40, 40));
        controlRow.addView(
                icon(
                        "center",
                        "复位",
                        () -> {
                            stage.reset();
                            syncAll();
                        }),
                lp(40, 40));
        controlRow.addView(icon("expand", "切换全屏沙盘", this::expand), lp(40, 40));
        floatView(controlRow, WRAP_CONTENT, 40, BOTTOM | END, 14, 10);
        hint = label("", 11, SUB, false);
        floatView(hint, WRAP_CONTENT, 40, BOTTOM | START, 18, 10);

        footer = column();
        footer.setBackground(bg(WHITE, 25));
        footer.setPadding(dp(18), dp(compact ? 6 : 12), dp(18), dp(compact ? 7 : 13));
        demo = column();
        measure = column();
        buildDemo();
        buildMeasure();
        footer.addView(demo);
        footer.addView(measure);
        ScrollView lower = new ScrollView(this);
        lower.setVerticalScrollBarEnabled(false);
        lower.addView(footer, new ScrollView.LayoutParams(-1, -2));
        if (wide) {
            content.addView(
                    lower,
                    lp(Math.min(346, getResources().getConfiguration().screenWidthDp / 2), -1));
        } else content.addView(lower, lp(-1, -2));
        setContentView(root);
        switchPage(state != null && state.getBoolean("real"));
        if (state != null) {
            stage.seconds = state.getFloat("seconds");
            stage.trails = state.getBoolean("trails", true);
            stage.waves = state.getBoolean("waves", true);
            stage.room = state.getInt("room", -1);
            stage.selX = state.getFloat("x", Float.NaN);
            stage.selZ = state.getFloat("z");
            stage.active = state.getInt("actor", -1);
            stage.yaw = state.getFloat("yaw");
            stage.pitch = state.getFloat("pitch");
            stage.cx = state.getFloat("cx");
            stage.cz = state.getFloat("cz");
            stage.zoom = state.getFloat("zoom", 1);
            if (state.getBoolean("full")) expand();
            syncAll();
        }
    }

    private void buildDemo() {
        LinearLayout bar = row();
        overview = label("全屋动态", 17, INK, true);
        bar.addView(overview, flex());
        trail =
                button(
                        "轨迹",
                        "trail",
                        MINT,
                        PALE,
                        16,
                        () -> {
                            stage.trails = !stage.trails;
                            syncAll();
                        });
        wave =
                button(
                        "波纹",
                        "wifi",
                        MINT,
                        PALE,
                        16,
                        () -> {
                            stage.waves = !stage.waves;
                            syncAll();
                        });
        for (TextView v : new TextView[] {trail, wave}) {
            v.setTextSize(12);
            bar.addView(v, lp(74, 32));
            spacer(bar, 6);
        }
        demo.addView(bar, lp(-1, compact ? 40 : 44));
        LinearLayout list = row();
        for (int i = 0; i < 3; i++) {
            final int id = i;
            LinearLayout item = row();
            subjects[i] = item;
            item.setPadding(dp(9), dp(2), dp(4), dp(2));
            item.setOnClickListener(v -> stage.follow(id));
            ImageView emblem = new ImageView(this);
            emblem.setBackground(bg((Stage.COLORS[i] & 0xFFFFFF) | 0x1D000000, 17));
            emblem.setPadding(dp(6), dp(6), dp(6), dp(6));
            emblem.setImageDrawable(new Glyph(i == 2 ? "cat" : "person", Stage.COLORS[i]));
            item.addView(emblem, lp(31, 31));
            spacer(item, 7);
            LinearLayout col = column();
            col.setGravity(CENTER_VERTICAL);
            names[i] = label(Stage.NAMES[i], 14, INK, true);
            places[i] = label("", 12, SUB, false);
            col.addView(names[i], lp(-1, 22));
            col.addView(places[i], lp(-1, 19));
            item.addView(col, flex());
            if (i > 0) spacer(list, 7);
            list.addView(item, flex());
        }
        demo.addView(list, lp(-1, compact ? 56 : 66));
        LinearLayout timeline = row();
        play = icon("pause", "暂停模拟", this::togglePlay);
        play.setBackground(buttonBg(MINT, 20));
        timeline.addView(play, lp(39, 39));
        spacer(timeline, 10);
        position = new SeekBar(this);
        position.setMax(Motion.DURATION * 100);
        position.setContentDescription("模拟时间轴");
        position.setThumbTintList(ColorStateList.valueOf(MINT));
        position.setProgressTintList(ColorStateList.valueOf(MINT));
        position.setPadding(dp(8), 0, dp(12), 0);
        position.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                        if (!fromUser) return;
                        settingPosition = true;
                        stage.seconds = Math.min(59.999f, progress / 100f);
                        stage.drawScene();
                        updateSubjects();
                        settingPosition = false;
                    }

                    public void onStartTrackingTouch(SeekBar bar) {
                        scrubbing = true;
                    }

                    public void onStopTrackingTouch(SeekBar bar) {
                        scrubbing = false;
                        last = SystemClock.elapsedRealtime();
                    }
                });
        timeline.addView(position, flex());
        clock = label("", 12, INK, true);
        clock.setTypeface(Typeface.MONOSPACE);
        clock.setGravity(CENTER);
        timeline.addView(clock, lp(85, -1));
        demo.addView(timeline, lp(-1, compact ? 52 : 64));
        sceneCaption = label("轻触角色跟随 · 轨迹与无线波纹均为模拟", 12, SUB, false);
        demo.addView(sceneCaption, lp(-1, 22));
    }

    private void buildMeasure() {
        LinearLayout row = row();
        stat = label("", 17, INK, true);
        trend = new SignalTrend(this);
        if (!wide
                && getResources().getConfiguration().screenWidthDp >= 390
                && getResources().getConfiguration().fontScale <= 1.1f) {
            row.addView(stat, lp(-2, -1));
            LinearLayout.LayoutParams grow = flex();
            grow.setMargins(dp(8), dp(6), dp(10), dp(6));
            row.addView(trend, grow);
        } else row.addView(stat, flex());
        sampleCount = button("", "", MINT, PALE, 13, this::showPoints);
        sampleCount.setTextSize(12);
        sampleCount.setPadding(dp(10), 0, dp(10), 0);
        row.addView(sampleCount, lp(-2, 33));
        spacer(row, 5);
        undo =
                icon(
                        "undo",
                        "撤销上个信号点",
                        () -> {
                            readings.undo(plan);
                            syncAll();
                        });
        row.addView(undo, lp(38, 38));
        measure.addView(row, lp(-1, 43));
        picked = label("", 13, INK, true);
        measure.addView(picked, lp(-1, 25));
        detail = label("", 12, SUB, false);
        measure.addView(detail, lp(-1, 26));
        LinearLayout group = row();
        storePoint = button("记录信号", "pin", WHITE, MINT, 15, this::record);
        fingerprint = button("房间指纹", "plane", MINT, PALE, 15, this::showScan);
        group.addView(storePoint, flex());
        spacer(group, 10);
        group.addView(fingerprint, flex());
        LinearLayout.LayoutParams buttons = lp(-1, 46);
        buttons.setMargins(0, dp(6), 0, dp(7));
        measure.addView(group, buttons);
        LinearLayout legend = row();
        String[] text = {"强", "良好", "偏弱", "弱"};
        int[] levels = {-50, -61, -72, -83};
        for (int i = 0; i < 4; i++) {
            TextView v = label(text[i], 11, SUB, false);
            mark(v, "dot", Readings.hue(levels[i]), 16);
            legend.addView(v, flex());
        }
        TextView clear = label("清空数据", 12, SUB, true);
        clear.setGravity(CENTER);
        clear.setOnClickListener(v -> confirmClear());
        legend.addView(clear, lp(67, 32));
        measure.addView(legend, lp(-1, 32));
    }

    private void switchPage(boolean real) {
        if (!real) stopRoaming();
        if (stage.real != real || demo.getVisibility() == VISIBLE) stage.switchMode(real, plan);
        if (full) expand();
        demo.setVisibility(real ? GONE : VISIBLE);
        measure.setVisibility(real ? VISIBLE : GONE);
        edit.setVisibility(real ? VISIBLE : GONE);
        selected(modeDemo, !real, "box", WHITE);
        selected(modeRadio, real, "wifi", WHITE);
        last = SystemClock.elapsedRealtime();
        syncAll();
    }

    private void expand() {
        full = !full;
        ((View) footer.getParent()).setVisibility(full ? GONE : VISIBLE);
        switches.setVisibility(full ? GONE : VISIBLE);
        edit.setVisibility(!full && stage.real ? VISIBLE : GONE);
        stage.drawScene();
        syncAll();
    }

    private void togglePlay() {
        paused = !paused;
        last = SystemClock.elapsedRealtime();
        syncAll();
    }

    private void syncAll() {
        stage.drawScene();
        selected(trail, stage.trails, "trail", PALE);
        selected(wave, stage.waves, "wifi", PALE);
        play.setImageDrawable(new Glyph(paused ? "play" : "pause", WHITE));
        play.setContentDescription(paused ? "播放模拟" : "暂停模拟");
        if (!stage.real) {
            badge.setText(paused ? "样板间 · 已暂停" : "样板间 · 模拟中");
            hint.setText(stage.active == -1 ? "拖动旋转 · 双指缩放" : "跟随中 · 双击复位");
            for (int i = 0; i < 3; i++) {
                int tone = Stage.COLORS[i];
                GradientDrawable back =
                        bg(stage.active == i ? ((tone & 0xFFFFFF) | 0x18000000) : 0xFFF3F7F6, 15);
                if (stage.active == i) back.setStroke(dp(1), tone);
                subjects[i].setBackground(back);
            }
            updateSubjects();
            position.setProgress((int) (stage.seconds * 100));
        }
        syncRadio();
    }

    private void updateSubjects() {
        if (stage.real) return;
        lastSecond = (int) stage.seconds;
        clock.setText(String.format(Locale.ROOT, "00:%02d/01:00", lastSecond));
        int here = 0;
        for (int i = 0; i < 3; i++) {
            Motion.Pose q = Motion.at(i, stage.seconds);
            int room = stage.plan.roomAt(q.x, q.z);
            if (room == stage.room) here++;
            places[i].setText(stage.plan.roomName(room));
        }
        overview.setText(
                stage.active >= 0
                        ? "跟随 · " + Stage.NAMES[stage.active]
                        : stage.room >= 0
                                ? stage.plan.roomName(stage.room) + " · " + here + " 位"
                                : "全屋动态");
        sceneCaption.setText(stage.active >= 0 ? "轻触同一角色退出跟随 · 当前为模拟轨迹" : "轻触角色跟随 · 轨迹与无线波纹均为模拟");
    }

    private void syncRadio() {
        WifiSurvey.Link now = radio.link();
        trend.receive(now);
        link.setText(now == null ? "未连接" : now.rssi + " dBm");
        if (!stage.real) return;
        badge.setText(plan.custom() ? "自绘户型 · 实测" : "样板户型 · 实测");
        hint.setText(stage.room < 0 ? "点按户型标记位置" : "采样位置 · " + plan.roomName(stage.room));
        stage.estimate = radio.estimate();
        stat.setText(
                now == null
                        ? "无有效 Wi-Fi 信号"
                        : now.rssi
                                + " dBm"
                                + (now.frequency == 0
                                        ? ""
                                        : "   "
                                                + String.format(
                                                        Locale.ROOT,
                                                        "%.1f GHz",
                                                        now.frequency / 1000f)));
        sampleCount.setText(getString(R.string.reading_count, readings.points.size()));
        undo.setAlpha(readings.points.isEmpty() ? .35f : 1);
        undo.setEnabled(!readings.points.isEmpty());
        String room = plan.roomName(stage.room);
        picked.setText(stage.room < 0 ? "走到实地，点按户型中的对应位置" : room + "  ·  已标记位置，点击「记录信号」采样");
        if (now == null) picked.setText(R.string.need_wifi);
        String speed = now != null && now.speed > 0 ? "链路 " + now.speed + " Mbps · " : "";
        detail.setText(
                radio.estimate() >= 0
                        ? getString(
                                R.string.est_location,
                                plan.roomName(radio.estimate()),
                                radio.status())
                        : radio.busy() || roaming
                                ? radio.status()
                                : !readings.points.isEmpty()
                                        ? "圆点为实测，色块为同一房间内的插值"
                                        : speed + "数据只保存在本机");
        fingerprint.setText(roaming ? "漫游中" : "房间指纹");
        if (scanStatus != null) refreshScan();
        stage.labels.invalidate();
    }

    private void record() {
        if (radio.link() == null) {
            toast("请先连接 Wi-Fi");
            return;
        }
        if (stage.room < 0 || Float.isNaN(stage.selX)) {
            toast("先在户型上点选你所在的位置");
            return;
        }
        int value = radio.link().rssi;
        readings.add(plan, stage.selX, stage.selZ, value);
        toast(plan.roomName(stage.room) + " 已记录 " + value + " dBm");
        syncAll();
    }

    private void showPoints() {
        if (readings.points.isEmpty()) {
            toast("在户型上点选位置，再点击记录信号");
            return;
        }
        int n = readings.points.size();
        String[] choices = new String[n];
        for (int i = 0; i < n; i++) {
            Readings.Point p = readings.points.get(n - 1 - i);
            choices[i] =
                    String.format(
                            Locale.ROOT,
                            "%02d    %s      %d dBm",
                            n - i,
                            plan.roomName(plan.roomAt(p.x, p.z)),
                            p.rssi);
        }
        new AlertDialog.Builder(this)
                .setTitle("本机信号点 · 最近 160 条")
                .setItems(
                        choices,
                        (d, i) -> {
                            Readings.Point p = readings.points.get(n - 1 - i);
                            stage.selX = p.x;
                            stage.selZ = p.z;
                            stage.room = plan.roomAt(p.x, p.z);
                            stage.overhead();
                            syncAll();
                        })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空实测数据？")
                .setMessage("将删除这台手机上的信号点与房间指纹。保留已绘制的户型。")
                .setNegativeButton("取消", null)
                .setPositiveButton(
                        "清空",
                        (d, i) -> {
                            stopRoaming();
                            readings.clear(plan);
                            radio.clear();
                            stage.room = -1;
                            stage.selX = Float.NaN;
                            syncAll();
                        })
                .show();
    }

    private void editPlan() {
        stopRoaming();
        syncRadio();
        PlanEditor.show(
                this,
                plan,
                () -> {
                    radio.clear();
                    plan = FloorPlan.load(this);
                    readings.clear(plan);
                    stage.switchMode(true, plan);
                    syncAll();
                });
    }

    private void showScan() {
        if (scanDialog != null && scanDialog.isShowing()) return;
        LinearLayout content = column();
        int pad = dp(22);
        content.setPadding(pad, dp(13), pad, dp(10));
        TextView note = label("在两个房间各标定一次，再点「识别本机」。每次须有至少两个有效热点，系统可能限制扫描频率。", 14, SUB, false);
        note.setSingleLine(false);
        note.setLineSpacing(dp(2), 1);
        content.addView(note, lp(-1, -2));
        TextView explain = label("仅此功能请求精确位置，用于前台 Wi-Fi 扫描。热点标识加盐散列后存于本机。", 12, SUB, false);
        explain.setSingleLine(false);
        explain.setPadding(0, dp(8), 0, dp(10));
        content.addView(explain, lp(-1, -2));
        LinearLayout row = row();
        for (int i = 0; i < 4; i++) {
            if (!plan.hasRoom(i)) continue;
            int room = i;
            if (row.getChildCount() == 2) {
                content.addView(row, lp(-1, 50));
                row = row();
            }
            TextView b =
                    button("标定" + plan.roomName(i), "", MINT, PALE, 12, () -> requestScan(room));
            b.setTag(i);
            LinearLayout.LayoutParams params = flex();
            params.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(b, params);
        }
        if (row.getChildCount() != 0) content.addView(row, lp(-1, 50));
        scanStatus = label("", 14, INK, true);
        scanStatus.setSingleLine(false);
        scanStatus.setPadding(0, dp(12), 0, dp(12));
        content.addView(scanStatus, lp(-1, -2));
        content.addView(button("识别本机", "pin", WHITE, MINT, 13, () -> requestScan(-1)), lp(-1, 48));
        TextView travel =
                button(
                        roaming ? "停止漫游" : "开始漫游",
                        "",
                        MINT,
                        PALE,
                        13,
                        () -> {
                            if (roaming) stopRoaming();
                            else {
                                if (radio.rooms() < 2) {
                                    toast("请至少标定两个不同房间");
                                    return;
                                }
                                if (!radio.hasPermission()) {
                                    requestScan(-1);
                                    return;
                                }
                                roaming = true;
                                main.post(roamTick);
                            }
                            scanDialog.dismiss();
                            syncRadio();
                        });
        LinearLayout.LayoutParams prm = lp(-1, 44);
        prm.topMargin = dp(8);
        content.addView(travel, prm);
        TextView desc = label("漫游时每 35 秒尝试识别，离开实测页或退到后台即停止。", 12, SUB, false);
        desc.setSingleLine(false);
        desc.setPadding(0, dp(7), 0, 0);
        content.addView(desc, lp(-1, -2));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        scanDialog =
                new AlertDialog.Builder(this)
                        .setTitle("房间指纹")
                        .setView(scroll)
                        .setNeutralButton(
                                "位置设置",
                                (d, i) ->
                                        startActivity(
                                                new Intent(
                                                        Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                        .setPositiveButton("完成", null)
                        .create();
        scanDialog.setOnDismissListener(
                d -> {
                    scanStatus = null;
                    scanDialog = null;
                });
        refreshScan();
        scanDialog.show();
    }

    private void refreshScan() {
        StringBuilder samples = new StringBuilder();
        for (int i = 0; i < 4; i++)
            if (plan.hasRoom(i)) {
                samples.append(plan.roomName(i)).append(" ").append(radio.count(i)).append("   ");
            }
        String found =
                radio.estimate() >= 0 ? "本机约在「" + plan.roomName(radio.estimate()) + "」\n" : "";
        String state = denied && !radio.hasPermission() ? "未获得精确位置权限。普通信号采样仍可使用。" : radio.status();
        scanStatus.setText(getString(R.string.status_detail, samples.toString(), found, state));
    }

    private void requestScan(int id) {
        if (radio.busy()) {
            toast("正在扫描，请稍候");
            return;
        }
        if (id == -1 && radio.rooms() < 2) {
            toast("请先在两个房间分别标定");
            return;
        }
        if (!radio.hasPermission()) {
            pending = id;
            requestPermissions(
                    new String[] {
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    },
                    SCAN);
            return;
        }
        if (id >= 0) radio.learn(id);
        else radio.locate();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req != SCAN) return;
        if (!radio.hasPermission()) {
            pending = -2;
            denied = true;
            if (scanStatus != null) refreshScan();
            if (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                new AlertDialog.Builder(this)
                        .setTitle("未开启精确位置")
                        .setMessage("如需使用房间指纹，可在应用权限中开启精确位置。")
                        .setNegativeButton("稍后", null)
                        .setPositiveButton(
                                "应用设置",
                                (d, i) ->
                                        startActivity(
                                                new Intent(
                                                        Settings
                                                                .ACTION_APPLICATION_DETAILS_SETTINGS,
                                                        Uri.parse("package:" + getPackageName()))))
                        .show();
            }
            return;
        }
        resumeScan();
    }

    private void resumeScan() {
        if (pending < -1 || !radio.hasPermission() || !inForeground) return;
        int id = pending;
        pending = -2;
        if (stage.real) {
            showScan();
            requestScan(id);
        }
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle("上帝视角  ·  0.1.0")
                .setMessage(
                        "立体沙盘\n"
                            + "四个房间、家具、两个人、橘猫和无线波纹都是演示模型。拖动旋转，双指平移或缩放，点按角色跟随。\n\n"
                            + "Wi-Fi 实测\n"
                            + "顶部数值来自本机当前连接。先画自己的户型或使用样板图，再到对应位置记录信号。色块为局部估算。\n\n"
                            + "房间指纹\n"
                            + "按需扫描附近热点，估计拿着手机的人在哪个已标定房间。不能自动识别墙、家具、其他人或宠物。数据仅在本机保存。")
                .setPositiveButton("知道了", null)
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putFloat("seconds", stage.seconds);
        out.putBoolean("paused", paused);
        out.putBoolean("real", stage.real);
        out.putBoolean("waves", stage.waves);
        out.putBoolean("trails", stage.trails);
        out.putInt("room", stage.room);
        out.putFloat("x", stage.selX);
        out.putFloat("z", stage.selZ);
        out.putInt("actor", stage.active);
        out.putBoolean("full", full);
        out.putInt("pending", pending);
        out.putFloat("yaw", stage.yaw);
        out.putFloat("pitch", stage.pitch);
        out.putFloat("cx", stage.cx);
        out.putFloat("cz", stage.cz);
        out.putFloat("zoom", stage.zoom);
    }

    @Override
    protected void onStart() {
        super.onStart();
        radio.start();
    }

    @Override
    protected void onDestroy() {
        if (scanDialog != null) scanDialog.dismiss();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        stage.gl.onResume();
        inForeground = true;
        stage.drawScene();
        last = SystemClock.elapsedRealtime();
        main.post(advance);
        resumeScan();
        if (roaming) {
            main.removeCallbacks(roamTick);
            main.postDelayed(roamTick, 35_000);
        }
    }

    @Override
    protected void onPause() {
        inForeground = false;
        main.removeCallbacks(advance);
        stage.gl.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        stopRoaming();
        radio.stop();
        super.onStop();
    }

    private int dp(int n) {
        return n <= 0 ? n : Math.round(n * getResources().getDisplayMetrics().density);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(CENTER_VERTICAL);
        return r;
    }

    private LinearLayout column() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        return r;
    }

    private LinearLayout.LayoutParams flex() {
        return new LinearLayout.LayoutParams(0, -1, 1);
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(dp(w), dp(h));
    }

    private void spacer(LinearLayout r, int w) {
        r.addView(new Space(this), lp(w, 1));
    }

    private void floatView(View v, int w, int h, int gravity, int horizontal, int vertical) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(w), dp(h), gravity);
        params.setMargins(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical));
        stage.addView(v, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setIncludeFontPadding(false);
        v.setGravity(START | CENTER_VERTICAL);
        return v;
    }

    private GradientDrawable bg(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private Drawable buttonBg(int color, int radius) {
        return new RippleDrawable(
                ColorStateList.valueOf(0x25105148), bg(color, radius), bg(WHITE, radius));
    }

    private void mark(TextView v, String icon, int col, int size) {
        if (icon.isEmpty()) return;
        Glyph g = new Glyph(icon, col);
        g.setBounds(0, 0, dp(size), dp(size));
        v.setCompoundDrawables(g, null, null, null);
        v.setCompoundDrawablePadding(dp(5));
    }

    private ImageView icon(String id, String description, Runnable action) {
        ImageView v = new ImageView(this);
        v.setBackground(buttonBg(0, 18));
        v.setPadding(dp(9), dp(9), dp(9), dp(9));
        v.setImageDrawable(new Glyph(id, INK));
        v.setContentDescription(description);
        v.setOnClickListener(t -> action.run());
        return v;
    }

    private TextView button(
            String text, String icon, int color, int background, int radius, Runnable action) {
        TextView v = label(text, 14, color, true);
        v.setGravity(CENTER);
        v.setBackground(buttonBg(background, radius));
        if (!icon.isEmpty()) {
            int gap = (text.length() > 3 ? 12 : 8);
            v.setPadding(dp(gap), 0, dp(gap), 0);
            mark(v, icon, color, 18);
        }
        v.setOnClickListener(b -> action.run());
        return v;
    }

    private void selected(TextView v, boolean enabled, String icon, int shade) {
        int color = enabled ? MINT : SUB;
        v.setTextColor(color);
        v.setSelected(enabled);
        v.setBackground(buttonBg(enabled ? shade : shade == WHITE ? 0 : GRAY, 14));
        mark(v, icon, color, shade == WHITE ? 19 : 16);
        v.setElevation(shade == WHITE && enabled ? dp(1) : 0);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
