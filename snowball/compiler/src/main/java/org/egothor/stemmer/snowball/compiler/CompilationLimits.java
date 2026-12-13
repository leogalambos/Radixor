/*******************************************************************************
 * Copyright (C) 2026, Leo Galambos
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 ******************************************************************************/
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
