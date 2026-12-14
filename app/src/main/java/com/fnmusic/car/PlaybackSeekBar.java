package com.fnmusic.car;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.SeekBar;

/** Native SeekBar reports the same stop callback for canceled and completed touches. */
public final class PlaybackSeekBar extends SeekBar {
    private int touchAction = -1;

    public PlaybackSeekBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        touchAction = event.getActionMasked();
        try {
            return super.dispatchTouchEvent(event);
        } finally {
            touchAction = -1;
        }
    }

    boolean canceled() { return touchAction == MotionEvent.ACTION_CANCEL; }
    boolean handlingTouch() { return touchAction != -1; }
}
