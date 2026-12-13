/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

/** Immutable limits on symbolic exploration. A zero value explicitly disables that limit. */
record CompilationLimits(long maxStates, long maxMddNodes, long timeLimitSeconds, boolean diagnoseApproximation) {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    CompilationLimits {
        if (maxStates < 0 || maxMddNodes < 0 || timeLimitSeconds < 0
                || timeLimitSeconds > Long.MAX_VALUE / NANOS_PER_SECOND) {
            throw new IllegalArgumentException("Invalid state, MDD or time limit.");
        }
    }

    static CompilationLimits defaults() {
        return new CompilationLimits(50_000_000L, 40_000_000L, 1_200L, false);
    }

    /** A single compilation's monotonic clock and cancellation checks. */
    static final class Budget {
        private final long started = System.nanoTime();
        private final long duration;

        Budget(final long seconds) {
            this.duration = seconds * NANOS_PER_SECOND;
        }

        boolean timeExpired() {
            return this.duration != 0 && System.nanoTime() - this.started >= this.duration;
        }

        void checkTime(final String context) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedCompilationException();
            }
            if (timeExpired()) {
                throw new CompilationLimitException("The compilation time limit was exceeded while " + context + '.');
            }
        }
    }

    static final class InterruptedCompilationException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
