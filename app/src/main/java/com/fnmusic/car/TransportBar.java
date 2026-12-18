package com.fnmusic.car;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/** Keep the three transport actions symmetric whenever six touch targets fit around center. */
public final class TransportBar extends FrameLayout {
    boolean immersive;
    boolean mini;

    public TransportBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(width, height);
        boolean large = immersive && width >= dp(420);
        int primary = Math.min(height, dp(large ? 76 : 60));
        int aux = Math.min(dp(large ? 52 : 48), Math.max(0, (width - primary) / 5));
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            int id = child.getId();
            int size = id == R.id.play_pause ? primary :
                    large && (id == R.id.previous || id == R.id.next) ? dp(60) : aux;
            int spec = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            child.measure(spec, spec);
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l;
        int aux = findViewById(R.id.favorite).getMeasuredWidth();
        int skip = findViewById(R.id.previous).getMeasuredWidth();
        int play = findViewById(R.id.play_pause).getMeasuredWidth();
        int[] x = positions(width, dp(380), aux, skip, play);
        place(R.id.favorite, x[0]);
        place(R.id.mode, x[1]);
        place(R.id.previous, x[2]);
        place(R.id.play_pause, x[3]);
        place(R.id.next, x[4]);
        place(R.id.queue, x[5]);
    }

    static int[] positions(int width, int maxHalf, int aux, int skip, int play) {
        int span = Math.min(width, 2 * maxHalf);
        // Keep the odd pixel on the right so a tightly packed last button still fits.
        int centerStart = (span - play) / 2;
        int left = (width - play) / 2 - centerStart;
        int right = left + span;
        int free = centerStart - skip - 2 * aux;
        int gap = Math.max(0, free / 4);
        int start = left + Math.max(centerStart, skip + 2 * aux);
        return new int[] {
                left + gap, left + aux + 2 * gap, start - gap - skip,
                start, start + play + gap, right - aux - gap
        };
    }

    private void place(int id, int left) {
        View v = findViewById(id);
        int size = v.getMeasuredWidth();
        int top = (getHeight() - size) / 2;
        v.layout(left, top, left + size, top + size);
    }
}
