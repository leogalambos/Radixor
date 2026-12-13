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
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable word rewriting applied before trie lookup (input filter) or after
 * patch application (output filter).
 *
 * <p>
 * Rule-based stemmers often normalize the whole word before stripping suffixes
 * (for example Snowball's {@code prelude}, which marks a {@code u} between
 * vowels as {@code U}) and undo the marks afterwards ({@code postlude}). Such
 * whole-word rewriting would force a suffix trie to read every word to its
 * beginning; a filter performs it in one linear pass instead, so the trie only
 * has to decide on the rewritten word.
 * </p>
 *
 * <p>
 * A filter is a sequence of passes. Each pass scans the word from left to right
 * with a cursor and tries its rules in order at every cursor position. A pass
 * works in one of two modes, which reproduce the two rewriting loops of Snowball
 * exactly:
 * </p>
 * <ul>
 * <li><b>stream</b> ({@code repeat ( [substring] among ( ... '' (next) ) )}): a
 * rule matches when its pattern matches at the cursor, its left context (if any)
 * matches the last character already <em>written</em> (or the start of the
 * word), and its right context (if any) matches the input character after the
 * pattern (or the end of the word). The replacement is written and the cursor
 * moves past the pattern; without a match one character is copied.</li>
 * <li><b>restart</b> ({@code repeat goto ( ALT or ALT ... )}): rules are
 * evaluated on the word as rewritten so far. A rule with a left context consumes
 * the character at the cursor with it and matches its pattern right after it; a
 * rule whose left context is the word boundary matches only at the start. After
 * a rewrite the cursor stays where it was, because Snowball's {@code goto}
 * restarts from there; without a match the cursor advances.</li>
 * </ul>
 *
 * <p>
 * Instances are immutable and thread-safe.
 * </p>
 */
final class RewriteFilter {

    /**
     * The filter that changes nothing.
     */
    static final RewriteFilter IDENTITY = new RewriteFilter(List.of());

    /**
     * A set of characters, finite or co-finite.
     *
     * @param negated {@code true} if the class holds every character except
     *                {@code chars}
     * @param chars   the listed characters, strictly ascending
     */
    public record CharClass(boolean negated, char[] chars) {

        /**
         * Validates and copies the listed characters.
         *
         * @param negated {@code true} for a co-finite class
         * @param chars   the listed characters, strictly ascending
         * @throws NullPointerException     if {@code chars} is {@code null}
         * @throws IllegalArgumentException if the characters are not strictly
         *                                  ascending
         */
        public CharClass {
            Objects.requireNonNull(chars, "chars");
            chars = chars.clone();
            for (int index = 1; index < chars.length; index++) {
                if (chars[index - 1] >= chars[index]) {
                    throw new IllegalArgumentException("Class characters must be strictly ascending.");
                }
            }
        }

        /**
         * Returns the class of the given characters.
         *
         * @param characters the characters, in any order, duplicates allowed
         * @return the finite class
         */
        public static CharClass of(final String characters) {
            final char[] sorted = characters.toCharArray();
            Arrays.sort(sorted);
            int count = 0;
            for (int index = 0; index < sorted.length; index++) {
                if (count == 0 || sorted[count - 1] != sorted[index]) {
                    sorted[count++] = sorted[index];
                }
            }
            return new CharClass(false, Arrays.copyOf(sorted, count));
        }

        /**
         * Returns the complement of this class.
         *
         * @return the complement
         */
        public CharClass complement() {
            return new CharClass(!this.negated, this.chars);
        }

        /**
         * Tells whether the class contains a character.
         *
         * @param character the character
         * @return {@code true} if it belongs to the class
         */
        public boolean contains(final char character) {
            return (Arrays.binarySearch(this.chars, character) >= 0) != this.negated;
        }

        @Override
        public boolean equals(final Object object) {
            return object instanceof CharClass other && this.negated == other.negated
                    && Arrays.equals(this.chars, other.chars);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(this.chars) + Boolean.hashCode(this.negated);
        }

        @Override
        public String toString() {
            return (this.negated ? "!{" : "{") + new String(this.chars) + '}';
        }
    }

    /**
     * A context condition on one neighbouring character.
     *
     * @param boundary {@code true} if the condition also holds at the word
     *                 boundary (start for a left context, end for a right one)
     * @param chars    the characters the neighbour may be, or {@code null} if only
     *                 the boundary satisfies the condition
     */
    public record Context(boolean boundary, CharClass chars) {

