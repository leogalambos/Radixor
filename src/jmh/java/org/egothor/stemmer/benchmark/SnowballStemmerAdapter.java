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
package org.egothor.stemmer.benchmark;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Small adapter around a Snowball stemmer instance used by benchmarks.
 *
 * <p>
 * The adapter keeps the benchmark code focused on the actual workload while
 * still allowing a professional separation between benchmark orchestration and
 * third-party stemming API calls.
 * </p>
 */
final class SnowballStemmerAdapter {

    /**
     * Factory of Snowball stemmer instances.
     */
    @FunctionalInterface
    interface Factory {

        /**
         * Creates a new thread-confined Snowball stemmer.
         *
         * @param algorithm upstream algorithm identifier
         * @return stemmer function
         */
        UnaryOperator<String> create(String algorithm);
    }

    /**
     * Reusable Snowball stemmer instance.
     */
    private final UnaryOperator<String> stemmer;

    /**
     * Creates a new adapter.
     *
     * @param algorithm upstream algorithm identifier
     */
    SnowballStemmerAdapter(final String algorithm) {
        Objects.requireNonNull(algorithm, "algorithm");
        this.stemmer = loadFactory().create(algorithm);
    }

    private static Factory loadFactory() {
        try {
            // The benchmark harness builds offline. Resolve the optional binding once during state setup.
            return Class.forName("org.egothor.stemmer.benchmark.OfficialSnowballReference")
                    .asSubclass(Factory.class)
                    .getDeclaredConstructor()
                    .newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(
                    "Prepare the official Snowball benchmark classpath with writeJmhRuntimeClasspath.", exception);
        }
    }

    /**
     * Applies stemming to the supplied token.
     *
     * @param token input token
     * @return produced stem
     */
    String stem(final String token) {
        return this.stemmer.apply(token);
    }
}
