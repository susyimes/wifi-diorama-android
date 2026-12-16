package dev.wifidiorama;

import android.content.Context;
import android.graphics.*;
import android.opengl.GLSurfaceView;
import android.view.*;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;

/** Synchronizes GL model, Android annotations and gesture picking from the same frame. */
public final class Stage extends FrameLayout {
    public static final String[] NAMES = {"小川", "小葵", "橘子"};
    public static final int[] COLORS = {0xFF316BD6, 0xFFC55077, 0xFFBF6A11};

    public interface CustomScenario {
        FloorPlan floorPlan();

        String actorName(int index);

        Motion.Pose poseAt(int index, float seconds);

        String captionAt(int activeActor, float seconds);

        boolean showHeatmap();
    }

    public static final class SpatialCallout {
        public final float x, z;
        public final String label;
        public final int color;

        public SpatialCallout(float x, float z, String label, int color) {
            this.x = x;
            this.z = z;
            this.label = label;
            this.color = color;
        }
    }

    final GLSurfaceView gl;
    final View labels;
    private final DioramaRenderer renderer = new DioramaRenderer();
    private final float unit;
    private final FloorPlan showroom = FloorPlan.showroom();
    public FloorPlan plan = showroom;
    public Readings data;
    public float seconds, selX = Float.NaN, selZ;
    public boolean real, trails = true, waves = true;
    public int active = -1, estimate = -1, room = -1;
    public float yaw, pitch, zoom, cx, cz;
    public Runnable changed;

    // LLM-driven spatial overlays & custom living diorama scenario
    public CustomScenario customScenario;
    public Bitmap aiHeatmap;
    public boolean showAiHeatmap;
    public float previewRouterX = Float.NaN, previewRouterZ = Float.NaN;
    public String previewRouterLabel = "";
    public float coachTargetX = Float.NaN, coachTargetZ = Float.NaN;
    public String coachTargetLabel = "";
    public final List<SpatialCallout> callouts = new ArrayList<>();

    private Camera cam;
    Motion.Pose[] poses;

    Stage(Context c) {
        super(c);
        unit = getResources().getDisplayMetrics().density;
        gl = new GLSurfaceView(c);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(
                (egl, display) -> {
                    for (int samples : new int[] {4, 2, 0}) {
                        int[] attrs = {
                            EGL10.EGL_RED_SIZE,
                            8,
                            EGL10.EGL_GREEN_SIZE,
                            8,
                            EGL10.EGL_BLUE_SIZE,
                            8,
                            EGL10.EGL_DEPTH_SIZE,
                            16,
                            EGL10.EGL_RENDERABLE_TYPE,
                            4,
                            EGL10.EGL_SURFACE_TYPE,
                            EGL10.EGL_WINDOW_BIT,
                            EGL10.EGL_SAMPLES,
                            samples,
                            EGL10.EGL_NONE
                        };
                        EGLConfig[] out = new EGLConfig[1];
                        int[] count = new int[1];
                        if (egl.eglChooseConfig(display, attrs, out, 1, count) && count[0] > 0)
                            return out[0];
                    }
                    throw new IllegalStateException("No RGB8 ES 2.0 window config");
                });
        gl.setPreserveEGLContextOnPause(true);
        gl.setRenderer(renderer);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        addView(gl, new LayoutParams(-1, -1));
        labels = new Overlay(c);
        addView(labels, new LayoutParams(-1, -1));
        reset();
    }

    public void switchMode(boolean live, FloorPlan p) {
        real = live;
        if (live) {
            plan = p;
        } else {
            plan = customScenario != null ? customScenario.floorPlan() : showroom;
        }
        room = active = -1;
        selX = Float.NaN;
        reset();
    }

    public void setCustomScenario(CustomScenario scenario) {
        customScenario = scenario;
        if (!real) {
            plan = scenario != null ? scenario.floorPlan() : showroom;
            active = -1;
            room = -1;
            drawScene();
        }
        if (changed != null) changed.run();
    }

    public String actorName(int index) {
        if (customScenario != null) {
            String n = customScenario.actorName(index);
            if (n != null && !n.isEmpty()) return n;
        }
        return NAMES[index];
    }

    public Motion.Pose actorPose(int index, float t) {
        if (customScenario != null) return customScenario.poseAt(index, t);
        return Motion.at(index, t);
    }

    public void reset() {
        yaw = real ? 0 : .45f;
        pitch = real ? 1.45f : .85f;
        zoom = 1;
        cx = 5.5f;
        cz = 4;
        active = -1;
        drawScene();
    }

    public void overhead() {
        yaw = 0;
        pitch = 1.5707963f;
        zoom = 1;
        cx = 5.5f;
        cz = 4;
        active = -1;
        drawScene();
    }

