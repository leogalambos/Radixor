/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;

/**
 * Builds the release-compatible representation for authenticated Snowball
 * grammars at the manifest bounds. The legacy extraction and reach choices
 * are qualified by the release differential suite.
 */
final class PublishedCompilation {
    private PublishedCompilation() {
    }

    record Plan(Grammar core, CharMaps characterMaps, Map<Character, String> deferred,
            RewriteFilter input, RewriteFilter output, int keyCap, FilterReach.Reach reach) {

        static Plan plain(final Grammar grammar, final int r) {
            return new Plan(grammar, new CharMaps(), Map.of(), RewriteFilter.IDENTITY, RewriteFilter.IDENTITY, r, null);
        }

        Plan withoutDeferral() {
            return new Plan(this.core, this.characterMaps, Map.of(), this.input, this.output, this.keyCap, this.reach);
        }

        RewriteFilter finishedOutput() {
            if (this.deferred.isEmpty()) {
                return this.output;
            }
            final List<RewriteFilter.Rule> rules = new ArrayList<>();
            new TreeMap<>(this.deferred).forEach((character, text) ->
                    rules.add(RewriteFilter.Rule.literal(String.valueOf(character), text)));
            final List<RewriteFilter.Pass> passes = new ArrayList<>(this.output.passes());
            passes.add(new RewriteFilter.Pass(false, rules));
            return new RewriteFilter(passes);
        }
    }

    static Plan plan(final Grammar grammar, final String external, final int r, final CompilationLimits.Budget budget) {
        final FilterCompiler.Decomposition filters = FilterCompiler.decompose(grammar, external, 7L, budget);
        final FilterReach.Reach reach = FilterReach.of(filters.input(), r);
        if (reach.maxLength() > V8Encoder.MAX_INPUT_LENGTH) {
            throw new CompilationLimitException("The input filter exceeds the symbolic key length limit.");
        }
        final CharMaps maps = new CharMaps();
        final StreamMaps transform = new StreamMaps(maps);
        final StreamMaps.Result mapped = transform.rewrite(filters.core());
        final Map<Character, String> composed = transform.composedOutput(mapped, external);
        final Map<Character, String> deferred = commutes(filters.output(), composed) ? composed : Map.of();
        return new Plan(mapped.grammar(), maps, deferred, filters.input(), filters.output(), reach.maxLength(), reach);
    }

    static boolean commutes(final RewriteFilter filter, final Map<Character, String> map) {
        if (filter.isIdentity() || map.isEmpty()) {
            return true;
        }
        for (String text : map.values()) {
            if (text.length() != 1) {
                // Even disjoint character sets can interact through a pass's minimum-length condition.
                return false;
            }
        }
        final StringBuilder touched = new StringBuilder();
        map.forEach((character, text) -> touched.append(character).append(text));
        final char[] chars = touched.toString().toCharArray();
        for (RewriteFilter.Pass pass : filter.passes()) {
            for (RewriteFilter.Rule rule : pass.rules()) {
                for (char character : chars) {
                    if (rule.replacement().indexOf(character) >= 0
                            || mentions(rule.left(), character) || mentions(rule.right(), character)) {
                        return false;
                    }
                    for (RewriteFilter.CharClass group : rule.pattern()) {
                        if (group.contains(character)) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean mentions(final RewriteFilter.Context context, final char character) {
        return context != null && context.chars() != null && context.chars().contains(character);
    }
}
