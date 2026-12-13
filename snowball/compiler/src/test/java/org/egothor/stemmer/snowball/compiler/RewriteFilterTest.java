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
