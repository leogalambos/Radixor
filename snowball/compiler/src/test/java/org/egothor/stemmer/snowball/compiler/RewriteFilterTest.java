/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RewriteFilterTest {
    @Test
    void normalizesClassMembersAndTheirComplement() {
        final RewriteFilter.CharClass chars = RewriteFilter.CharClass.of("zaza\uffff");
        assertArrayEquals(new char[] {'a', 'z', '\uffff'}, chars.chars());
        assertTrue(chars.contains('a'));
        assertTrue(chars.contains('\uffff'));
        assertFalse(chars.contains('\0'));
        assertFalse(chars.complement().contains('a'));
        assertTrue(chars.complement().contains('\0'));
        assertTrue(RewriteFilter.CharClass.of("").complement().contains('\uffff'));
    }

    @Test
    void distinguishesContextBoundaryAndClass() {
        final RewriteFilter.CharClass chars = RewriteFilter.CharClass.of("a");
        final RewriteFilter.Context classOnly = new RewriteFilter.Context(false, chars);
        assertTrue(classOnly.holds(false, 'a'));
        assertFalse(classOnly.holds(false, 'b'));
        assertFalse(classOnly.holds(true, 'a'));
        assertTrue(new RewriteFilter.Context(true, null).holds(true, 'b'));
        assertFalse(new RewriteFilter.Context(true, null).holds(false, 'b'));
    }

    @Test
    void appliesLiteralStreamReplacementAndRejectsEmptyLiteral() {
        final RewriteFilter.Rule rule = RewriteFilter.Rule.literal("ss", "ß");
        final RewriteFilter filter = new RewriteFilter(List.of(new RewriteFilter.Pass(false, List.of(rule))));
        assertEquals("aßß", filter.apply("assss"));
        assertEquals("", filter.apply(""));
        assertThrows(IllegalArgumentException.class, () -> RewriteFilter.Rule.literal("", "x"));
    }

    @Test
    void rejectsRestartThatNeverMakesProgress() {
        final RewriteFilter.Rule rule = RewriteFilter.Rule.literal("a", "a");
        final RewriteFilter filter = new RewriteFilter(List.of(new RewriteFilter.Pass(true, List.of(rule))));
        assertThrows(UnsupportedGrammarException.class, () -> filter.apply("a"));
    }
}