    public void follow(int id) {
        if (active == id) reset();
        else {
            room = -1;
            active = id;
            zoom = 1.7f;
            drawScene();
        }
        if (changed != null) changed.run();
    }

    public void focusRoom(int id) {
        if (!plan.hasRoom(id)) return;
        room = id;
        float[] p = plan.center(room);
        if (p != null) {
            cx = p[0];
            cz = p[1];
            zoom = Math.max(zoom, 1.25f);
            if (real) {
                selX = p[0];
                selZ = p[1];
            }
        }
        drawScene();
        if (changed != null) changed.run();
    }

    public void highlightPoint(float x, float z) {
        int r = plan.roomAt(x, z);
        if (r < 0) return;
        room = r;
        selX = x;
        selZ = z;
        cx = Math.max(0, Math.min(11, x));
        cz = Math.max(0, Math.min(8, z));
        zoom = Math.max(zoom, 1.35f);
        drawScene();
        if (changed != null) changed.run();
    }

    public void setCoachTarget(float x, float z, String label) {
        coachTargetX = x;
        coachTargetZ = z;
        coachTargetLabel = label == null ? "" : label;
        if (Float.isFinite(x) && Float.isFinite(z) && plan.roomAt(x, z) >= 0) {
            selX = x;
            selZ = z;
            room = plan.roomAt(x, z);
            cx = Math.max(0, Math.min(11, x));
            cz = Math.max(0, Math.min(8, z));
        }
        drawScene();
        if (changed != null) changed.run();
    }

    public void setRouterPreview(float x, float z, String label, Bitmap predictedHeatmap) {
        previewRouterX = x;
        previewRouterZ = z;
        previewRouterLabel = label == null ? "" : label;
        if (predictedHeatmap != null) {
            aiHeatmap = predictedHeatmap;
            showAiHeatmap = true;
        }
        drawScene();
        if (changed != null) changed.run();
    }

    public void setCallouts(List<SpatialCallout> list) {
        callouts.clear();
        if (list != null) callouts.addAll(list);
        drawScene();
        if (changed != null) changed.run();
    }

    public void clearAiOverlays() {
        previewRouterX = Float.NaN;
        previewRouterZ = Float.NaN;
        previewRouterLabel = "";
        coachTargetX = Float.NaN;
        coachTargetZ = Float.NaN;
        coachTargetLabel = "";
        callouts.clear();
        showAiHeatmap = false;
        aiHeatmap = null;
        drawScene();
        if (changed != null) changed.run();
    }

    public void drawScene() {
        if (getWidth() < 1 || getHeight() < 1) return;
        poses =
                real
                        ? null
                        : new Motion.Pose[] {
                            actorPose(0, seconds), actorPose(1, seconds), actorPose(2, seconds)
                        };
        float x = cx, z = cz;
        if (active != -1 && !real && poses != null) {
            x = poses[active].x;
            z = poses[active].z;
        }
        cam = new Camera(getWidth(), getHeight(), yaw, pitch, zoom, x, z);
        renderer.next = new DioramaRenderer.Frame(cam, plan, poses);
        gl.requestRender();
        labels.invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        drawScene();
    }

    private final class Overlay extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Path path = new Path();
        final float[] anchorsX = new float[3], anchorsY = new float[3];
        final GestureDetector drag;
        final Matrix transform = new Matrix();
        boolean multi;
        float prevX, prevY, prevDist;

        Overlay(Context c) {
            super(c);
            setContentDescription("拖动旋转，双指缩放或平移，双击复位");
            drag =
                    new GestureDetector(
                            c,
                            new GestureDetector.SimpleOnGestureListener() {
                                public boolean onDown(MotionEvent e) {
                                    return true;
                                }

                                public boolean onDoubleTap(MotionEvent e) {
                                    reset();
                                    changed.run();
                                    return true;
                                }

                                public boolean onSingleTapConfirmed(MotionEvent e) {
                                    if (cam == null) return false;

                                    if (!real && poses != null) {
                                        for (int i = 0; i < 3; i++) {
                                            Motion.Pose q = poses[i];
                                            float sx = cam.px(q.x, q.z),
                                                    sy = cam.py(q.x, i == 2 ? .4f : .9f, q.z);
                                            if (Math.abs(e.getX() - sx) < 20 * unit
                                                    && e.getY() > sy - 46 * unit
                                                    && e.getY() < sy + 24 * unit) {
                                                follow(i);
                                                return true;
                                            }
                                        }
                                    }
                                    float[] pos = cam.ground(e.getX(), e.getY());
                                    int r = plan.roomAt(pos[0], pos[1]);
                                    if (active != -1) {
                                        reset();
                                    }
                                    room = r;
                                    selX = r == -1 ? Float.NaN : pos[0];
                                    selZ = pos[1];
                                    drawScene();
                                    changed.run();
                                    return true;
                                }

                                @Override
                                public boolean onScroll(
                                        MotionEvent down, MotionEvent e, float dx, float dy) {
                                    if (multi) return true;
                                    yaw += dx / (unit * 124);
                                    pitch =
                                            Math.max(
                                                    .39f,
                                                    Math.min(
                                                            1.5707963f, pitch + dy / (unit * 155)));
                                    drawScene();
                                    return true;
                                }
                            });
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) multi = false;
            if (e.getPointerCount() >= 2 && cam != null) {
                float x = (e.getX(0) + e.getX(1)) / 2, y = (e.getY(0) + e.getY(1)) / 2;
                float dist = (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                if (multi && prevDist > 0 && e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float[] before = cam.ground(prevX, prevY), after = cam.ground(x, y);
                    cx = Math.max(0, Math.min(11, cx + before[0] - after[0]));
                    cz = Math.max(0, Math.min(8, cz + before[1] - after[1]));
                    zoom = Math.max(.65f, Math.min(4, zoom * dist / prevDist));
                    drawScene();
                }
                multi = true;
                prevX = x;
                prevY = y;
                prevDist = dist;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP && !multi) performClick();
            drag.onTouchEvent(e);
            return true;
        }

