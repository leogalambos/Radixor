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
