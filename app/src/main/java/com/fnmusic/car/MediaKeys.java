package com.fnmusic.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

public final class MediaKeys extends BroadcastReceiver {
    static boolean supported(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_HEADSETHOOK
                || keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || keyCode == KeyEvent.KEYCODE_MEDIA_NEXT;
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
        KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (KeyDiagnostics.record("系统媒体广播", event)) return;
        if (event == null || !supported(event.getKeyCode()) || event.getAction() != KeyEvent.ACTION_DOWN
                || event.getRepeatCount() != 0) return;
        PlaybackService service = PlaybackService.activeForMediaKeys();
        if (service != null) service.handleMediaKey(event);
    }
}
