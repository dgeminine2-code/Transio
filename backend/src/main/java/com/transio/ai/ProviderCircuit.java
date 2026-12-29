package com.transio.ai;

import java.time.Duration;

final class ProviderCircuit {
    record Permit(long generation, boolean probe) {}

    private final int threshold;
    private final Duration cooldown;
    private long generation;
    private int failures;
    private boolean open;
    private boolean probing;
    private long waitUntil;

    ProviderCircuit(int threshold, Duration cooldown) {
        this.threshold = threshold;
        this.cooldown = cooldown;
    }

    synchronized Permit acquire() {
        if (!open) {
            return new Permit(generation, false);
        }
        if (unavailable()) {
            return null;
        }
        probing = true;
        return new Permit(generation, true);
    }

    synchronized boolean unavailable() {
        return open && (probing || waitUntil - System.nanoTime() > 0);
    }

    synchronized void complete(Permit permit, AiFailure failure) {
        if (permit.generation() != generation) {
            return;
        }
        if (failure == null || !failure.transientFailure()) {
            failures = 0;
            if (open) {
                generation++;
            }
            open = false;
            probing = false;
            return;
        }
        Duration retryAfter = failure.retryAfter();
        boolean thresholdReached = ++failures >= threshold || permit.probe();
        if (thresholdReached || (retryAfter != null && !retryAfter.isZero())) {
            Duration hold = thresholdReached ? cooldown : Duration.ZERO;
            if (retryAfter != null && hold.compareTo(retryAfter) < 0) {
                hold = retryAfter;
            }
            generation++;
            open = true;
            probing = false;
            waitUntil = System.nanoTime() + hold.toNanos();
        }
    }

    synchronized void cancelled(Permit permit) {
        if (permit.generation() == generation && permit.probe()) {
            probing = false;
        }
    }
}
