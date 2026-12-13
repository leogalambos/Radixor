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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.egothor.stemmer.snowball.compiler.RewriteFilter;

/**
 * How long an input filter can make a word, and which longer words it can produce at all.
 *
 * <p>The trie sees words after the input filter, so to be exact for every word of up to R characters it
 * must cover the longest word the filter can make from them. A stream pass consumes a pattern of p
 * characters and writes q, so the longest output follows from a small dynamic program over the input
 * length; a start-anchored rule applies once. Covering all words of the longer lengths would be far too
 * much work, and needless: a filtered word longer than R exists only if the filter lengthened it, which
 * leaves the replacement of a lengthening rule in the word each time. So a word of length R + d must hold
 * at least d / g such replacements, g being the largest growth of one rule; {@link #longWords} builds
 * that set, a superset of what the filter can produce.
 */
final class FilterReach {

    /**
     * The reach of a filter.
     *
     * @param maxLength the longest filtered word made from a word of at most R characters
     * @param lengthening the replacements of lengthening rules
     * @param growth the largest number of characters one rule adds
     */
    record Reach(int maxLength, List<String> lengthening, int growth) { }

    private FilterReach() {
    }

    /**
     * Computes the reach of an input filter for words of at most {@code r} characters.
     *
     * @param filter the input filter
     * @param r the longest raw word
     * @return the reach
     * @throws IllegalStateException if a restart pass lengthens words, which is not bounded this way, or
     *     a later pass could rewrite what a lengthening rule wrote
     */
    static Reach of(RewriteFilter filter, int r) {
        int n = r;
        Set<String> lengthening = new LinkedHashSet<>();
        int growth = 0;
        List<RewriteFilter.Pass> passes = filter.passes();
        for (int pi = 0; pi < passes.size(); pi++) {
            RewriteFilter.Pass pass = passes.get(pi);
            int[] most = new int[n + 1];
            int startBonus = 0;
            for (int k = 1; k <= n; k++) {
                most[k] = most[k - 1] + 1;
            }
            boolean lengthens = false;
            for (RewriteFilter.Rule rule : pass.rules()) {
                int p = rule.pattern().size();
                int q = rule.replacement().length();
                if (q <= p) {
                    continue;
                }
                lengthens = true;
                lengthening.add(rule.replacement());
                growth = Math.max(growth, q - p);
                if (rule.left() != null && rule.left().boundary() && rule.left().chars() == null) {
                    startBonus = Math.max(startBonus, q - p);
                }
            }
            if (lengthens && pass.restart() && rewritesItsOutput(pass)) {
                throw new IllegalStateException("a restart filter pass that lengthens words and can rewrite its own "
                        + "output is not supported");
            }
            for (int k = 1; k <= n; k++) {
                for (RewriteFilter.Rule rule : pass.rules()) {
                    int p = rule.pattern().size();
                    boolean startOnly = rule.left() != null && rule.left().boundary() && rule.left().chars() == null;
                    if (!startOnly && p <= k) {
                        most[k] = Math.max(most[k], most[k - p] + rule.replacement().length());
                    }
                }
            }
            n = most[n] + startBonus;
            if (n > V8Encoder.MAX_OUTPUT_LENGTH) {
                throw new CompilationLimitException("Compiled filter exceeds the v8 length limit.");
            }
            // What a lengthening rule wrote must survive the later passes for the count to hold.
            for (String text : lengthening) {
                String after = text;
                for (int later = pi + 1; later < passes.size(); later++) {
                    after = new RewriteFilter(List.of(passes.get(later))).apply(after);
                }
                if (!after.equals(text)) {
                    throw new IllegalStateException("a later filter pass rewrites '" + text + "'");
                }
            }
        }
        return new Reach(n, List.copyOf(lengthening), growth);
    }

