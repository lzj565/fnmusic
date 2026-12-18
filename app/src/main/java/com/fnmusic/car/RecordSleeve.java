package com.fnmusic.car;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.widget.FrameLayout;

/** A partially exposed record behind an album cover. */
final class RecordSleeve extends FrameLayout {
    private final Paint grooves = new Paint(Paint.ANTI_ALIAS_FLAG);
    final CabinCoverView cover;
    private boolean vinyl;

    RecordSleeve(Context context) {
        super(context);
        setWillNotDraw(false);
        cover = new CabinCoverView(context, null);
        addView(cover, new LayoutParams(0, 0, Gravity.START | Gravity.CENTER_VERTICAL));
    }

    void configure(int size, boolean artist, int radius) {
        vinyl = !artist;
        cover.setShape(artist, radius);
        cover.setLayoutParams(new LayoutParams(size, size, Gravity.START | Gravity.CENTER_VERTICAL));
        getLayoutParams().width = artist ? size : size * 4 / 3;
        getLayoutParams().height = size;
        requestLayout();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (!vinyl) return;
        float r = getHeight() * .48f;
        float x = getWidth() - r, y = getHeight() * .5f;
        grooves.setStyle(Paint.Style.FILL);
        grooves.setColor(0xff101015);
        canvas.drawCircle(x, y, r, grooves);
        grooves.setStyle(Paint.Style.STROKE);
        grooves.setColor(0xff36363e);
        for (int i = 6; i < 14; i++) canvas.drawCircle(x, y, r * i / 14, grooves);
    }
}