        /**
         * Tells whether the context holds.
         *
         * @param atBoundary {@code true} if there is no neighbouring character
         * @param neighbour  the neighbouring character, ignored at the boundary
         * @return {@code true} if the condition holds
         */
        public boolean holds(final boolean atBoundary, final char neighbour) {
            if (atBoundary) {
                return this.boundary;
            }
            return this.chars != null && this.chars.contains(neighbour);
        }
    }

    /**
     * One pass.
     *
     * @param restart   {@code true} for restart mode, {@code false} for stream mode
     * @param rules     the rules in priority order
     * @param minLength the pass leaves words shorter than this alone (a grammar
     *                  that keeps short words unchanged, as Early Modern English
     *                  does before expanding ligatures); 0 for every word
     */
    public record Pass(boolean restart, List<Rule> rules, int minLength) {

        /**
         * Validates and copies the rules.
         *
         * @param restart   {@code true} for restart mode
         * @param rules     the rules in priority order
         * @param minLength the shortest word the pass rewrites
         * @throws NullPointerException     if {@code rules} is {@code null}
         * @throws IllegalArgumentException if {@code minLength} is negative
         */
        public Pass {
            rules = List.copyOf(Objects.requireNonNull(rules, "rules"));
            if (minLength < 0) {
                throw new IllegalArgumentException("minLength must not be negative");
            }
        }

        /**
         * Creates a pass that rewrites words of every length.
         *
         * @param restart {@code true} for restart mode
         * @param rules   the rules in priority order
         */
        public Pass(final boolean restart, final List<Rule> rules) {
            this(restart, rules, 0);
        }
    }

    /**
     * One rewriting rule.
     *
     * @param left        condition on the previous output character, or
     *                    {@code null} for none
     * @param pattern     one class per input character to consume; at least one
     * @param right       condition on the input character after the pattern, or
     *                    {@code null} for none
     * @param replacement the text written instead of the consumed characters
     */
    public record Rule(Context left, List<CharClass> pattern, Context right, String replacement) {

        /**
         * Validates the rule.
         *
         * @param left        condition on the previous output character, or
         *                    {@code null}
         * @param pattern     one class per consumed character; at least one
         * @param right       condition on the following input character, or
         *                    {@code null}
         * @param replacement the replacement text
         * @throws NullPointerException     if {@code pattern} or {@code replacement}
         *                                  is {@code null}
         * @throws IllegalArgumentException if the pattern is empty
         */
        public Rule {
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(replacement, "replacement");
            if (pattern.isEmpty()) {
                throw new IllegalArgumentException("A rule must consume at least one character.");
            }
            pattern = List.copyOf(pattern);
        }

        /**
         * Returns a rule replacing a literal string without context.
         *
         * @param literal     the string to replace; must not be empty
         * @param replacement the replacement
         * @return the rule
         */
        public static Rule literal(final String literal, final String replacement) {
            final List<CharClass> classes = new ArrayList<>();
            for (char character : literal.toCharArray()) {
                classes.add(CharClass.of(String.valueOf(character)));
            }
            return new Rule(null, classes, null, replacement);
        }
    }

    /**
     * Upper bound on rewrites per character in restart mode, guarding against rule
     * sets that would rewrite the same position forever.
     */
    private static final int MAX_REWRITES_PER_CHAR = 8;

    /**
     * The passes.
     */
    private final List<Pass> passes;

    /**
     * Creates a filter.
     *
     * @param passes the passes in application order; copied
     * @throws NullPointerException if {@code passes} or a pass is {@code null}
     */
    RewriteFilter(final List<Pass> passes) {
        Objects.requireNonNull(passes, "passes");
        for (Pass pass : passes) {
            Objects.requireNonNull(pass, "pass");
        }
        this.passes = Collections.unmodifiableList(new ArrayList<>(passes));
    }

    /**
     * Returns the passes.
     *
     * @return the passes, unmodifiable
     */
    List<Pass> passes() {
        return this.passes;
    }

