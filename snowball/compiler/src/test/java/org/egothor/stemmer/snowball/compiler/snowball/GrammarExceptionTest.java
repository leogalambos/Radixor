/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GrammarExceptionTest {
    @Test
    void marksUnsupportedLanguageSeparatelyFromSyntaxErrors() {
        final GrammarException unsupported = assertThrows(GrammarException.class,
                () -> Parser.parse("externals ( stem ) define stem as reverse true"));
        assertTrue(unsupported.unsupported());
        assertFalse(new GrammarException(1, "syntax error").unsupported());
    }
}