        private void tag(Canvas c, String name, float x, float y, int bg, boolean pin) {
            p.setTextSize(unit * 11);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setStyle(Paint.Style.FILL);
            float r = p.measureText(name) / 2 + unit * 8;
            float l = y - unit * (pin ? 15 : 0);
            p.setColor(0x190D3228);
            c.drawRoundRect(x - r, l - 9 * unit, x + r, l + 12 * unit, 10 * unit, 10 * unit, p);
            p.setColor(bg);
            c.drawRoundRect(x - r, l - 10 * unit, x + r, l + 10 * unit, 10 * unit, 10 * unit, p);
            if (pin) {
                path.reset();
                path.moveTo(x - 4 * unit, l + 9 * unit);
                path.lineTo(x, l + 14 * unit);
                path.lineTo(x + 4 * unit, l + 9 * unit);
                c.drawPath(path, p);
            }
            p.setColor(Color.WHITE);
            c.drawText(name, x, l - (p.ascent() + p.descent()) * .5f, p);
        }

        private void drawBitmapOverlay(Canvas c, Bitmap bmp) {
            if (bmp == null) return;
            float[] src = {0, 0, 110, 0, 0, 80},
                    dest =
                            {
                                cam.px(0, 0),
                                cam.py(0, 0, 0),
                                cam.px(11, 0),
                                cam.py(11, 0, 0),
                                cam.px(0, 8),
                                cam.py(0, 0, 8)
                            };
            transform.setPolyToPoly(src, 0, dest, 0, 3);
            p.setColor(Color.WHITE);
            p.setAlpha(255);
            c.drawBitmap(bmp, transform, p);
        }

        private void drawWaveRings(Canvas c, float wx, float wz, float h, int rgb, float phase) {
            float x = cam.px(wx, wz), y = cam.py(wx, h, wz);
            p.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 3; i++) {
                float u = (phase + i / 3f) % 1f, r = (.09f + 2.25f * u) * cam.scale;
                p.setColor(rgb);
                p.setAlpha((int) (140 * (1 - u)));
                p.setStrokeWidth(1.4f * unit);
                c.drawOval(x - r, y - r * cam.sp, x + r, y + r * cam.sp, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(rgb);
            p.setAlpha(255);
            c.drawCircle(x, y, 3.5f * unit, p);
        }

        private void drawAiMarkers(Canvas c) {
            if (Float.isFinite(coachTargetX) && Float.isFinite(coachTargetZ)) {
                float x = cam.px(coachTargetX, coachTargetZ),
                        y = cam.py(coachTargetX, .06f, coachTargetZ);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.4f * unit);
                p.setColor(0xFFD97706);
                c.drawCircle(x, y, 13 * unit, p);
                p.setStrokeWidth(1.5f * unit);
                c.drawCircle(x, y, 7 * unit, p);
                tag(
                        c,
                        coachTargetLabel.isEmpty() ? "建议采样点" : coachTargetLabel,
                        x,
                        y - 14 * unit,
                        0xFFD97706,
                        true);
            }
            if (Float.isFinite(previewRouterX) && Float.isFinite(previewRouterZ)) {
                drawWaveRings(c, previewRouterX, previewRouterZ, .35f, 0xFF4F46E5, .25f);
                float x = cam.px(previewRouterX, previewRouterZ),
                        y = cam.py(previewRouterX, .45f, previewRouterZ);
                tag(
                        c,
                        previewRouterLabel.isEmpty() ? "建议路由位" : previewRouterLabel,
                        x,
                        y - 12 * unit,
                        0xFF4F46E5,
                        true);
            }
            for (SpatialCallout co : callouts) {
                float x = cam.px(co.x, co.z), y = cam.py(co.x, .24f, co.z);
                tag(c, co.label, x, y, co.color, true);
            }
        }

