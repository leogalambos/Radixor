/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

/** Signals that the grammar cannot be compiled exactly under the supported semantics. */
final class UnsupportedGrammarException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    UnsupportedGrammarException(final String message) {
        super(message);
    }
}