    /**
     * Tells whether the filter changes nothing.
     *
     * @return {@code true} if it has no rules
     */
    boolean isIdentity() {
        for (Pass pass : this.passes) {
            if (!pass.rules().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Applies the filter.
     *
     * @param word the word; must not be {@code null}
     * @return the rewritten word; the same instance if nothing changed
     */
    String apply(final String word) {
        String current = word;
        for (Pass pass : this.passes) {
            if (!pass.rules().isEmpty() && current.length() >= pass.minLength()) {
                current = pass.restart() ? applyRestart(pass.rules(), current) : applyPass(pass.rules(), current);
            }
        }
        return current;
    }

    private static String applyRestart(final List<Rule> rules, final String input) {
        StringBuilder buffer = null;
        CharSequence word = input;
        int cursor = 0;
        int budget = MAX_REWRITES_PER_CHAR * (input.length() + 1);
        while (cursor < word.length()) {
            Rule matched = null;
            for (Rule rule : rules) {
                if (matchesInBuffer(rule, word, cursor)) {
                    matched = rule;
                    break;
                }
            }
            if (matched == null) {
                cursor++;
                continue;
            }
            if (budget-- <= 0) {
                throw new UnsupportedGrammarException("Compiler rewrite budget exceeded.");
            }
            if (buffer == null) {
                buffer = new StringBuilder(input);
                word = buffer;
            }
            final int start = cursor + (consumesLeft(matched) ? 1 : 0);
            buffer.replace(start, start + matched.pattern().size(), matched.replacement());
        }
        return buffer == null ? input : buffer.toString();
    }

    private static boolean consumesLeft(final Rule rule) {
        return rule.left() != null && rule.left().chars() != null;
    }

    private static boolean matchesInBuffer(final Rule rule, final CharSequence word, final int cursor) {
        int start = cursor;
        if (rule.left() != null) {
            if (rule.left().chars() == null) {
                if (cursor != 0 || !rule.left().boundary()) {
                    return false;
                }
            } else {
                if (!rule.left().chars().contains(word.charAt(cursor))) {
                    return false;
                }
                start++;
            }
        }
        final List<CharClass> pattern = rule.pattern();
        final int end = start + pattern.size();
        if (end > word.length()) {
            return false;
        }
        for (int index = 0; index < pattern.size(); index++) {
            if (!pattern.get(index).contains(word.charAt(start + index))) {
                return false;
            }
        }
        if (rule.right() != null) {
            final boolean atEnd = end == word.length();
            return rule.right().holds(atEnd, atEnd ? '\0' : word.charAt(end));
        }
        return true;
    }

    private static String applyPass(final List<Rule> rules, final String input) {
        StringBuilder output = null;
        final int length = input.length();
        int position = 0;
        while (position < length) {
            Rule matched = null;
            for (Rule rule : rules) {
                if (matches(rule, input, position, output)) {
                    matched = rule;
                    break;
                }
            }
            if (matched == null) {
                if (output != null) {
                    output.append(input.charAt(position));
                }
                position++;
                continue;
            }
            if (output == null) {
                output = new StringBuilder(length + 8);
                output.append(input, 0, position);
            }
            output.append(matched.replacement());
            position += matched.pattern().size();
        }
        return output == null ? input : output.toString();
    }

    private static boolean matches(final Rule rule, final String input, final int position,
            final StringBuilder output) {
        final List<CharClass> pattern = rule.pattern();
        final int end = position + pattern.size();
        if (end > input.length()) {
            return false;
        }
        for (int index = 0; index < pattern.size(); index++) {
            if (!pattern.get(index).contains(input.charAt(position + index))) {
                return false;
            }
        }
        if (rule.left() != null) {
            // Until the first rewrite the output equals the input prefix.
            final int written = output == null ? position : output.length();
            final char previous = written == 0 ? '\0'
                    : output == null ? input.charAt(position - 1) : output.charAt(written - 1);
            if (!rule.left().holds(position == 0, previous)) {
                return false;
            }
        }
        if (rule.right() != null) {
            final boolean atEnd = end == input.length();
            if (!rule.right().holds(atEnd, atEnd ? '\0' : input.charAt(end))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(final Object object) {
        return object instanceof RewriteFilter other && this.passes.equals(other.passes);
    }

    @Override
    public int hashCode() {
        return this.passes.hashCode();
    }

    @Override
    public String toString() {
        return "RewriteFilter{passes=" + this.passes.size() + '}';
    }
}
