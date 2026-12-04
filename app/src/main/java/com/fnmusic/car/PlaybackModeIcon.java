package com.fnmusic.car;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

final class PlaybackModeIcon extends Drawable {
    private final PlaybackMode mode;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;

    PlaybackModeIcon(PlaybackMode mode, int size, int color) {
        this.mode = mode;
        this.size = size;
        ink.setColor(color);
        ink.setStrokeWidth(2.0f);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setTextSize(9);
        ink.setTextAlign(Paint.Align.CENTER);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        if (mode == PlaybackMode.SHUFFLE) {
            line(canvas, 3, 6, 7, 6);
            line(canvas, 7, 6, 16, 18);
            line(canvas, 16, 18, 21, 18);
            arrow(canvas, 21, 18, 1);
            line(canvas, 3, 18, 7, 18);
            line(canvas, 7, 18, 10, 14);
            line(canvas, 13, 10, 16, 6);
            line(canvas, 16, 6, 21, 6);
            arrow(canvas, 21, 6, 1);
        } else if (mode == PlaybackMode.REPEAT_ONE) {
            line(canvas, 4, 10, 4, 6);
            line(canvas, 4, 6, 20, 6);
            arrow(canvas, 20, 6, 1);
            line(canvas, 20, 14, 20, 18);
            line(canvas, 20, 18, 4, 18);
            arrow(canvas, 4, 18, -1);
            canvas.drawText("1", 12, 15, ink);
        } else {
            line(canvas, 4, 6, 13, 6);
            line(canvas, 4, 12, 13, 12);
            line(canvas, 4, 18, 20, 18);
            arrow(canvas, 20, 18, 1);
        }
        canvas.restore();
    }

    private void arrow(Canvas canvas, float x, float y, int direction) {
        line(canvas, x - direction * 3, y - 3, x, y);
        line(canvas, x - direction * 3, y + 3, x, y);
    }

    private void line(Canvas canvas, float x, float y, float endX, float endY) {
        canvas.drawLine(x, y, endX, endY, ink);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { ink.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { ink.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