        private void samples(Canvas c) {
            Bitmap activeMap = showAiHeatmap && aiHeatmap != null ? aiHeatmap : data.texture;
            drawBitmapOverlay(c, activeMap);
            if (plan.hasRouter()) {
                drawWaveRings(
                        c,
                        plan.routerX(),
                        plan.routerZ(),
                        plan.custom() ? .24f : .73f,
                        0xFF008567,
                        .2f);
            }
            for (int i = 0; i < 4; i++) {
                float[] q = plan.center(i);
                if (q != null && i != room) {
                    float x = cam.px(q[0], q[1]), y = cam.py(q[0], 0, q[1]);
                    tag(c, plan.roomName(i), x, y, 0xB6294544, false);
                }
            }
            p.setStyle(Paint.Style.FILL);
            List<Readings.Point> list = data.points;
            for (Readings.Point q : list) {
                float x = cam.px(q.x, q.z), y = cam.py(q.x, 0, q.z);
                p.setColor(Color.WHITE);
                c.drawCircle(x, y, 6 * unit, p);
                p.setColor(Readings.hue(q.rssi));
                c.drawCircle(x, y, 4.5f * unit, p);
            }
            if (!Float.isNaN(selX)) {
                float x = cam.px(selX, selZ), y = cam.py(selX, 0, selZ);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3 * unit);
                p.setColor(Color.WHITE);
                c.drawCircle(x, y, 10 * unit, p);
                p.setColor(0xFF006F64);
                p.setStrokeWidth(1.7f * unit);
                c.drawCircle(x, y, 10 * unit, p);
                tag(c, plan.roomName(room), x, y - 10 * unit, 0xFF006F64, true);
            }
            if (estimate >= 0) {
                float[] q = plan.center(estimate);
                if (q != null)
                    tag(
                            c,
                            "本机估计 · " + plan.roomName(estimate),
                            cam.px(q[0], q[1]),
                            cam.py(q[0], 0, q[1]) + 30 * unit,
                            0xFF3456BC,
                            false);
            }
            drawAiMarkers(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (cam == null) return;
            if (real) {
                samples(c);
                return;
            }
            if (customScenario != null && customScenario.showHeatmap() && data != null) {
                Bitmap activeMap = showAiHeatmap && aiHeatmap != null ? aiHeatmap : data.texture;
                drawBitmapOverlay(c, activeMap);
            }
            if (waves && plan.hasRouter()) {
                drawWaveRings(
                        c,
                        plan.routerX(),
                        plan.routerZ(),
                        plan.custom() ? .24f : .73f,
                        0xFF008567,
                        seconds / 4f);
            }
            if (trails) {
                p.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 3; i++) {
                    p.setColor(COLORS[i]);
                    for (int j = 1; j <= 20; j++) {
                        Motion.Pose q = actorPose(i, seconds - j * .22f);
                        if (!q.moving) continue;
                        p.setAlpha(230 - 10 * j);
                        c.drawCircle(
                                cam.px(q.x, q.z),
                                cam.py(q.x, .035f, q.z),
                                unit * (2.05f - j * .05f),
                                p);
                    }
                }
            }
            if (room != -1) {
                float[] q = plan.center(room);
                if (q != null) {
                    tag(
                            c,
                            plan.roomName(room),
                            cam.px(q[0], q[1]),
                            cam.py(q[0], .32f, q[1]),
                            0xDA173435,
                            false);
                }
            }
            if (poses != null) {
                for (int i = 0; i < 3; i++) {
                    Motion.Pose q = poses[i];
                    float x = cam.px(q.x, q.z), y = cam.py(q.x, i == 2 ? .7f : 1.72f, q.z);
                    if (i != active && active != -1) continue;
                    float yy = y;
                    if (active == -1) {
                        for (int pass = 0; pass < i; pass++)
                            for (int k = 0; k < i; k++)
                                if (Math.abs(anchorsX[k] - x) < 41 * unit
                                        && Math.abs(anchorsY[k] - yy) < 24 * unit)
                                    yy = anchorsY[k] - 25 * unit;
                    }
                    anchorsX[i] = x;
                    anchorsY[i] = yy;
                    if (yy < y) {
                        p.setColor(COLORS[i]);
                        p.setStrokeWidth(1.1f * unit);
                        c.drawLine(x, yy - unit, x, y, p);
                    }
                    tag(c, actorName(i), x, yy, COLORS[i], true);
                }
            }
            if (customScenario != null) drawAiMarkers(c);
        }
    }
}
