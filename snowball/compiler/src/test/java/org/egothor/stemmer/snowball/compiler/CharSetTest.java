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

import org.junit.jupiter.api.Test;

class CharSetTest {
    @Test
    void partitionsUtf16Units() {
        final CharSet letters = CharSet.of("ab");
        final CharSet singleton = CharSet.of('b');
        assertEquals('b', singleton.single());
        assertEquals(singleton, letters.intersect(singleton.complement().complement()));
        assertEquals(CharSet.ALL, letters.union(letters.complement()));
        assertEquals(CharSet.of('a'), letters.minus(singleton));
        assertTrue(letters.containsAll(singleton));
        assertTrue(letters.contains('b'));
        assertTrue(letters.complement().contains(Character.MAX_VALUE));
        assertFalse(letters.complement().contains(Character.MAX_VALUE + 1));
        assertTrue(singleton.compareSpecificity(letters) < 0);
        assertArrayEquals(new char[] {'a', 'b'}, letters.listed());
        assertEquals(letters.complement(), CharSet.parse("!{ab}"));
        assertThrows(IllegalArgumentException.class, () -> CharSet.parse("ab"));
        assertThrows(IllegalStateException.class, letters::single);
    }

    @Test
    void hashingDistinguishesStableSetKeys() {
        final CharSet set = CharSet.of("\uffff");
        assertEquals(set.hashCode(), set.hashCode());
        assertEquals(CharSet.of(Character.MAX_VALUE).hashCode(), set.hashCode());
    }
}
