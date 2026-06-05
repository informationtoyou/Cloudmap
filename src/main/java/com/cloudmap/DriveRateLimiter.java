package com.cloudmap;

import java.util.function.IntSupplier;

public class DriveRateLimiter {
    private final IntSupplier requestsPerMinute;
    private long windowStartedAt;
    private int usedInWindow;

    public DriveRateLimiter(IntSupplier requestsPerMinute) {
        this.requestsPerMinute = requestsPerMinute;
        this.windowStartedAt = System.currentTimeMillis();
    }

    public void acquire() throws InterruptedException {
        synchronized (this) {
            while (true) {
                int limit = Math.max(10, Math.min(1000, requestsPerMinute.getAsInt()));
                long now = System.currentTimeMillis();
                long elapsed = now - windowStartedAt;
                if (elapsed >= 60_000L) {
                    windowStartedAt = now;
                    usedInWindow = 0;
                }

                if (usedInWindow < limit) {
                    usedInWindow++;
                    return;
                }

                wait(Math.max(100L, 60_000L - elapsed));
            }
        }
    }
}
