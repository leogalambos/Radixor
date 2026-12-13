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
package org.egothor.stemmer.internal.v8;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.egothor.stemmer.internal.v8.V8RewriteFilter.CharacterClass;
import org.egothor.stemmer.internal.v8.V8RewriteFilter.Context;
import org.egothor.stemmer.internal.v8.V8RewriteFilter.Pass;
import org.egothor.stemmer.internal.v8.V8RewriteFilter.Rule;
import org.junit.jupiter.api.Test;

class V8ScalarRewriteTest {

    private static final Context ANY = new Context(0, null);

    @Test
    void preservesFirstMatchAndDefaultForEveryUtf16Unit() {
        final Rule[] rules = {rule("\u0000", 'a', '\ufefc'), rule("zz", 'a'), rule("", '\u200d')};
        final V8ScalarRewrite mapped = V8ScalarRewrite.tryCreate(rules, 0, bytes -> true);
        assertNotNull(mapped);
        final V8RewriteFilter ordered = filter(rules, 0, 4, false);
        for (int unit = 0; unit <= Character.MAX_VALUE; unit++) {
            final String input = String.valueOf((char) unit);
            assertEquals(ordered.apply(input), mapped.apply(input, 4));
        }
    }

    @Test
    void restartPreservesIntermediateLengthAndRewriteLimit() {
        final Rule[] rules = {rule("bbbb", 'a'), rule("", 'z')};
        assertEquals("bbbb", filter(rules, 0, 4, true).apply("azzz"));
        assertEquals("bbbb", filter(rules, 5, 6, true).apply("zzaz"));
        assertThrows(IllegalStateException.class, () -> filter(rules, 5, 4, true).apply("azzz"));
        assertThrows(IllegalStateException.class, () -> filter(rules, 1, 6, true).apply("zz"));
        assertNull(V8ScalarRewrite.tryCreate(new Rule[] {rule("b", 'a'), rule("c", 'b')}, 5, bytes -> true));
    }

    @Test
    void specializesRelativeFixedWidthWithoutChangingIdentity() {
        final Rule[] rules = {rule("\u03b1", '\u03ac'), rule("\u03bf", '\u03cc')};
        final V8ScalarRewrite mapped = V8ScalarRewrite.tryCreate(rules, 0, bytes -> true);
        assertNotNull(mapped);
        assertEquals("\u03b1\u03bf", mapped.apply("\u03ac\u03cc", 2));
        final String untouched = "other";
        assertSame(untouched, mapped.apply(untouched, 5));
        assertNull(V8ScalarRewrite.tryCreate(rules, 0, bytes -> false));
    }

    @Test
    void restartSearchUsesRewrittenLeftContext() {
        final Context vowel = new Context(2, new CharacterClass(false, new char[] {'a', 'y'}));
        final Rule contextual = new Rule(vowel, pattern('y'), ANY, "Y");
        final V8RewriteFilter filter = filter(new Rule[] {contextual}, 4, 8, true);
        assertEquals("aYyY", filter.apply("ayyy"));
        assertEquals("yY", filter.apply("yy"));
        assertEquals("y", filter.apply("y"));
    }

    @Test
    void largePrefixPassIndexesCandidatesInOrderAtTheBoundaryOnly() {
        final Context start = new Context(1, null);
        final Rule[] rules = {
            new Rule(start, pattern('a'), ANY, ""),
            new Rule(start, pattern('a'), ANY, "A"),
            new Rule(start, pattern('b'), ANY, "B"),
            new Rule(start, pattern('c'), ANY, "C"),
            new Rule(start, pattern('d'), ANY, "D"),
            new Rule(start, pattern('e'), ANY, "E"),
            new Rule(start, pattern('f'), ANY, "F"),
            new Rule(start, pattern('g'), ANY, "G")
        };
        final Pass[] passes = {new Pass(0, 0, rules)};
        final V8RewriteFilter indexed = new V8RewriteFilter(passes, 8, bytes -> true);
        assertNotNull(passes[0].masks());
        assertEquals("aaa", indexed.apply("aaaa"));
        assertEquals("Cabb", indexed.apply("cabb"));
        assertEquals("zabb", indexed.apply("zabb"));
    }

    private static V8RewriteFilter filter(final Rule[] rules, final int rewriteLimit, final int cap,
            final boolean reserve) {
        return new V8RewriteFilter(new Pass[] {new Pass(0, rewriteLimit, rules)}, cap, bytes -> reserve);
    }

    private static Rule rule(final String replacement, final char... characters) {
        return new Rule(ANY, pattern(characters), ANY, replacement);
    }

    private static CharacterClass[] pattern(final char... characters) {
        return new CharacterClass[] {new CharacterClass(false, characters)};
    }
}
