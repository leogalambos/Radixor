/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class GrammarTest {
    @Test
    void resolvesOnlyDeclaredRoutineDefinitions() {
        final Grammar grammar = Parser.parse("externals ( stem ) define stem as true");
        assertEquals("stem", grammar.routine("stem").name());
        assertThrows(IllegalArgumentException.class, () -> grammar.routine("other"));
    }
}
