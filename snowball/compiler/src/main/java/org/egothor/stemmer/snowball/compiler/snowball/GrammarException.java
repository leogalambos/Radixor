/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

/**
 * Thrown when a Snowball program cannot be parsed, or uses a construct this compiler does not
 * support. The message names the line.
 */
public final class GrammarException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param line the 1-based source line, or {@code 0} if unknown
     * @param message what is wrong
     */
    public GrammarException(final int line, final String message) {
        this(line, message, false);
    }

    /** Whether the diagnostic identifies an unsupported language construct. */
    private final boolean unsupported;

    GrammarException(final int line, final String message, final boolean unsupported) {
        super(line > 0 ? "line " + line + ": " + message : message);
        this.unsupported = unsupported;
    }

    /**
     * Reports whether this diagnostic concerns a construct outside the
     * compiler's supported language.
     *
     * @return true for an unsupported construct, false for a malformed grammar
     */
    public boolean unsupported() {
        return this.unsupported;
    }
}
