/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import java.util.List;

/** A compiler-owned node in the reduced suffix trie. Equality is identity. */
sealed interface TrieNode {
    /**
     * The same action for every remaining suffix key.
     *
     * @param action the stemming outcome
     */
    record Leaf(TerminalAction action) implements TrieNode {
        @Override
        public boolean equals(final Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    /**
     * A decision on the next key unit.
     *
     * @param edges disjoint character sets and their children
     * @param end action for an exhausted key, or null if unreachable
     */
    record Branch(List<Edge> edges, TerminalAction end) implements TrieNode {
        @Override
        public boolean equals(final Object other) {
            return this == other;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this);
        }
    }

    /**
     * A character class transition.
     *
     * @param chars characters that take this transition
     * @param child destination of the transition
     */
    record Edge(CharSet chars, TrieNode child) { }
}
