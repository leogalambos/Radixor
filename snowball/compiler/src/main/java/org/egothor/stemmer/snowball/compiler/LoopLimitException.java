/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

/**
 * Thrown when a loop of the grammar would run more than Q iterations for some input, which means the
 * grammar cannot be compiled into a finite trie under the configured bound.
 *
 * <p>The loops that count are {@code repeat}, {@code loop N} and {@code atleast N}. The scans
 * {@code goto} and {@code gopast} do not: each of their iterations advances the cursor by one
 * character, so the maximum word length R bounds them. The message names the construct, the routine
 * and an input pattern that triggers it.
 */
final class LoopLimitException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the explanation, including the construct, routine and a triggering input
     */
    public LoopLimitException(String message) {
        super(message);
    }
}
