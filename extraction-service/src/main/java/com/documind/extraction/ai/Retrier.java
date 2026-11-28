package com.documind.extraction.ai;

import java.util.function.Supplier;

/** Minimal bounded retry with fixed backoff around the AI call. */
public final class Retrier {

    private Retrier() {}

    public static <T> T withRetry(int maxAttempts, int backoffMs, Supplier<T> op) {
        RuntimeException last = null;
        int attempts = Math.max(1, maxAttempts);
        for (int i = 1; i <= attempts; i++) {
            try {
                return op.get();
            } catch (RuntimeException e) {
                last = e;
                if (i < attempts && backoffMs > 0) {
                    try {
                        Thread.sleep(backoffMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        }
        throw last;
    }
}
