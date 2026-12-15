package dev.wifidiorama;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import static dev.wifidiorama.FloorPlan.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;

/** Session-local editing. Only a confirmed save can change a survey's coordinates. */
final class PlanEditor {
    private static final int PAPER = 0xFFF4F7F5, TEXT = 0xFF142F30, TEAL = 0xFF087B65;
    private static final int MUTED = 0xFF536D6A, PALE = 0xFFE0EFEB, WHITE = Color.WHITE;
    private static final int ERASE = 5;
    private static final String[] TOOLS = {"", "沙发", "圆桌", "床", "绿植", "擦除"};
    private final Activity activity;
    private final Runnable afterSave;
    private final FloorPlan current;
    private FloorPlan draft;
    private final String initial;
    private final ArrayDeque<FloorPlan> undo = new ArrayDeque<>();
    private final TextView[] roomKeys = new TextView[4], tools = new TextView[TOOLS.length];
    private int brush, tool;
    private final Dialog window;
    private final Board board;
    private TextView undoButton, saveButton, changeName, count, example, guide;

    static void show(Activity a, FloorPlan current, Runnable afterSave) {
        new PlanEditor(a, current, afterSave).open();
    }

    private PlanEditor(Activity a, FloorPlan current, Runnable afterSave) {
        this.activity = a;
        this.current = current;
        this.afterSave = afterSave;
        draft = current.custom() ? current.copy() : FloorPlan.blank();
        initial = draft.encode();
        // Dialog routes both legacy back and predictive back through cancel().
        window =
                new Dialog(a, android.R.style.Theme_Material_Light_NoActionBar) {
                    @Override
                    public void cancel() {
                        PlanEditor.this.cancel();
                    }
                };
        board = new Board();
    }

    private int dp(float n) {
        return Math.round(n * activity.getResources().getDisplayMetrics().density);
    }