    /**
     * Tells whether a lengthening rule of a restart pass could match what some rule wrote. A restart
     * pass stays on rewritten text; if no lengthening pattern can match a written character, each input
     * character is lengthened at most once, as in a stream pass.
     */
    private static boolean rewritesItsOutput(RewriteFilter.Pass pass) {
        for (RewriteFilter.Rule lengthening : pass.rules()) {
            if (lengthening.replacement().length() <= lengthening.pattern().size()) {
                continue;
            }
            for (RewriteFilter.Rule writer : pass.rules()) {
                for (char c : writer.replacement().toCharArray()) {
                    for (RewriteFilter.CharClass cls : lengthening.pattern()) {
                        if (cls.contains(c)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Builds the words of a given length that hold at least {@code count} occurrences of the given
     * texts (overlapping occurrences count separately, which only enlarges the set).
     *
     * @param mdd the diagram manager of the length
     * @param texts the texts
     * @param count the occurrences needed
     * @return the set, or {@code null} if empty
     */
    static Mdd.Node longWords(Mdd mdd, List<String> texts, int count) {
        // The diagram reads the word from its end, so it looks for the reversed texts (Aho-Corasick).
        List<Map<Character, Integer>> next = new ArrayList<>();
        List<Integer> fail = new ArrayList<>();
        List<Integer> out = new ArrayList<>();
        next.add(new HashMap<>());
        fail.add(0);
        out.add(0);
        Set<Character> chars = new TreeSet<>();
        for (String t : texts) {
            int s = 0;
            for (int i = t.length() - 1; i >= 0; i--) {
                char c = t.charAt(i);
                chars.add(c);
                Integer to = next.get(s).get(c);
                if (to == null) {
                    next.add(new HashMap<>());
                    fail.add(0);
                    out.add(0);
                    to = next.size() - 1;
                    next.get(s).put(c, to);
                }
                s = to;
            }
            out.set(s, out.get(s) + 1);
        }
        Deque<Integer> queue = new ArrayDeque<>(next.get(0).values());
        while (!queue.isEmpty()) {
            int s = queue.poll();
            for (Map.Entry<Character, Integer> e : next.get(s).entrySet()) {
                int t = e.getValue();
                int f = fail.get(s);
                while (f != 0 && !next.get(f).containsKey(e.getKey())) {
                    f = fail.get(f);
                }
                Integer via = next.get(f).get(e.getKey());
                int target = via != null && via != t ? via : 0;
                fail.set(t, target);
                out.set(t, out.get(t) + out.get(target));
                queue.add(t);
            }
        }
        StringBuilder listed = new StringBuilder();
        chars.forEach(listed::append);
        CharSet patternChars = CharSet.of(listed);
        Map<Long, Mdd.Node> memo = new HashMap<>();
        return build(mdd, 0, 0, 0, count, next, fail, out, chars, patternChars, memo);
    }

    private static Mdd.Node build(Mdd mdd, int level, int state, int found, int count,
            List<Map<Character, Integer>> next, List<Integer> fail, List<Integer> out, Set<Character> chars,
            CharSet patternChars, Map<Long, Mdd.Node> memo) {
        if (level == mdd.length()) {
            return found >= count ? mdd.terminal() : null;
        }
        long key = ((long) level * 1_000_003L + state) * 64 + found;
        if (memo.containsKey(key)) {
            return memo.get(key);
        }
        List<CharSet> labels = new ArrayList<>();
        List<Mdd.Node> kids = new ArrayList<>();
        for (char c : chars) {
            int s = state;
            while (s != 0 && !next.get(s).containsKey(c)) {
                s = fail.get(s);
            }
            int t = next.get(s).getOrDefault(c, 0);
            labels.add(CharSet.of(c));
            kids.add(build(mdd, level + 1, t, Math.min(count, found + out.get(t)), count, next, fail, out, chars,
                    patternChars, memo));
        }
        labels.add(patternChars.complement());
        kids.add(build(mdd, level + 1, 0, found, count, next, fail, out, chars, patternChars, memo));
        Mdd.Node n = mdd.node(level, labels, kids);
        memo.put(key, n);
        return n;
    }
}
