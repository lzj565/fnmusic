package com.fnmusic.car;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

final class CabinIcon extends Drawable {
    enum Kind {
        SEARCH, SETTINGS, PALETTE, SUN, MOON, LIBRARY, ARTIST, ALBUM, PLAYLIST,
        HEART, HEART_FILLED, RECENT, QUEUE, PREVIOUS, NEXT, PLAY, PAUSE,
        DETAILS, VOLUME, CLOUD, FOLDER, MENU, HOME, DOWN, MORE_VERT, BACK, WAVEFORM
    }

    private final Kind kind;
    private final int size;
    private final int badgeColor;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF arc = new RectF();

    CabinIcon(Kind kind, int size, int color) {
        this(kind, size, color, 0);
    }

    CabinIcon(Kind kind, int size, int color, int badgeColor) {
        this.kind = kind;
        this.size = size;
        this.badgeColor = badgeColor;
        paint.setColor(color);
        paint.setStrokeWidth(kind == Kind.HEART ? 2.0f : 1.95f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        switch (kind) {
            case HEART:
            case HEART_FILLED:
                RectF leftLobe = new RectF(3.6f, 4.2f, 12.0f, 12.6f);
                RectF rightLobe = new RectF(12.0f, 4.2f, 20.4f, 12.6f);
                path.arcTo(leftLobe, 142f, 218f);
                path.arcTo(rightLobe, 180f, 218f);
                path.lineTo(12.0f, 20.2f);
                path.close();
                break;
            case PLAY:
            case NEXT:
                path.moveTo(kind == Kind.PLAY ? 6.5f : 4f, 3.5f);
                path.lineTo(kind == Kind.PLAY ? 20.5f : 16.5f, 12f);
                path.lineTo(kind == Kind.PLAY ? 6.5f : 4f, 20.5f);
                path.close();
                break;
            case MOON:
                arc.set(3.8f, 3.8f, 20.2f, 20.2f);
                path.arcTo(arc, -85f, -225f, true);
                path.quadTo(9.0f, 13.0f, 12.7f, 3.85f);
                path.close();
                break;
            case PREVIOUS:
                path.moveTo(20f, 3.5f);
                path.lineTo(7.5f, 12f);
                path.lineTo(20f, 20.5f);
                path.close();
                break;
            default:
                break;
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        paint.setStyle(kind == Kind.PLAY || kind == Kind.PAUSE || kind == Kind.PREVIOUS
                || kind == Kind.NEXT || kind == Kind.HEART_FILLED || kind == Kind.MORE_VERT
                ? Paint.Style.FILL : Paint.Style.STROKE);
        switch (kind) {
            case HOME:
                path.reset();
                path.moveTo(3, 10); path.lineTo(12, 3); path.lineTo(21, 10);
                path.lineTo(21, 21); path.lineTo(15, 21); path.lineTo(15, 15);
                path.lineTo(9, 15); path.lineTo(9, 21); path.lineTo(3, 21);
                path.close(); canvas.drawPath(path, paint);
                break;
            case MENU:
                for (int y = 6; y <= 18; y += 6) line(canvas, 3, y, 21, y);
                break;
            case VOLUME:
                path.reset();
                path.moveTo(3, 9); path.lineTo(7, 9); path.lineTo(12, 5);
                path.lineTo(12, 19); path.lineTo(7, 15); path.lineTo(3, 15); path.close();
                canvas.drawPath(path, paint);
                arc.set(6, 7, 17, 17);
                canvas.drawArc(arc, -40, 80, false, paint);
                arc.set(1, 3, 21, 21);
                canvas.drawArc(arc, -40, 80, false, paint);
                break;
            case CLOUD:
                path.reset();
                path.moveTo(6, 18); path.cubicTo(0, 18, 1, 9, 6, 10);
                path.cubicTo(7, 2, 17, 3, 18, 10);
                path.cubicTo(23, 10, 23, 18, 18, 18);
                path.close(); canvas.drawPath(path, paint);
                break;
            case FOLDER:
                path.reset(); path.moveTo(3, 5); path.lineTo(10, 5); path.lineTo(12, 8);
                path.lineTo(21, 8); path.lineTo(21, 19); path.lineTo(3, 19);
                path.close(); canvas.drawPath(path, paint);
                break;
            case SEARCH:
                canvas.drawCircle(10.5f, 10.5f, 5.5f, paint);
                line(canvas, 14.8f, 14.8f, 19.5f, 19.5f);
                break;
            case SETTINGS:
                canvas.drawCircle(12, 12, 6.2f, paint);
                canvas.drawCircle(12, 12, 2.3f, paint);
                for (int i = 0; i < 8; i++) {
                    canvas.save();
                    canvas.rotate(i * 45, 12, 12);
                    line(canvas, 12, 3, 12, 5.5f);
                    canvas.restore();
                }
                break;
            case PALETTE:
                canvas.drawCircle(12, 12, 8.2f, paint);
                canvas.drawCircle(9.5f, 15f, 1.7f, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(9f, 9.5f, 1.35f, paint);
                canvas.drawCircle(14.5f, 9f, 1.35f, paint);
                canvas.drawCircle(15.5f, 14f, 1.35f, paint);
                break;
            case SUN:
                canvas.drawCircle(12, 12, 4.2f, paint);
                for (int i = 0; i < 8; i++) {
                    canvas.save();
                    canvas.rotate(i * 45, 12, 12);
                    line(canvas, 12, 3.2f, 12, 5.4f);
                    canvas.restore();
                }
                break;
            case MOON:
                canvas.drawPath(path, paint);
                break;
            case LIBRARY:
                line(canvas, 5, 6, 19, 6);
                line(canvas, 5, 12, 19, 12);
                line(canvas, 5, 18, 19, 18);
                break;
            case ARTIST:
                canvas.drawCircle(12, 7.5f, 3.5f, paint);
                arc.set(4.5f, 14, 19.5f, 23.5f);
                canvas.drawArc(arc, 180, 180, false, paint);
                break;
            case ALBUM:
                canvas.drawCircle(12, 12, 8, paint);
                canvas.drawCircle(12, 12, 2.5f, paint);
                break;
            case PLAYLIST:
            case QUEUE:
                line(canvas, 3.5f, 6f, 19.5f, 6f);
                line(canvas, 3.5f, 12f, 19.5f, 12f);
                line(canvas, 3.5f, 18f, 13f, 18f);
                line(canvas, 16f, 15.5f, 20.5f, 18f);
                line(canvas, 20.5f, 18f, 16f, 20.5f);
                break;
            case RECENT:
                canvas.drawCircle(12, 12, 8, paint);
                line(canvas, 12, 7.5f, 12, 12);
                line(canvas, 12, 12, 15, 14);
                break;
            case HEART:
            case HEART_FILLED:
            case PLAY:
                canvas.drawPath(path, paint);
                break;
            case PREVIOUS:
            case NEXT:
                canvas.drawPath(path, paint);
                float bar = kind == Kind.PREVIOUS ? 3.5f : 18.0f;
                canvas.drawRect(bar, 4.0f, bar + 2.5f, 20.0f, paint);
                break;
            case PAUSE:
                canvas.drawRect(6.0f, 4.0f, 10.0f, 20.0f, paint);
                canvas.drawRect(14.0f, 4.0f, 18.0f, 20.0f, paint);
                break;
            case DETAILS:
                canvas.drawCircle(12, 12, 8, paint);
                line(canvas, 12, 11, 12, 16);
                line(canvas, 12, 8, 12, 8.1f);
                break;
            case DOWN:
                line(canvas, 6, 9, 12, 15);
                line(canvas, 12, 15, 18, 9);
                break;
            case MORE_VERT:
                canvas.drawCircle(12, 6.0f, 1.5f, paint);
                canvas.drawCircle(12, 12f, 1.5f, paint);
                canvas.drawCircle(12, 18.0f, 1.5f, paint);
                break;
            case BACK:
                line(canvas, 15, 6, 9, 12);
                line(canvas, 9, 12, 15, 18);
                break;
            case WAVEFORM:
                paint.setStrokeWidth(2.3f);
                line(canvas, 4.5f, 9f, 4.5f, 15f);
                line(canvas, 9.5f, 4.5f, 9.5f, 19.5f);
                line(canvas, 14.5f, 7.0f, 14.5f, 17.0f);
                line(canvas, 19.5f, 10.0f, 19.5f, 14.0f);
                break;
        }
        if (badgeColor != 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(badgeColor);
            canvas.drawCircle(19.2f, 4.8f, 2.5f, paint);
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float x, float y, float endX, float endY) {
        canvas.drawLine(x, y, endX, endY, paint);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
