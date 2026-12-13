/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

/**
 * Thrown when a grammar cannot be compiled within the {@link CompilationLimits} (or the heap): the
 * message says which limit was hit and where the exploration was growing.
 */
final class CompilationLimitException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the diagnosis
     */
    public CompilationLimitException(String message) {
        super(message);
    }
}
