package com.fnmusic.car;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.GridView;

/** Choose columns before GridView creates children. Changing them after layout clears the rows. */
public final class CoverGrid extends GridView {
    private int columns;

    public CoverGrid(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int target = CabinLayout.columns(Math.round(width / getResources().getDisplayMetrics().density));
        if (target != columns) {
            columns = target;
            setNumColumns(target);
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
