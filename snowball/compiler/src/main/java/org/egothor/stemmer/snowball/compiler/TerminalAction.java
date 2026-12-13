/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import java.util.Comparator;

/** An exact symbolic stemming outcome. */
sealed interface TerminalAction {
    /** Canonical order for memo keys and traversal of unordered result maps. */
    Comparator<TerminalAction> ORDER = Comparator.comparing(action -> switch (action) {
        case Original ignored -> "";
        case Patch patch -> patch.text();
    });

    /** A zero-length Snowball output, interpreted as the original input. */
    enum Original implements TerminalAction {
        RETURN_ORIGINAL
    }

    /**
     * A backward patch that produces the represented stem.
     *
     * @param text canonical backward command
     */
    record Patch(String text) implements TerminalAction { }
}
