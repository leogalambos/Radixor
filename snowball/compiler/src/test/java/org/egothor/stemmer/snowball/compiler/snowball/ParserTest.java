/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class ParserTest {
    @Test
    void parsesRawGrammar() {
        final Grammar grammar = Parser.parse("externals ( stem ) define stem as backwards ( [ 's' ] delete )");
        assertEquals(List.of("stem"), grammar.externals());
        assertFalse(grammar.routine("stem").backward());
        assertEquals("s", grammar.literalChars());
    }

    @Test
    void rejectsMalformedGrammar() {
        assertThrows(GrammarException.class, () -> Parser.parse("externals ( "));
    }
}
