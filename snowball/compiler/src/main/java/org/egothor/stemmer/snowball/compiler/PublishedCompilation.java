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