    private LinearLayout row(boolean vertical) {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER);
        return l;
    }

    private TextView label(String title, int size, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(title);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        return t;
    }

    private TextView action(String text, Runnable onClick) {
        TextView t = label(text, 14, TEAL, true);
        t.setPadding(dp(5), 0, dp(5), 0);
        t.setFocusable(true);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    private GradientDrawable surface(int color, int radius, int border) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(radius));
        g.setColor(color);
        if (border != 0) g.setStroke(dp(1.6f), border);
        return g;
    }

    private LinearLayout.LayoutParams equal(int height, boolean gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), 1);
        if (gap) p.leftMargin = dp(6);
        return p;
    }

    private void section(LinearLayout parent, String title, TextView accessory) {
        LinearLayout bar = row(false);
        TextView text = label(title, 15, TEXT, true);
        text.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(text, equal(46, false));
        if (accessory != null) bar.addView(accessory, WRAP_CONTENT, dp(46));
        parent.addView(bar, MATCH_PARENT, WRAP_CONTENT);
    }

    private void open() {
        LinearLayout root = row(true);
        root.setBackgroundColor(PAPER);
        LinearLayout header = row(false);
        header.setPadding(dp(10), 0, dp(10), 0);
        header.addView(action("取消", this::cancel), dp(60), dp(50));
        header.addView(label("画户型", 18, TEXT, true), equal(52, false));
        undoButton =
                action(
                        "撤销",
                        () -> {
                            if (!undo.isEmpty()) draft = undo.removeLast();
                            refresh();
                        });
        header.addView(undoButton, dp(60), dp(50));
        root.addView(header, MATCH_PARENT, WRAP_CONTENT);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = row(true);
        body.setPadding(dp(16), dp(6), dp(16), dp(16));
        LinearLayout area = row(true);
        area.setBackground(surface(WHITE, 22, 0));
        area.setPadding(dp(12), 0, dp(12), dp(11));
        LinearLayout bar = row(false);
        count = label("", 13, MUTED, true);
        count.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        bar.addView(count, equal(44, false));
        example =
                action(
                        "",
                        () -> {
                            FloorPlan previous = draft.copy();
                            if (draft.area() == 0) {
                                draft.fillExample();
                            } else {
                                for (int i = 0; i < SIZE; i++) draft.paint(i, -1);
                            }
                            tool = 0;
                            record(previous);
                        });
        bar.addView(example, WRAP_CONTENT, dp(44));
        area.addView(bar, MATCH_PARENT, WRAP_CONTENT);
        area.addView(board, MATCH_PARENT, WRAP_CONTENT);
        guide = label("", 13, MUTED, false);
        guide.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        guide.setPadding(dp(1), dp(12), dp(1), dp(2));
        area.addView(guide, MATCH_PARENT, WRAP_CONTENT);
        body.addView(area, MATCH_PARENT, WRAP_CONTENT);

        changeName = action("", this::rename);
        section(body, "划分房间", changeName);
        LinearLayout palette = row(false);
        for (int i = 0; i < 4; i++) {
            int id = i;
            roomKeys[i] =
                    action(
                            "",
                            () -> {
                                tool = 0;
                                brush = id;
                                refresh();
                            });
            roomKeys[i].setPadding(dp(2), 0, dp(2), 0);
            roomKeys[i].setSingleLine(true);
            roomKeys[i].setAutoSizeTextTypeUniformWithConfiguration(
                    10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
            palette.addView(roomKeys[i], equal(48, i != 0));
        }
        body.addView(palette, MATCH_PARENT, WRAP_CONTENT);
        section(body, "布置家具", null);
        LinearLayout furniture = row(false);
        for (int i = 1; i < TOOLS.length; i++) {
            int id = i;
            tools[i] =
                    action(
                            TOOLS[i],
                            () -> {
                                tool = id;
                                refresh();
                            });
            tools[i].setPadding(dp(2), 0, dp(2), 0);
            tools[i].setSingleLine(true);
            tools[i].setAutoSizeTextTypeUniformWithConfiguration(
                    10, 14, 1, TypedValue.COMPLEX_UNIT_SP);
            furniture.addView(tools[i], equal(48, i > 1));
        }
        body.addView(furniture, MATCH_PARENT, WRAP_CONTENT);
        TextView hint = label("网格表示房间的相对位置和大小，不代表实际距离。", 12, MUTED, false);
        hint.setPadding(0, dp(14), 0, 0);
        hint.setGravity(Gravity.START);
        body.addView(hint, MATCH_PARENT, WRAP_CONTENT);
        scroll.addView(body, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));

        LinearLayout footer = row(false);
        footer.setPadding(dp(16), dp(10), dp(16), dp(12));
        footer.setBackgroundColor(WHITE);
        if (current.custom()) {
            TextView reset = action("还原样板间", () -> confirm(FloorPlan.showroom()));
            reset.setBackground(surface(PALE, 15, 0));
            footer.addView(reset, dp(120), dp(50));
        }
        saveButton = action("保存户型", () -> confirm(draft));
        saveButton.setTextColor(WHITE);
        saveButton.setBackground(surface(TEAL, 15, 0));
        footer.addView(saveButton, equal(50, current.custom()));
        root.addView(footer, MATCH_PARENT, WRAP_CONTENT);
        window.setContentView(root);
        Window w = window.getWindow();
        if (w != null) configureInsets(w, root);
        refresh();
        window.show();
        if (w != null) w.setLayout(MATCH_PARENT, MATCH_PARENT);
        root.requestApplyInsets();
    }

    @SuppressWarnings("deprecation")
    private void configureInsets(Window w, View root) {
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = w.getInsetsController();
            int light =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(light, light);
        } else {
            w.getDecorView()
                    .setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        root.setOnApplyWindowInsetsListener(
                (v, insets) -> {
                    int left, top, right, bottom;
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets edges =
                                insets.getInsets(
                                        WindowInsets.Type.systemBars()
                                                | WindowInsets.Type.displayCutout());
                        left = edges.left;
                        top = edges.top;
                        right = edges.right;
                        bottom = edges.bottom;
                    } else {
                        left = insets.getSystemWindowInsetLeft();
                        top = insets.getSystemWindowInsetTop();
                        right = insets.getSystemWindowInsetRight();
                        bottom = insets.getSystemWindowInsetBottom();
                    }
                    int pad = Math.max(0, (v.getWidth() - left - right - dp(560)) / 2);
                    v.setPadding(left + pad, top, right + pad, bottom);
                    return insets;
                });
    }

    private void refresh() {
        int area = draft.area();
        boolean changed = !draft.encode().equals(initial);
        count.setText(activity.getString(R.string.tile_count, area));
        example.setText(area == 0 ? "填入示例" : "清空");
        changeName.setText(activity.getString(R.string.rename, draft.roomName(brush)));
        undoButton.setEnabled(!undo.isEmpty());
        undoButton.setAlpha(undo.isEmpty() ? .35f : 1f);
        saveButton.setEnabled(area > 0 && changed);
        saveButton.setAlpha(saveButton.isEnabled() ? 1 : .48f);
        if (tool == 0)
            guide.setText(activity.getString(R.string.drawing_tip, draft.roomName(brush)));
        else if (tool == ERASE) guide.setText("从家具起笔只擦家具，从空地起笔擦除整个格子。");
        else if (tool == SOFA || tool == BED)
            guide.setText(
                    activity.getString(R.string.placing_tip, tool == SOFA ? "2 × 1" : "2 × 2"));
        else guide.setText(activity.getString(R.string.placing_single, TOOLS[tool]));
        for (int i = 0; i < 4; i++) {
            boolean active = tool == 0 && brush == i;
            int ink = 0xFF000000 | INK[i];
            roomKeys[i].setText(draft.roomName(i));
            roomKeys[i].setContentDescription("涂" + draft.roomName(i));
            roomKeys[i].setSelected(active);
            roomKeys[i].setTextColor(ink);
            roomKeys[i].setBackground(surface(0xFF000000 | COLORS[i], 13, active ? ink : 0));
        }
        for (int i = 1; i < TOOLS.length; i++) {
            boolean active = tool == i;
            tools[i].setSelected(active);
            tools[i].setTextColor(active ? WHITE : TEXT);
            tools[i].setBackground(surface(active ? TEAL : WHITE, 13, 0));
        }
        board.invalidate();
    }

    private void record(FloorPlan before) {
        if (!before.encode().equals(draft.encode())) {
            if (undo.size() >= 64) undo.removeFirst();
            undo.addLast(before);
        }
        refresh();
    }

    private AlertDialog.Builder prompt(String title) {
        return new AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle(title)
                .setNegativeButton("取消", null);
    }

    private void cancel() {
        if (initial.equals(draft.encode())) window.dismiss();
        else prompt("放弃未保存的修改？").setPositiveButton("放弃", (d, which) -> window.dismiss()).show();
    }

    private void confirm(FloorPlan next) {
        String action = next.custom() ? "保存" : "还原";
        prompt(next.custom() ? "保存新户型？" : "还原为样板间？")
                .setMessage(action + "后将清空原户型的 Wi-Fi 实测点和房间指纹。")
                .setPositiveButton(
                        "确认" + action,
                        (d, which) -> {
                            next.save(activity);
                            window.dismiss();
                            afterSave.run();
                        })
                .show();
    }

    private void rename() {
        EditText input = new EditText(activity);
        input.setTextColor(TEXT);
        input.setSingleLine();
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8)});
        input.setText(draft.roomName(brush));
        input.selectAll();
        FrameLayout frame = new FrameLayout(activity);
        frame.setPadding(dp(20), dp(12), dp(20), 0);
        frame.addView(input, MATCH_PARENT, WRAP_CONTENT);
        AlertDialog prompt = prompt("房间名称").setView(frame).setPositiveButton("完成", null).create();
        prompt.setOnShowListener(
                d -> {
                    prompt.getButton(AlertDialog.BUTTON_POSITIVE)
                            .setOnClickListener(
                                    v -> {
                                        FloorPlan before = draft.copy();
                                        if (!draft.rename(
                                                brush, input.getText().toString().trim())) {
                                            input.setError("请输入 1～4 个字，不重名且不含竖线");
                                            return;
                                        }
                                        tool = 0;
                                        record(before);
                                        prompt.dismiss();
                                    });
                    input.setOnEditorActionListener(
                            (v, id, key) -> {
                                if (id != EditorInfo.IME_ACTION_DONE) return false;
                                prompt.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                                return true;
                            });
                    input.requestFocus();
                });
        prompt.show();
    }

    private final class Board extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private FloorPlan before;
        private int last = -1;
        private boolean itemsOnly;

        Board() {
            super(activity);
            setContentDescription("户型网格，11 列 8 行。选择房间后在网格上拖动涂色。");
            setClickable(true);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.round(width * (float) D / W));
        }

        @Override
        protected void onDraw(Canvas c) {
            float size = getWidth() / (float) W;
            c.save();
            c.scale(size, size);
            paint.setStyle(Paint.Style.FILL);
            for (int z = 0; z < D; z++) {
                for (int x = 0; x < W; x++) {
                    int id = draft.tile(x, z);
                    paint.setColor(id == -1 ? 0xFFF0F4F2 : 0xFF000000 | COLORS[id]);
                    c.drawRoundRect(
                            x + .025f, z + .025f, x + .975f, z + .975f, .085f, .085f, paint);
                    if (id >= 0) {
                        paint.setColor(0xFF000000 | INK[id]);
                        paint.setStrokeWidth(.045f);
                        if (draft.tile(x - 1, z) != id)
                            c.drawLine(x + .029f, z, x + .029f, z + 1, paint);
                        if (draft.tile(x + 1, z) != id)
                            c.drawLine(x + .971f, z, x + .971f, z + 1, paint);
                        if (draft.tile(x, z - 1) != id)
                            c.drawLine(x, z + .029f, x + 1, z + .029f, paint);
                        if (draft.tile(x, z + 1) != id)
                            c.drawLine(x, z + .971f, x + 1, z + .971f, paint);
                    }
                }
            }
            for (int i = 0; i < SIZE; i++) {
                int item = draft.item(i);
                if (item == 0) continue;
                c.save();
                c.translate(i % W + width(item) / 2f, i / W + depth(item) / 2f);
                if (item > TURNED) {
                    c.rotate(90f);
                    item -= TURNED;
                }
                drawItem(c, item);
                c.restore();
            }
            c.restore();
        }

        private void drawItem(Canvas c, int item) {
            if (item == SOFA) {
                paint.setColor(0xFF35776C);
                c.drawRoundRect(-.87f, -.37f, .87f, .35f, .11f, .11f, paint);
                paint.setColor(0xFF88C9BB);
                c.drawRoundRect(-.69f, -.17f, -.025f, .29f, .07f, .07f, paint);
                c.drawRoundRect(.025f, -.17f, .69f, .29f, .07f, .07f, paint);
            } else if (item == BED) {
                paint.setColor(0xFF57789A);
                c.drawRoundRect(-.81f, -.89f, .81f, .89f, .11f, .11f, paint);
                paint.setColor(0xFFD2E6F3);
                c.drawRoundRect(-.72f, -.25f, .72f, .77f, .06f, .06f, paint);
                paint.setColor(WHITE);
                c.drawRoundRect(-.68f, -.71f, -.06f, -.37f, .12f, .12f, paint);
                c.drawRoundRect(.06f, -.71f, .68f, -.37f, .12f, .12f, paint);
            } else if (item == TABLE) {
                paint.setColor(0xFF94623F);
                c.drawCircle(0, 0, .38f, paint);
                paint.setColor(0xFFE3B47E);
                c.drawCircle(0, 0, .307f, paint);
                paint.setColor(WHITE);
                c.drawCircle(.12f, 0, .08f, paint);
            } else {
                paint.setColor(0xFF9F714D);
                c.drawCircle(0, 0, .23f, paint);
                paint.setColor(0xFF448665);
                c.drawCircle(-.12f, -.1f, .21f, paint);
                c.drawCircle(.13f, -.1f, .19f, paint);
                paint.setColor(0xFF77AA52);
                c.drawCircle(.05f, .125f, .204f, paint);
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int event = e.getActionMasked();
            if (event == MotionEvent.ACTION_DOWN) {
                before = draft.copy();
                last = -1;
                getParent().requestDisallowInterceptTouchEvent(true);
                int cell = cell(e.getX(), e.getY());
                itemsOnly = cell >= 0 && draft.anchor(cell) >= 0;
                if (tool == 0 || tool == ERASE) trace(cell);
            } else if (event == MotionEvent.ACTION_MOVE
                    && before != null
                    && (tool == 0 || tool == ERASE)) {
                for (int i = 0; i < e.getHistorySize(); i++)
                    trace(cell(e.getHistoricalX(i), e.getHistoricalY(i)));
                trace(cell(e.getX(), e.getY()));
            } else if (event == MotionEvent.ACTION_UP && before != null) {
                int cell = cell(e.getX(), e.getY());
                if (tool == 0 || tool == ERASE) trace(cell);
                else if (cell >= 0 && !draft.place(cell, tool)) {
                    int at = draft.anchor(cell);
                    if (at == -1 || draft.item(at) != tool || tool == SOFA || tool == BED)
                        Toast.makeText(
                                        activity,
                                        draft.tile(cell % W, cell / W) == -1
                                                ? "请先涂出房间"
                                                : "同一房间内没有足够的空格",
                                        Toast.LENGTH_SHORT)
                                .show();
                }
                record(before);
                before = null;
                getParent().requestDisallowInterceptTouchEvent(false);
                performClick();
            } else if (event == MotionEvent.ACTION_CANCEL && before != null) {
                draft = before;
                before = null;
                getParent().requestDisallowInterceptTouchEvent(false);
                refresh();
            }
            return true;
        }

        private int cell(float x, float y) {
            if (x < 0 || y < 0 || x >= getWidth() || y >= getHeight()) return -1;
            return (int) (x * W / getWidth()) + W * (int) (y * D / getHeight());
        }

        // Join sparse touch samples so a quick swipe cannot leave holes in a row.
        private void trace(int to) {
            if (to == last) return;
            if (to == -1) {
                last = -1;
                return;
            }
            int from = last == -1 ? to : last;
            int dx = to % W - from % W, dz = to / W - from / W;
            int n = Math.max(1, Math.max(Math.abs(dx), Math.abs(dz)));
            for (int i = 1; i <= n; i++) {
                int cell =
                        from + Math.round(dx * i / (float) n) + W * Math.round(dz * i / (float) n);
                if (tool == ERASE) draft.erase(cell, itemsOnly);
                else draft.paint(cell, brush);
            }
            last = to;
            invalidate();
        }
    }
}
