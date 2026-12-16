package dev.wifidiorama;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Small, resolution-independent outline icons. */
public final class Glyph extends Drawable {
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final String kind;

    public Glyph(String kind, int color) {
        this.kind = kind;
        p.setColor(color);
    }

    @Override
    public void draw(Canvas c) {
        Rect r = getBounds();
        c.save();
        c.translate(r.left, r.top);
        c.scale(r.width() / 24f, r.height() / 24f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.85f);
        switch (kind) {
            case "wifi" -> {
                for (int i = 0; i < 3; i++) {
                    float a = 5 + 4 * i;
                    c.drawArc(12 - a, 18 - a, 12 + a, 18 + a, 224, 92, false, p);
                }
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 18, 1.5f, p);
            }
            case "box" -> {
                path(c, 12, 2, 21, 7, 21, 17, 12, 22, 3, 17, 3, 7, 12, 2);
                path(c, 3, 7, 12, 12, 21, 7);
                path(c, 12, 12, 12, 22);
                path(c, 8, 5, 16, 9);
            }
            case "plane" -> {
                c.drawRoundRect(3, 3, 21, 21, 2, 2, p);
                path(c, 3, 13, 11, 13, 11, 21);
                path(c, 15, 3, 15, 9, 21, 9);
            }
            case "center" -> {
                c.drawCircle(12, 12, 7.3f, p);
                c.drawCircle(12, 12, 2, p);
                for (int i = 0; i < 4; i++) {
                    c.drawLine(12, 1.8f, 12, 5, p);
                    c.rotate(90, 12, 12);
                }
            }
            case "info" -> {
                c.drawCircle(12, 12, 9, p);
                path(c, 11, 11, 12, 11, 12, 16);
                c.drawLine(12, 7.7f, 12, 7.8f, p);
            }
            case "pause" -> {
                p.setStrokeWidth(3.3f);
                path(c, 9, 6, 9, 18);
                path(c, 15, 6, 15, 18);
            }
            case "play" -> {
                p.setStyle(Paint.Style.FILL);
                path(c, 7, 4, 19, 12, 7, 20, 7, 4);
            }
            case "trail" -> {
                c.drawCircle(5, 18, 2.4f, p);
                c.drawCircle(19, 6, 2.4f, p);
                Path q = new Path();
                q.moveTo(7.5f, 18);
                q.lineTo(16, 18);
                q.cubicTo(21, 18, 21, 12, 16, 12);
                q.lineTo(8, 12);
                q.cubicTo(3, 12, 3, 6, 8, 6);
                q.lineTo(16.5f, 6);
                c.drawPath(q, p);
            }
            case "edit" -> {
                path(c, 3, 21, 4, 16, 17, 3, 21, 7, 8, 20, 3, 21);
                path(c, 14, 6, 18, 10);
            }
            case "pin" -> {
                c.drawCircle(12, 10, 2.7f, p);
                Path q = new Path();
                q.moveTo(12, 22);
                q.cubicTo(9, 18, 4, 14, 4, 10);
                q.cubicTo(4, -.5f, 20, -.5f, 20, 10);
                q.cubicTo(20, 14, 15, 18, 12, 22);
                c.drawPath(q, p);
            }
            case "undo" -> {
                path(c, 9, 4, 4, 9, 9, 14);
                c.drawArc(9, 9, 20, 20, -90, 180, false, p);
                path(c, 4, 9, 14.5f, 9);
                path(c, 6, 20, 14.5f, 20);
            }
            case "cat" -> {
                Path q = new Path();
                q.moveTo(3, 13);
                q.lineTo(3, 4);
                q.lineTo(8, 7);
                q.quadTo(12, 6, 16, 7);
                q.lineTo(21, 4);
                q.lineTo(21, 13);
                q.cubicTo(21, 23, 3, 23, 3, 13);
                c.drawPath(q, p);
                c.drawPoint(8, 13, p);
                c.drawPoint(16, 13, p);
                c.drawPoint(12, 16, p);
            }
            case "person" -> {
                c.drawCircle(12, 7.7f, 4.1f, p);
                c.drawArc(4, 14, 20, 26, 180, 180, false, p);
            }
            case "expand" -> {
                for (int i = 0; i < 4; i++) {
                    path(c, 4, 9, 4, 4, 9, 4);
                    c.rotate(90, 12, 12);
                }
            }
            case "dot" -> {
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 6, p);
            }
            case "spark" -> {
                Path q = new Path();
                q.moveTo(12, 2.5f);
                q.quadTo(12.8f, 11.2f, 21.5f, 12);
                q.quadTo(12.8f, 12.8f, 12, 21.5f);
                q.quadTo(11.2f, 12.8f, 2.5f, 12);
                q.quadTo(11.2f, 11.2f, 12, 2.5f);
                c.drawPath(q, p);
            }
            case "key" -> {
                c.drawCircle(8, 12, 4.2f, p);
                path(c, 12.2f, 12, 21, 12, 21, 15.5f);
                path(c, 17.5f, 12, 17.5f, 15);
            }
            case "chat" -> {
                c.drawRoundRect(3, 4, 21, 17, 3.5f, 3.5f, p);
                path(c, 7, 17, 6, 21, 11, 17);
                path(c, 7.5f, 9.5f, 16.5f, 9.5f);
                path(c, 7.5f, 13, 13.5f, 13);
            }
            case "router" -> {
                c.drawRoundRect(3, 13, 21, 20, 2.5f, 2.5f, p);
                path(c, 7, 13, 5, 5);
                path(c, 17, 13, 19, 5);
                c.drawArc(8.5f, 5, 15.5f, 12, 220, 100, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8, 16.5f, 1.1f, p);
                c.drawCircle(12, 16.5f, 1.1f, p);
            }
            case "camera" -> {
                c.drawRoundRect(3, 7, 21, 19, 2.5f, 2.5f, p);
                path(c, 8, 7, 9.5f, 4.5f, 14.5f, 4.5f, 16, 7);
                c.drawCircle(12, 13, 3.2f, p);
            }
        }
        c.restore();
    }

    private void path(Canvas c, float... xy) {
        Path q = new Path();
        q.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) q.lineTo(xy[i], xy[i + 1]);
        c.drawPath(q, p);
    }

    public void setAlpha(int alpha) {
        p.setAlpha(alpha);
    }

    public void setColorFilter(ColorFilter cf) {
        p.setColorFilter(cf);
    }

    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
