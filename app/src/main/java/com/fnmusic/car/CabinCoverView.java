package com.fnmusic.car;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.widget.ImageView;

/**
 * Lightweight rounded-square or circular cover ImageView compatible with API 19
 * using BitmapShader instead of clipPath or API 21+ ViewOutlineProvider.
 */
public final class CabinCoverView extends ImageView {
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF area = new RectF();
    private final RectF oval = new RectF();
    private float cornerRadius;
    private boolean circular;
    private int placeholderSurface;
    private int placeholderNote;
    private Bitmap lastBitmap;
    private BitmapShader shader;

    public CabinCoverView(Context context, AttributeSet attributes) {
        super(context, attributes);
        cornerRadius = getResources().getDimension(R.dimen.cover_radius);
        placeholderSurface = getResources().getColor(R.color.color_card);
        placeholderNote = getResources().getColor(R.color.color_text_muted);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.EXACTLY
                && MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY) {
            heightSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthSpec), MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    void setShape(boolean isCircular, float radiusPx) {
        if (circular == isCircular && Math.abs(cornerRadius - radiusPx) < 0.5f) return;
        circular = isCircular;
        cornerRadius = radiusPx;
        invalidate();
    }

    void setPlaceholderColors(int surface, int note) {
        if (placeholderSurface == surface && placeholderNote == note) return;
        placeholderSurface = surface;
        placeholderNote = note;
        if (!(getDrawable() instanceof BitmapDrawable)) invalidate();
    }

    @Override public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        updateShader();
    }

    @Override public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        updateShader();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateShaderMatrix();
    }

    private void updateShader() {
        Drawable drawable = getDrawable();
        Bitmap bitmap = drawable instanceof BitmapDrawable ? ((BitmapDrawable) drawable).getBitmap() : null;
        if (bitmap == null || bitmap.isRecycled()) {
            lastBitmap = null;
            shader = null;
            bitmapPaint.setShader(null);
            return;
        }
        if (bitmap != lastBitmap) {
            lastBitmap = bitmap;
            shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bitmapPaint.setShader(shader);
        }
        updateShaderMatrix();
    }

    private void updateShaderMatrix() {
        if (shader == null || lastBitmap == null) return;
        int vw = getWidth();
        int vh = getHeight();
        int bw = lastBitmap.getWidth();
        int bh = lastBitmap.getHeight();
        if (vw <= 0 || vh <= 0 || bw <= 0 || bh <= 0) return;
        float scale = Math.max((float) vw / bw, (float) vh / bh);
        float dx = (vw - bw * scale) * 0.5f;
        float dy = (vh - bh * scale) * 0.5f;
        matrix.setScale(scale, scale);
        matrix.postTranslate(dx, dy);
        shader.setLocalMatrix(matrix);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (shader != null) {
            if (circular) {
                float r = Math.min(w, h) * 0.5f;
                canvas.drawCircle(w * 0.5f, h * 0.5f, r, bitmapPaint);
            } else {
                area.set(0, 0, w, h);
                canvas.drawRoundRect(area, cornerRadius, cornerRadius, bitmapPaint);
            }
            return;
        }

        placeholderPaint.setStyle(Paint.Style.FILL);
        placeholderPaint.setColor(placeholderSurface);
        if (circular) {
            float r = Math.min(w, h) * 0.5f;
            canvas.drawCircle(w * 0.5f, h * 0.5f, r, placeholderPaint);
        } else {
            area.set(0, 0, w, h);
            canvas.drawRoundRect(area, cornerRadius, cornerRadius, placeholderPaint);
        }

        float size = Math.min(w, h);
        canvas.save();
        canvas.translate((w - size) * 0.5f, (h - size) * 0.5f);
        canvas.scale(size / 44f, size / 44f);
        placeholderPaint.setColor(placeholderNote);
        oval.set(15, 24, 23, 30);
        canvas.drawOval(oval, placeholderPaint);
        placeholderPaint.setStrokeWidth(2);
        placeholderPaint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(22, 27, 22, 14, placeholderPaint);
        canvas.drawLine(22, 14, 29, 17, placeholderPaint);
        canvas.restore();
    }
}
