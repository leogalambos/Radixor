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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the reduced suffix trie from exact symbolic word sets. Each view
 * contains the mutually exclusive actions and their reachable words for
 * one original input length.
 */
final class TrieBuilder {
    private record View(int length, List<TerminalAction> actions, List<Mdd.Node> nodes) { }

    private record SetKey(long[] parts) {
        @Override
        public boolean equals(final Object other) {
            return other instanceof SetKey key && Arrays.equals(this.parts, key.parts);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(this.parts);
        }
    }

    private record BranchKey(List<TrieNode.Edge> edges, TerminalAction end) { }

    private final Map<TerminalAction, Integer> actionIds = new HashMap<>();
    private final Map<TerminalAction, TrieNode.Leaf> leaves = new HashMap<>();
    private final Map<BranchKey, TrieNode.Branch> branches = new HashMap<>();
    private final Map<SetKey, TrieNode> memo = new HashMap<>();
    private final CompilationLimits.Budget budget;

    TrieBuilder(final CompilationLimits.Budget budget) {
        this.budget = budget;
    }

    TrieNode build(final List<Explorer.PatchSets> sets) {
        return build(sets, false);
    }

    TrieNode build(final List<Explorer.PatchSets> sets, final boolean restricted) {
        final List<View> views = new ArrayList<>(sets.size());
        for (int length = 0; length < sets.size(); length++) {
            final Explorer.PatchSets result = sets.get(length);
            final List<TerminalAction> actions = new ArrayList<>(result.byPatch().keySet());
            actions.sort(TerminalAction.ORDER);
            final List<Mdd.Node> nodes = new ArrayList<>(actions.size());
            for (TerminalAction action : actions) {
                nodes.add(result.byPatch().get(action));
            }
            if (actions.isEmpty()) {
                if (!restricted) {
                    throw new IllegalStateException("No symbolic outcome for inputs of length " + length + '.');
                }
                continue;
            }
            views.add(new View(length, actions, nodes));
        }
        return build(0, views, restricted);
    }

    private TrieNode build(final int depth, final List<View> views, final boolean restricted) {
        this.budget.checkTime("constructing suffix trie at depth " + depth);
        final TerminalAction first = views.get(0).actions().get(0);
        boolean constant = true;
        for (View view : views) {
            constant &= view.actions().size() == 1 && first.equals(view.actions().get(0));
        }
        if (constant) {
            return leaf(first);
        }

        final SetKey key = memoKey(depth, views);
        final TrieNode existing = this.memo.get(key);
        if (existing != null) {
            return existing;
        }
        if (this.memo.size() >= V8Encoder.MAX_NODES) {
            throw new CompilationLimitException("Trie construction exceeds the state limit at depth " + depth + '.');
        }
        final TrieNode node = branch(depth, views, restricted);
        this.memo.put(key, node);
        return node;
    }

    private SetKey memoKey(final int depth, final List<View> views) {
        long size = 1;
        for (View view : views) {
            size += 1L + 2L * view.actions().size();
        }
        if (size > V8Encoder.MAX_NODES) {
            throw new CompilationLimitException("Trie construction state is too large at depth " + depth + '.');
        }
        final long[] parts = new long[(int) size];
        int offset = 0;
        parts[offset++] = depth;
        for (View view : views) {
            parts[offset++] = -1L - view.length();
            for (int index = 0; index < view.actions().size(); index++) {
                parts[offset++] = this.actionIds.computeIfAbsent(view.actions().get(index),
                        ignored -> this.actionIds.size());
                parts[offset++] = view.nodes().get(index).id();
            }
        }
        return new SetKey(parts);
    }

    private TrieNode branch(final int depth, final List<View> views, final boolean restricted) {
        TerminalAction end = null;
        final List<View> longer = new ArrayList<>(views.size());
        List<CharSet> atoms = new ArrayList<>(List.of(CharSet.ALL));
        for (View view : views) {
            if (view.length() == depth) {
                if (view.actions().size() != 1) {
                    throw new IllegalStateException("Conflicting symbolic outcomes at depth " + depth + '.');
                }
                end = view.actions().get(0);
            } else {
                longer.add(view);
                for (Mdd.Node node : view.nodes()) {
                    for (CharSet label : node.labels()) {
                        atoms = refine(atoms, label);
                    }
                }
            }
        }
        if (longer.isEmpty()) {
            throw new IllegalStateException("Missing terminal outcome at depth " + depth + '.');
        }

        final Map<TrieNode, CharSet> grouped = new LinkedHashMap<>();
        for (CharSet atom : atoms) {
            final List<View> descendants = new ArrayList<>(longer.size());
            for (View view : longer) {
                final List<TerminalAction> actions = new ArrayList<>();
                final List<Mdd.Node> nodes = new ArrayList<>();
                for (int index = 0; index < view.actions().size(); index++) {
                    final Mdd.Node child = Mdd.child(view.nodes().get(index), atom);
                    if (child != null) {
                        actions.add(view.actions().get(index));
                        nodes.add(child);
                    }
                }
                if (actions.isEmpty()) {
                    if (!restricted) {
                        throw new IllegalStateException("Incomplete symbolic partition at depth " + depth + '.');
                    }
                    continue;
                }
                descendants.add(new View(view.length(), actions, nodes));
            }
            final TrieNode child = descendants.isEmpty() ? leaf(TerminalAction.Original.RETURN_ORIGINAL)
                    : build(depth + 1, descendants, restricted);
            grouped.merge(child, atom, CharSet::union);
        }

        if (grouped.size() == 1) {
            final TrieNode child = grouped.keySet().iterator().next();
            if (child instanceof TrieNode.Leaf leaf && (end == null || end.equals(leaf.action()))) {
                return leaf;
            }
        }
        final List<TrieNode.Edge> edges = new ArrayList<>(grouped.size());
        grouped.forEach((child, chars) -> edges.add(new TrieNode.Edge(chars, child)));
        edges.sort((left, right) -> left.chars().compareSpecificity(right.chars()));
        final BranchKey key = new BranchKey(List.copyOf(edges), end);
        checkGraphSize();
        return this.branches.computeIfAbsent(key, branch -> new TrieNode.Branch(branch.edges(), branch.end()));
    }

    private TrieNode leaf(final TerminalAction action) {
        checkGraphSize();
        return this.leaves.computeIfAbsent(action, TrieNode.Leaf::new);
    }

    private void checkGraphSize() {
        if ((long) this.branches.size() + this.leaves.size() >= V8Encoder.MAX_NODES) {
            throw new CompilationLimitException("Trie construction exceeds the v8 node limit.");
        }
    }

    private static List<CharSet> refine(final List<CharSet> atoms, final CharSet by) {
        final List<CharSet> result = new ArrayList<>(atoms.size() + 1);
        for (CharSet atom : atoms) {
            final CharSet inside = atom.intersect(by);
            final CharSet outside = atom.minus(by);
            if (!inside.isEmpty()) {
                result.add(inside);
            }
            if (!outside.isEmpty()) {
                result.add(outside);
            }
        }
        return result;
    }
}
