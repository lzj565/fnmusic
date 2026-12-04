package com.fnmusic.car;

import android.os.SystemClock;
import android.view.KeyEvent;
import java.util.ArrayDeque;

final class KeyDiagnostics {
    private static final int MAX_EVENTS = 24;
    private static KeyDiagnostics active;
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private final Runnable changed;
    private final long started = SystemClock.elapsedRealtime();
    private int count;

    KeyDiagnostics(Runnable changed) {
        this.changed = changed;
        active = this;
    }

    static boolean record(String route, KeyEvent event) {
        KeyDiagnostics session = active;
        if (session == null || event == null) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            session.add(route + "  " + KeyEvent.keyCodeToString(event.getKeyCode()) +
                    " (" + event.getKeyCode() + ")  scan=" + event.getScanCode() +
                    "  device=" + event.getDeviceId() + "  source=0x" + Integer.toHexString(event.getSource()));
        }
        return true;
    }

    static boolean recordCommand(String route, String command) {
        KeyDiagnostics session = active;
        if (session == null) return false;
        session.add(route + "  " + command);
        return true;
    }

    private void add(String entry) {
        count++;
        if (events.size() == MAX_EVENTS) events.removeFirst();
        events.addLast("+" + (SystemClock.elapsedRealtime() - started) + " ms  " + entry);
        changed.run();
    }

    String report() {
        StringBuilder text = new StringBuilder("已收到 ").append(count).append(" 次按键");
        for (String entry : events) text.append('\n').append(entry);
        return text.toString();
    }

    void clear() {
        events.clear();
        count = 0;
        changed.run();
    }

    void close() {
        if (active == this) active = null;
    }
}
