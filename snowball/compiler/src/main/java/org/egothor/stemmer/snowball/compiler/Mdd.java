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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sets of words of one fixed length as reduced, shared multi-valued decision diagrams.
 *
 * <p>A diagram reads the word from its last character to its first, the order in which the trie reads
 * it: a node at level {@code k} tests the character at position {@code k} from the end, and its edges
 * carry disjoint character sets ({@link CharSet}, so "every other character" is one edge). The terminal
 * at level {@link #length()} is the set containing the empty remainder; the empty set is {@code null}.
 * Nodes are hash-consed and an edge set never holds two edges to the same child, so equal sets are the
 * same node and every node is the unique minimal automaton state of its language, as in Daciuk's
 * construction of minimal acyclic automata.
 *
 * <p>The explorer keeps one diagram per machine state: runs that reach the same state are united
 * exactly, however their character constraints are shaped, and the shared tails of different states'
 * sets are stored once.
 */
final class Mdd {

    /**
     * A diagram node.
     *
     * @param level the position from the end the node tests; {@link #length()} for the terminal
     * @param labels the disjoint, non-empty character sets of the edges
     * @param kids the children, distinct and ordered by id
     * @param id a unique number, for memo keys
     */
    record Node(int level, CharSet[] labels, Node[] kids, int id) {

        @Override
        public boolean equals(Object o) {
            return this == o;
        }

        @Override
        public int hashCode() {
            return id;
        }
    }

    /** Unique-table key: the level, the labels and the children's ids. */
    private record Key(int level, CharSet[] labels, int[] kids, int hash) {

        Key(int level, CharSet[] labels, int[] kids) {
            this(level, labels, kids, (level * 31 + Arrays.hashCode(labels)) * 31 + Arrays.hashCode(kids));
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && hash == k.hash && level == k.level && Arrays.equals(kids, k.kids)
                    && Arrays.equals(labels, k.labels);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private final int length;
    private final Node terminal;
    private final Map<Key, Node> unique = new HashMap<>();
    private final Map<Long, Node> unions = new HashMap<>();
    private final Map<Node, CharSet[]> projections = new IdentityHashMap<>();
    private int nextId = 1;
    private final long maxNodes;

    /** Bound of each memo cache; caches only save recomputation, so they are simply dropped when full. */
    private static final int CACHE_LIMIT = 400_000;

    /**
     * Creates a manager for words of one length.
     *
     * @param length the word length
     * @param maxNodes the maximum resident nodes, or zero to disable the limit
     */
    Mdd(final int length, final long maxNodes) {
        this.length = length;
        this.maxNodes = maxNodes;
        this.terminal = new Node(length, new CharSet[0], new Node[0], 0);
    }

    /**
     * Returns the word length.
     *
     * @return the length
     */
    int length() {
        return length;
    }

    /**
     * Returns the number of distinct nodes created so far.
     *
     * @return the count
     */
    int size() {
        return unique.size();
    }

    /** Node count above which {@link #needsCollection} asks for a collection. */
    private int collectAt = 1_000_000;

    /**
     * Tells whether the node table has grown enough that unreachable nodes should be dropped.
     *
     * @return true if {@link #collect} is due
     */
    boolean needsCollection() {
        return unique.size() >= collectAt;
    }

    /**
     * Drops every node not reachable from the given roots, and the caches. Nodes keep their ids, and
     * dropped nodes are never handed out again, so the sets held by the caller stay valid and canonical.
     *
     * @param roots the sets still in use ({@code null} entries are ignored)
     */
    void collect(List<Node> roots) {
        java.util.Set<Node> live = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        java.util.ArrayDeque<Node> work = new java.util.ArrayDeque<>();
        for (Node r : roots) {
            if (r != null && live.add(r)) {
                work.push(r);
            }
        }
        while (!work.isEmpty()) {
            for (Node k : work.pop().kids) {
                if (live.add(k)) {
                    work.push(k);
                }
            }
        }
        unique.values().removeIf(n -> !live.contains(n));
        unions.clear();
        projections.clear();
        // Collect again only after the table has doubled from what is live, to keep collections rare.
        collectAt = Math.max(1_000_000, 2 * unique.size());
    }

    /**
     * Builds the diagram of a product of per-position sets.
     *
     * @param cube the allowed characters by position from the start
     * @return the diagram, or {@code null} if some set is empty
     */
    Node cube(CharSet[] cube) {
        Node n = terminal;
        for (int level = length - 1; level >= 0 && n != null; level--) {
            n = make(level, List.of(cube[length - 1 - level]), List.of(n));
        }
        return n;
    }

    /**
     * Unites two sets.
     *
     * @param a a set, or {@code null}
     * @param b a set, or {@code null}
     * @return the union
     */
    Node union(Node a, Node b) {
        if (a == null || a == b) {
            return b;
        }
        if (b == null || a == terminal) {
            return a;
        }
        long key = a.id < b.id ? (long) a.id << 32 | b.id : (long) b.id << 32 | a.id;
        Node cached = unions.get(key);
        if (cached != null) {
            return cached;
        }
        List<CharSet> labels = new ArrayList<>();
        List<Node> kids = new ArrayList<>();
        CharSet restB = CharSet.ALL;
        for (int i = 0; i < a.labels.length; i++) {
            CharSet onlyA = a.labels[i];
            for (int j = 0; j < b.labels.length; j++) {
                CharSet both = a.labels[i].intersect(b.labels[j]);
                if (!both.isEmpty()) {
                    labels.add(both);
                    kids.add(union(a.kids[i], b.kids[j]));
                    onlyA = onlyA.minus(both);
                }
            }
            labels.add(onlyA);
            kids.add(a.kids[i]);
            restB = restB.minus(a.labels[i]);
        }
        for (int j = 0; j < b.labels.length; j++) {
            labels.add(b.labels[j].intersect(restB));
            kids.add(b.kids[j]);
        }
        Node result = make(a.level, labels, kids);
        if (unions.size() >= CACHE_LIMIT) {
            unions.clear();
        }
        unions.put(key, result);
        return result;
    }

    /**
     * Restricts a set to the words whose character at a position lies in a given set.
     *
     * @param n the set, or {@code null}
     * @param index the position from the start
     * @param allowed the allowed characters there
     * @return the restricted set, or {@code null} if it is empty
     */
    Node restrict(Node n, int index, CharSet allowed) {
        return restrict(n, length - 1 - index, allowed, new IdentityHashMap<>());
    }

    private Node restrict(Node n, int level, CharSet allowed, Map<Node, Node> memo) {
        if (n == null) {
            return null;
        }
        if (memo.containsKey(n)) {
            return memo.get(n);
        }
        List<CharSet> labels = new ArrayList<>(n.labels.length);
        List<Node> kids = new ArrayList<>(n.labels.length);
        for (int i = 0; i < n.labels.length; i++) {
            if (n.level == level) {
                labels.add(n.labels[i].intersect(allowed));
                kids.add(n.kids[i]);
            } else {
                labels.add(n.labels[i]);
                kids.add(restrict(n.kids[i], level, allowed, memo));
            }
        }
        Node result = make(n.level, labels, kids);
        memo.put(n, result);
        return result;
    }

    /**
     * Returns, for each position, the characters some word of the set has there: the smallest product
     * of per-position sets containing the set.
     *
     * @param n a non-empty set
     * @return the allowed characters by position from the start
     */
    CharSet[] projection(Node n) {
        CharSet[] byLevel = projectionByLevel(n);
        CharSet[] cube = new CharSet[length];
        for (int level = 0; level < length; level++) {
            cube[length - 1 - level] = byLevel[level - n.level];
        }
        return cube;
    }

    private CharSet[] projectionByLevel(Node n) {
        CharSet[] cached = projections.get(n);
        if (cached != null) {
            return cached;
        }
        CharSet[] p = new CharSet[length - n.level];
        Arrays.fill(p, CharSet.EMPTY);
        for (int i = 0; i < n.labels.length; i++) {
            p[0] = p[0].union(n.labels[i]);
            CharSet[] below = projectionByLevel(n.kids[i]);
            for (int k = 0; k < below.length; k++) {
                p[k + 1] = p[k + 1].union(below[k]);
            }
        }
        if (projections.size() >= CACHE_LIMIT) {
            projections.clear();
        }
        projections.put(n, p);
        return p;
    }

    /**
     * Lists the paths of a set as disjoint products that together make up the set.
     *
     * @param n the set, or {@code null}
     * @return the products, by position from the start
     */
    List<CharSet[]> cubes(Node n) {
        List<CharSet[]> out = new ArrayList<>();
        if (n != null) {
            paths(n, new CharSet[length], out);
        }
        return out;
    }

    private void paths(Node n, CharSet[] cube, List<CharSet[]> out) {
        if (n == terminal) {
            out.add(cube.clone());
            return;
        }
        for (int i = 0; i < n.labels.length; i++) {
            cube[length - 1 - n.level] = n.labels[i];
            paths(n.kids[i], cube, out);
        }
    }

    /**
     * Follows the edge of a node that carries a character class, for classes that refine the node's
     * labels (each lies within one label or outside all of them).
     *
     * @param n a non-terminal node
     * @param atom a class
     * @return the child for the class, or {@code null} if no edge carries it
     */
    static Node child(Node n, CharSet atom) {
        for (int i = 0; i < n.labels.length; i++) {
            if (!n.labels[i].isDisjoint(atom)) {
                return n.kids[i];
            }
        }
        return null;
    }

    /**
     * Tells whether a node is the terminal, the set of words that has been read completely.
     *
     * @param n a node
     * @return true for the terminal
     */
    boolean isTerminal(Node n) {
        return n == terminal;
    }

    /**
     * Returns the terminal: the set holding the empty remainder, below the last level.
     *
     * @return the terminal
     */
    Node terminal() {
        return terminal;
    }

    /**
     * Returns the node with the given edges, for building sets level by level.
     *
     * @param level the position from the end the node tests
     * @param labels the edge labels (empty ones are dropped)
     * @param kids the children, one per label ({@code null} for the empty set)
     * @return the node, or {@code null} if every edge is empty
     */
    Node node(int level, List<CharSet> labels, List<Node> kids) {
        return make(level, labels, kids);
    }

    /** Returns the unique node for the edges, dropping empty ones and joining edges to the same child. */
    private Node make(int level, List<CharSet> labels, List<Node> kids) {
        int n = 0;
        Node[] ks = new Node[labels.size()];
        CharSet[] ls = new CharSet[labels.size()];
        for (int i = 0; i < labels.size(); i++) {
            Node kid = kids.get(i);
            CharSet label = labels.get(i);
            if (kid == null || label.isEmpty()) {
                continue;
            }
            // Insert by child id, joining labels of the same child; edge lists are short.
            int at = n;
            while (at > 0 && ks[at - 1].id > kid.id) {
                at--;
            }
            if (at > 0 && ks[at - 1] == kid) {
                ls[at - 1] = ls[at - 1].union(label);
                continue;
            }
            System.arraycopy(ks, at, ks, at + 1, n - at);
            System.arraycopy(ls, at, ls, at + 1, n - at);
            ks[at] = kid;
            ls[at] = label;
            n++;
        }
        if (n == 0) {
            return null;
        }
        Node[] sorted = Arrays.copyOf(ks, n);
        CharSet[] labelArray = Arrays.copyOf(ls, n);
        int[] ids = new int[n];
        for (int i = 0; i < n; i++) {
            ids[i] = sorted[i].id;
        }
        Key key = new Key(level, labelArray, ids);
        Node node = unique.get(key);
        if (node == null) {
            if (this.nextId == Integer.MAX_VALUE || (this.maxNodes != 0 && this.unique.size() >= this.maxNodes)) {
                throw new CompilationLimitException("The MDD node limit was exceeded for words of length "
                        + this.length + '.');
            }
            node = new Node(level, labelArray, sorted, nextId++);
            unique.put(key, node);
        }
        return node;
    }
}
