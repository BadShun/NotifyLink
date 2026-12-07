package com.badshun.notifylink;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class LineIcon extends View {
    enum Mark { HOME, APPS, LOG, GEAR, BACK, NEXT, LINK, MONITOR, WIFI, CHECK, ALERT, PLUS, LOCK, SEARCH, BATTERY }
    private final Mark mark;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();

    LineIcon(Context context, Mark mark, int color) {
        super(context);
        this.mark = mark;
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(1.55f);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        float side = Math.min(getWidth(), getHeight());
        canvas.save();
        canvas.translate((getWidth() - side) / 2, (getHeight() - side) / 2);
        canvas.scale(side / 24, side / 24);
        switch (mark) {
            case HOME -> {
                path(canvas, 3,11, 12,3.5f, 21,11, 20,20, 15,20, 15,14, 9,14, 9,20, 4,20, 3,11);
            }
            case APPS -> {
                for (int x = 3; x <= 13; x += 10) {
                    for (int y = 3; y <= 13; y += 10) rect(canvas, x, y, x + 8, y + 8, 2);
                }
            }
            case LOG -> {
                rect(canvas, 5, 3, 19, 21, 2);
                path(canvas, 8,8, 16,8);
                path(canvas, 8,12, 16,12);
                path(canvas, 8,16, 14,16);
            }
            case GEAR -> {
                canvas.drawCircle(12, 12, 7, ink);
                canvas.drawCircle(12, 12, 2.6f, ink);
                for (int i = 0; i < 8; i++) {
                    canvas.save();
                    canvas.rotate(i * 45, 12, 12);
                    path(canvas, 12,2.5f, 12,5);
                    canvas.restore();
                }
            }
            case BACK -> {
                path(canvas, 13,5, 6,12, 13,19);
                path(canvas, 6,12, 21,12);
            }
            case NEXT -> path(canvas, 9, 5, 16, 12, 9, 19);
            case LINK -> {
                rect(canvas, 2, 4, 17, 15, 2);
                path(canvas, 9,15, 9,19);
                path(canvas, 6,19, 12,19);
                ink.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(13, 9, 22, 22, 2, 2, ink);
                ink.setStyle(Paint.Style.STROKE);
                int color = ink.getColor();
                ink.setColor((color & 0x00FFFFFF) < 0x00808080 ? 0xFFE5EBF3 : 0xFF273543);
                path(canvas, 16,19, 19,19);
                ink.setColor(color);
            }
            case MONITOR -> {
                rect(canvas, 3, 4, 21, 16, 2);
                path(canvas, 12,16, 12,20);
                path(canvas, 8,20, 16,20);
            }
            case WIFI -> {
                canvas.drawArc(1, 5, 23, 24, 222, 96, false, ink);
                canvas.drawArc(5, 9, 19, 23, 221, 98, false, ink);
                canvas.drawArc(9, 13, 15, 19, 222, 96, false, ink);
                canvas.drawPoint(12, 19, ink);
            }
            case CHECK -> path(canvas, 5,12, 10,17, 19,7);
            case ALERT -> {
                canvas.drawCircle(12, 12, 9, ink);
                path(canvas, 12,7, 12,13);
                canvas.drawPoint(12, 16, ink);
            }
            case PLUS -> {
                path(canvas, 12,5, 12,19);
                path(canvas, 5,12, 19,12);
            }
            case LOCK -> {
                rect(canvas, 5, 10, 19, 21, 2);
                canvas.drawArc(8, 3, 16, 12, 180, 180, false, ink);
                path(canvas, 8,7.5f, 8,10);
                path(canvas, 16,7.5f, 16,10);
                canvas.drawPoint(12, 15, ink);
            }
            case SEARCH -> {
                canvas.drawCircle(10, 10, 5.5f, ink);
                path(canvas, 14.5f,14.5f, 20,20);
            }
            case BATTERY -> {
                rect(canvas, 3, 6, 19, 18, 2);
                path(canvas, 22, 10, 22, 14);
                path(canvas, 12, 8.5f, 9, 12, 13, 12, 10, 15.5f);
            }
        }
        canvas.restore();
    }

    private void rect(Canvas canvas, float l, float t, float r, float b, float radius) {
        canvas.drawRoundRect(l, t, r, b, radius, radius, ink);
    }

    private void path(Canvas canvas, float... points) {
        line.rewind();
        line.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) line.lineTo(points[i], points[i + 1]);
        canvas.drawPath(line, ink);
    }
}
