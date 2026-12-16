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
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

import dev.wifidiorama.ai.AiCoordinator;
import dev.wifidiorama.ai.AiPhotoPrep;
import dev.wifidiorama.ai.AiRunServiceKt;
import dev.wifidiorama.ai.AiRuntime;
import dev.wifidiorama.ai.AiTaskBarView;
import dev.wifidiorama.ai.PreparedPhoto;
import dev.wifidiorama.ai.WifiAiController;
import dev.wifidiorama.radio.WifiSurvey;

import kotlin.Pair;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity implements WifiAiController.HostProvider {
    private static final int GONE = View.GONE, VISIBLE = View.VISIBLE;
    private static final int PAPER = 0xFFF1F6F5,
            INK = 0xFF152F31,
            SUB = 0xFF587173,
            MINT = 0xFF087B65,
            PALE = 0xFFE0F2EA,
            GRAY = 0xFFE7EFED,
            WHITE = Color.WHITE;
    private static final int SCAN = 43, REQ_PICK_PHOTO = 45, REQ_CAPTURE_PHOTO = 46;
    private Stage stage;
    private FloorPlan plan;
    private WifiSurvey radio;
    private SignalTrend trend;
    private boolean denied;
    private Readings readings;
    private AiCoordinator ai;
    private WifiAiController aiController;
    private AiTaskBarView aiTaskBar;
    private final ExecutorService photoExecutor = Executors.newSingleThreadExecutor();
    private Consumer<PreparedPhoto> pendingPhotoCallback;
    private File pendingCameraFile;
    private final Runnable aiListener = this::syncAiUi;
    private final WifiAiController.Host aiHost =
            new WifiAiController.Host() {
                @Override
                public FloorPlan floorPlan() {
                    return plan;
                }

                @Override
                public Readings readings() {
                    return readings;
                }

                @Override
                public WifiSurvey wifiSurvey() {
                    return radio;
                }

                @Override
                public SignalTrend signalTrend() {
                    return trend;
                }

                @Override
                public Stage stage() {
                    return stage;
                }

                @Override
                public void switchToDemoMode() {
                    if (stage.real) switchPage(false);
                    else syncAll();
                }

                @Override
                public void switchToRealMode() {
                    if (!stage.real) switchPage(true);
                    else syncAll();
                }

                @Override
                public void updateFloorPlanMeta(FloorPlan updated) {
                    updated.save(MainActivity.this);
                    plan = FloorPlan.load(MainActivity.this);
                    if (stage.real) stage.plan = plan;
                    syncAll();
                }

                @Override
                public void syncUi() {
                    syncAll();
                }
            };

    @Override
    public WifiAiController.Host aiHost() {
        return aiHost;
    }

    @Override
    public void reopenPlanEditorWithDraft(FloorPlan newDraft, FloorPlan undoBaseline) {
        stopRoaming();
        syncRadio();
        PlanEditor.showWithDraft(
                this,
                plan,
                newDraft,
                undoBaseline,
                aiController,
                this::openFloorPlanPhotoChooser,
                () -> {
                    radio.clear();
                    plan = FloorPlan.load(this);
                    readings.clear(plan);
                    stage.clearAiOverlays();
                    stage.setCustomScenario(null);
                    stage.switchMode(true, plan);
                    syncAll();
                });
    }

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
    private LinearLayout switches, footer, controlRow, demo, measure, head, aiOverlayBar;
    private TextView badge,
            modeDemo,
            modeRadio,
            link,
            aiHubBtn,
            trail,
            wave,
            livingAiBtn,
            hint,
            overview,
            clock,
            sceneCaption,
            edit,
            stat,
            overlayToggleBtn,
            overlayClearBtn;
    private TextView sampleCount, storePoint, fingerprint, picked, detail;
    private ImageView play, undo, keyIcon;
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
        ai = AiRuntime.get(this);
        aiController = AiRuntime.controller(this);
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
        head.setPadding(dp(16), 0, dp(8), 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_home);
        head.addView(logo, lp(31, 31));
        TextView title = label("上帝视角", 19, INK, true);
        title.setPadding(dp(8), 0, 0, 0);
        head.addView(title, flex());
        aiHubBtn =
                button(
                        "AI 管家",
                        "spark",
                        WHITE,
                        MINT,
                        16,
                        () -> aiController.openSpatialConcierge(this, aiHost));
        aiHubBtn.setTextSize(12);
        aiHubBtn.setPadding(dp(10), 0, dp(10), 0);
        head.addView(aiHubBtn, lp(WRAP_CONTENT, 32));
        spacer(head, 6);
        link = button("未连接", "wifi", MINT, PALE, 16, () -> switchPage(true));
        link.setTextSize(12);
        link.setPadding(dp(9), 0, dp(9), 0);
        head.addView(link, lp(WRAP_CONTENT, 32));
        keyIcon =
                icon(
                        "key",
                        "OpenAI API Key 设置",
                        () -> ai.openKeyDialog(this, null));
        head.addView(keyIcon, lp(38, 38));
        head.addView(icon("info", "关于空间感知", this::about), lp(38, 38));
        root.addView(head, lp(MATCH_PARENT, compact ? 48 : 60));

        switches = row();
        switches.setPadding(dp(4), dp(4), dp(4), dp(4));
        switches.setBackground(bg(0xFFE1EBE9, 16));
        modeDemo = button("立体沙盘", "box", MINT, WHITE, 13, () -> switchPage(false));
        modeRadio = button("Wi-Fi 实测", "wifi", SUB, 0, 13, () -> switchPage(true));
        switches.addView(modeDemo, flex());
        switches.addView(modeRadio, flex());
        LinearLayout.LayoutParams sw = lp(MATCH_PARENT, compact ? 40 : 46);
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

        // Floating AI heatmap/overlay toggle bar (appears when AI overlays or predictions are active)
        aiOverlayBar = row();
        aiOverlayBar.setVisibility(GONE);
        overlayToggleBtn =
                button(
                        "预测热图",
                        "spark",
                        WHITE,
                        0xFF4F46E5,
                        14,
                        () -> {
                            stage.showAiHeatmap = !stage.showAiHeatmap;
                            syncAll();
                        });
        overlayToggleBtn.setTextSize(11);
        overlayToggleBtn.setPadding(dp(9), 0, dp(9), 0);
        overlayClearBtn =
                button(
                        "清除预览",
                        "",
                        INK,
                        0xF0FFFFFF,
                        14,
                        () -> {
                            stage.clearAiOverlays();
                            syncAll();
                        });
        overlayClearBtn.setTextSize(11);
        overlayClearBtn.setPadding(dp(8), 0, dp(8), 0);
        aiOverlayBar.addView(overlayToggleBtn, lp(WRAP_CONTENT, 28));
        spacer(aiOverlayBar, 6);
        aiOverlayBar.addView(overlayClearBtn, lp(WRAP_CONTENT, 28));
        floatView(aiOverlayBar, WRAP_CONTENT, 30, TOP | START, 16, 46);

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

        // Persistent minimized AI task bar
        aiTaskBar = new AiTaskBarView(this, ai);
        LinearLayout.LayoutParams taskBarLp = lp(MATCH_PARENT, WRAP_CONTENT);
        taskBarLp.setMargins(dp(14), dp(4), dp(14), dp(4));
        root.addView(aiTaskBar, taskBarLp);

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
        String interrupted = ai.consumeInterruptedNotice();
        if (interrupted != null) {
            new AlertDialog.Builder(this)
                    .setTitle("AI 分析中断提醒")
                    .setMessage(interrupted)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    private void buildDemo() {
        LinearLayout bar = row();
        overview = label("全屋动态", 16, INK, true);
        bar.addView(overview, flex());
        livingAiBtn = button("AI 实景", "spark", WHITE, MINT, 16, this::toggleLivingScenario);
        livingAiBtn.setTextSize(11.5f);
        livingAiBtn.setPadding(dp(9), 0, dp(9), 0);
        bar.addView(livingAiBtn, lp(WRAP_CONTENT, 32));
        spacer(bar, 5);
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
            v.setTextSize(11.5f);
            bar.addView(v, lp(68, 32));
            spacer(bar, 5);
        }
        demo.addView(bar, lp(-1, compact ? 38 : 42));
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
        demo.addView(list, lp(-1, compact ? 54 : 62));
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
        demo.addView(timeline, lp(-1, compact ? 48 : 58));
        sceneCaption = label("轻触角色跟随 · 轨迹与无线波纹均为模拟", 12, SUB, false);
        demo.addView(sceneCaption, lp(-1, 22));
    }

    private void toggleLivingScenario() {
        if (stage.customScenario == null) {
            aiController.launchLivingScenario(this, aiHost);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("AI 实景生活模拟")
                .setMessage("当前正在自己的户型与实测信号上运行 AI 演绎。")
                .setPositiveButton("重新生成剧情", (d, w) -> aiController.launchLivingScenario(this, aiHost))
                .setNeutralButton(
                        "切回样板间",
                        (d, w) -> {
                            stage.setCustomScenario(null);
                            syncAll();
                        })
                .setNegativeButton("取消", null)
                .show();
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
        measure.addView(row, lp(-1, 41));
        picked = label("", 13, INK, true);
        measure.addView(picked, lp(-1, 24));
        detail = label("", 12, SUB, false);
        measure.addView(detail, lp(-1, 24));

        LinearLayout group = row();
        storePoint = button("记录信号", "pin", WHITE, MINT, 15, this::record);
        fingerprint = button("房间指纹", "plane", MINT, PALE, 15, this::showScan);
        group.addView(storePoint, flex());
        spacer(group, 10);
        group.addView(fingerprint, flex());
        LinearLayout.LayoutParams buttons = lp(-1, 44);
        buttons.setMargins(0, dp(5), 0, dp(6));
        measure.addView(group, buttons);

        // AI-driven spatial tools row
        LinearLayout aiRow = row();
        TextView coachBtn =
                button(
                        "AI 采样指导",
                        "pin",
                        MINT,
                        PALE,
                        13,
                        () -> aiController.launchSurveyCoach(this, aiHost));
        TextView optBtn =
                button(
                        "路由优化",
                        "router",
                        MINT,
                        PALE,
                        13,
                        () -> aiController.launchOptimizer(this, aiHost));
        TextView askBtn =
                button(
                        "空间管家",
                        "chat",
                        MINT,
                        PALE,
                        13,
                        () -> aiController.openSpatialConcierge(this, aiHost));
        for (TextView b : new TextView[] {coachBtn, optBtn, askBtn}) {
            b.setTextSize(12);
            b.setPadding(dp(6), 0, dp(6), 0);
        }
        aiRow.addView(coachBtn, flex());
        spacer(aiRow, 6);
        aiRow.addView(optBtn, flex());
        spacer(aiRow, 6);
        aiRow.addView(askBtn, flex());
        LinearLayout.LayoutParams aiLp = lp(-1, 36);
        aiLp.setMargins(0, 0, 0, dp(5));
        measure.addView(aiRow, aiLp);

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
        legend.addView(clear, lp(67, 30));
        measure.addView(legend, lp(-1, 30));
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

    private void syncAiUi() {
        if (aiTaskBar != null) aiTaskBar.sync();
        if (keyIcon != null) {
            keyIcon.setImageDrawable(new Glyph("key", ai.getConfigured() ? MINT : SUB));
        }
        if (aiOverlayBar != null) {
            boolean hasOverlays =
                    stage.aiHeatmap != null
                            || Float.isFinite(stage.previewRouterX)
                            || Float.isFinite(stage.coachTargetX)
                            || !stage.callouts.isEmpty();
            aiOverlayBar.setVisibility(!full && hasOverlays ? VISIBLE : GONE);
            if (overlayToggleBtn != null) {
                overlayToggleBtn.setVisibility(stage.aiHeatmap != null ? VISIBLE : GONE);
                overlayToggleBtn.setText(stage.showAiHeatmap ? "预测热图 · 切实测" : "实测热图 · 切预测");
            }
        }
    }

    private void syncAll() {
        stage.drawScene();
        selected(trail, stage.trails, "trail", PALE);
        selected(wave, stage.waves, "wifi", PALE);
        play.setImageDrawable(new Glyph(paused ? "play" : "pause", WHITE));
        play.setContentDescription(paused ? "播放模拟" : "暂停模拟");
        if (!stage.real) {
            boolean customSim = stage.customScenario != null;
            badge.setText(
                    customSim
                            ? (paused ? "AI 实景 · 已暂停" : "AI 实景 · 演绎中")
                            : (paused ? "样板间 · 已暂停" : "样板间 · 模拟中"));
            if (livingAiBtn != null) {
                livingAiBtn.setText(customSim ? "AI 实景✓" : "AI 实景");
            }
            hint.setText(stage.active == -1 ? "拖动旋转 · 双指缩放" : "跟随中 · 双击复位");
            for (int i = 0; i < 3; i++) {
                int tone = Stage.COLORS[i];
                GradientDrawable back =
                        bg(stage.active == i ? ((tone & 0xFFFFFF) | 0x18000000) : 0xFFF3F7F6, 15);
                if (stage.active == i) back.setStroke(dp(1), tone);
                subjects[i].setBackground(back);
                names[i].setText(stage.actorName(i));
            }
            updateSubjects();
            position.setProgress((int) (stage.seconds * 100));
        }
        syncAiUi();
        syncRadio();
    }

    private void updateSubjects() {
        if (stage.real) return;
        lastSecond = (int) stage.seconds;
        clock.setText(String.format(Locale.ROOT, "00:%02d/01:00", lastSecond));
        int here = 0;
        for (int i = 0; i < 3; i++) {
            Motion.Pose q = stage.actorPose(i, stage.seconds);
            int room = stage.plan.roomAt(q.x, q.z);
            if (room == stage.room) here++;
            places[i].setText(stage.plan.roomName(room));
        }
        overview.setText(
                stage.active >= 0
                        ? "跟随 · " + stage.actorName(stage.active)
                        : stage.room >= 0
                                ? stage.plan.roomName(stage.room) + " · " + here + " 位"
                                : stage.customScenario != null ? "AI 实景" : "全屋动态");
        if (stage.customScenario != null) {
            sceneCaption.setText(stage.customScenario.captionAt(stage.active, stage.seconds));
        } else {
            sceneCaption.setText(
                    stage.active >= 0 ? "轻触同一角色退出跟随 · 当前为模拟轨迹" : "轻触角色跟随 · 轨迹与无线波纹均为模拟");
        }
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
                                        ? (stage.showAiHeatmap
                                                ? "当前显示 AI 物理预测热图，可点击上方切回实测"
                                                : "圆点为实测，色块为同一房间内的插值")
                                        : speed + "离线测点存于本机，AI 分析需确认后发送");
        fingerprint.setText(roaming ? "漫游中" : "房间指纹");
        if (scanStatus != null) refreshScan();
        stage.labels.invalidate();
    }

    private void record() {
        WifiSurvey.Link now = radio.link();
        if (now == null) {
            toast("请先连接 Wi-Fi");
            return;
        }
        if (stage.room < 0 || Float.isNaN(stage.selX)) {
            toast("先在户型上点选你所在的位置");
            return;
        }
        readings.add(
                plan,
                stage.selX,
                stage.selZ,
                now.rssi,
                now.frequency,
                now.speed,
                System.currentTimeMillis());
        toast(plan.roomName(stage.room) + " 已记录 " + now.rssi + " dBm");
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
            String freq =
                    p.frequencyMHz > 0
                            ? String.format(Locale.ROOT, "  %.1fG", p.frequencyMHz / 1000f)
                            : "";
            choices[i] =
                    String.format(
                            Locale.ROOT,
                            "%02d    %s      %d dBm%s",
                            n - i,
                            plan.roomName(plan.roomAt(p.x, p.z)),
                            p.rssi,
                            freq);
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
                            stage.clearAiOverlays();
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
                aiController,
                this::openFloorPlanPhotoChooser,
                () -> {
                    radio.clear();
                    plan = FloorPlan.load(this);
                    readings.clear(plan);
                    stage.clearAiOverlays();
                    stage.setCustomScenario(null);
                    stage.switchMode(true, plan);
                    syncAll();
                });
    }

    private void openFloorPlanPhotoChooser(Consumer<PreparedPhoto> callback) {
        pendingPhotoCallback = callback;
        String[] options = {"从相册/文件选择户型图", "直接拍照导入"};
        new AlertDialog.Builder(this)
                .setTitle("导入户型图照片")
                .setItems(
                        options,
                        (d, which) -> {
                            if (which == 0) {
                                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                pick.addCategory(Intent.CATEGORY_OPENABLE);
                                pick.setType("image/*");
                                try {
                                    startActivityForResult(pick, REQ_PICK_PHOTO);
                                } catch (Exception e) {
                                    toast("无法打开系统图片选择器");
                                }
                            } else {
                                try {
                                    Pair<File, Uri> created =
                                            AiPhotoPrep.INSTANCE.createCameraFile(this);
                                    pendingCameraFile = created.getFirst();
                                    Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                                    cam.putExtra(MediaStore.EXTRA_OUTPUT, created.getSecond());
                                    cam.addFlags(
                                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                                    startActivityForResult(cam, REQ_CAPTURE_PHOTO);
                                } catch (Exception e) {
                                    toast("当前设备无法启动相机拍照，请改用相册选择");
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_PHOTO && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            Consumer<PreparedPhoto> cb = pendingPhotoCallback;
            pendingPhotoCallback = null;
            if (uri == null || cb == null) return;
            photoExecutor.execute(
                    () -> {
                        try {
                            PreparedPhoto prepared = AiPhotoPrep.INSTANCE.prepareFromUri(this, uri);
                            main.post(() -> cb.accept(prepared));
                        } catch (Exception e) {
                            main.post(() -> toast("无法读取所选图片或文件超过 5 MB"));
                        }
                    });
        } else if (requestCode == REQ_CAPTURE_PHOTO) {
            File file = pendingCameraFile;
            Consumer<PreparedPhoto> cb = pendingPhotoCallback;
            pendingCameraFile = null;
            pendingPhotoCallback = null;
            if (file == null) return;
            if (resultCode != RESULT_OK || cb == null) {
                // Always clean up unused capture file
                photoExecutor.execute(file::delete);
                return;
            }
            photoExecutor.execute(
                    () -> {
                        try {
                            PreparedPhoto prepared = AiPhotoPrep.INSTANCE.prepareFromFile(file);
                            main.post(() -> cb.accept(prepared));
                        } catch (Exception e) {
                            main.post(() -> toast("无法处理拍摄的照片，请重试"));
                        }
                    });
        }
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
        TextView explain = label("仅此功能请求精确位置，用于前台 Wi-Fi 扫描。热点标识加盐散列后存于本机，绝不上传原始 BSSID/SSID。", 12, SUB, false);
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
        content.addView(button("识别本机", "pin", WHITE, MINT, 13, () -> requestScan(-1)), lp(-1, 46));

        LinearLayout actionRow = row();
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
        TextView aiDiagBtn =
                button(
                        "AI 标定诊断",
                        "spark",
                        MINT,
                        PALE,
                        13,
                        () -> {
                            if (scanDialog != null) scanDialog.dismiss();
                            aiController.launchFingerprintCoach(this, aiHost);
                        });
        actionRow.addView(travel, flex());
        spacer(actionRow, 8);
        actionRow.addView(aiDiagBtn, flex());
        LinearLayout.LayoutParams prm = lp(-1, 44);
        prm.topMargin = dp(8);
        content.addView(actionRow, prm);

        TextView desc = label("漫游时每 35 秒尝试识别，离开实测页或退到后台即停止。AI 诊断仅发送匿名距离矩阵。", 12, SUB, false);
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
                .setTitle("上帝视角  ·  0.2.0")
                .setMessage(
                        "立体沙盘\n"
                            + "支持经典样板间与 AI 实景生活模拟。拖动旋转，双指平移或缩放，点按角色跟随。\n\n"
                            + "Wi-Fi 实测与离线运行\n"
                            + "不配置 API Key 时，画户型、3D 沙盘、信号记录、本地插值热图与房间指纹均可完全离线运行。\n\n"
                            + "AI 空间感知（GPT-6.3 Astra）\n"
                            + "可选配置 OpenAI API Key（默认仅内存保留，支持 Keystore 加密存储）。支持识图建户型、采样向导、墙体衰减与路由/Mesh 3D 预览、多轮空间管家与指纹诊断。\n\n"
                            + "隐私边界\n"
                            + "每次发送前必须经过内容确认（store=false）。系统严格过滤 BSSID、SSID、MAC 地址与地理坐标，仅发送相对 11×8 网格、匿名信道统计与 dBm 读数。")
                .setPositiveButton("知道了", null)
                .show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(AiRunServiceKt.EXTRA_SHOW_AI_TASK, false)) {
            intent.removeExtra(AiRunServiceKt.EXTRA_SHOW_AI_TASK);
            ai.restore(this);
        }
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
        photoExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        stage.gl.onResume();
        inForeground = true;
        ai.addListener(aiListener);
        boolean showTask =
                getIntent() != null
                        && getIntent().getBooleanExtra(AiRunServiceKt.EXTRA_SHOW_AI_TASK, false);
        if (showTask && getIntent() != null) {
            getIntent().removeExtra(AiRunServiceKt.EXTRA_SHOW_AI_TASK);
        }
        ai.onActivityResumed(this, showTask);
        syncAiUi();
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
        ai.removeListener(aiListener);
        ai.onActivityPaused();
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
        v.setPadding(dp(8), dp(8), dp(8), dp(8));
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
            int gap = (text.length() > 3 ? 10 : 8);
            v.setPadding(dp(gap), 0, dp(gap), 0);
            mark(v, icon, color, 17);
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
