package com.fnmusic.car;

final class ReceiveRate {
    private long lastTime = -1;
    private long lastBytes = -1;

    void reset() {
        lastTime = -1;
        lastBytes = -1;
    }

    boolean shouldSample(long now) {
        return lastTime < 0 || now - lastTime >= 1000;
    }

    double sample(long now, long received) {
        double rate = -1;
        if (lastTime >= 0 && now > lastTime && lastBytes >= 0 && received >= lastBytes) {
            rate = (received - lastBytes) * 1000.0 / (now - lastTime);
        }
        lastTime = now;
        lastBytes = received;
        return rate;
    }
}
