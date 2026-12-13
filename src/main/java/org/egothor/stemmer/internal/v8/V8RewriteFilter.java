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

import java.util.Arrays;
import java.util.function.LongPredicate;

/** Applies ordered rewrite passes within the limits of the compiled trie. */
final class V8RewriteFilter {

    private final Pass[] passes;
    private final int lengthCap;

    /* default */ V8RewriteFilter(final Pass[] passes, final int lengthCap, final LongPredicate reserveBytes) {
        this.passes = passes;
        this.lengthCap = lengthCap;
        for (int i = 0; i < this.passes.length; i++) {
            this.passes[i] = this.passes[i].indexed(reserveBytes);
        }
    }

    /* default */ String apply(final String value) {
        checkLength(value.length(), this.lengthCap);
        String current = value;
        for (final Pass pass : this.passes) {
            if (current.length() >= pass.minimumLength) {
                if (pass.prefixOnly) {
                    current = streamPrefix(pass, current, this.lengthCap);
                } else if (pass.scalar != null) {
                    current = pass.scalar.apply(current, this.lengthCap);
                } else {
                    current = pass.rewriteLimit == 0 ? stream(pass, current, this.lengthCap)
                            : restart(pass, current, this.lengthCap);
                }
            }
        }
        return current;
    }

    private static String streamPrefix(final Pass pass, final String input, final int cap) {
        if (input.isEmpty()) {
            return input;
        }
        final Rule rule = chooseStreamRule(pass, input, 0, '\0');
        if (rule == null) {
            return input;
        }
        final int consumed = rule.pattern.length;
        final String replacement = rule.replacement;
        if (replacement.length() == consumed && input.startsWith(replacement)) {
            return input;
        }
        final int length = input.length() - consumed + replacement.length();
        checkLength(length, cap);
        if (replacement.isEmpty()) {
            return input.substring(consumed);
        }
        return new StringBuilder(length).append(replacement).append(input, consumed, input.length()).toString();
    }

    private static String stream(final Pass pass, final String input, final int cap) {
        StringBuilder builder = null;
        int offset = 0;
        while (offset < input.length()) {
            final int written = builder == null ? offset : builder.length();
            final char leftUnit = written == 0 ? '\0'
                    : builder == null ? input.charAt(written - 1) : builder.charAt(written - 1);
            final Rule matched = chooseStreamRule(pass, input, offset, leftUnit);
            if (matched == null) {
                if (builder != null) {
                    checkLength(written + 1, cap);
                    builder.append(input.charAt(offset));
                }
                offset++;
            } else {
                final int nextOffset = offset + matched.pattern.length;
                final String replacement = matched.replacement;
                if (builder == null && (replacement.length() != matched.pattern.length
                        || !input.regionMatches(offset, replacement, 0, replacement.length()))) {
                    builder = copyPrefix(input, offset, cap);
                }
                if (builder != null) {
                    checkLength(written + replacement.length(), cap);
                    builder.append(replacement);
                }
                offset = nextOffset;
            }
        }
        return unchangedOrResult(input, builder);
    }

    private static StringBuilder copyPrefix(final String input, final int offset, final int cap) {
        return new StringBuilder(Math.min(cap, input.length() + 16)).append(input, 0, offset);
    }

    private static Rule chooseStreamRule(final Pass pass, final String input, final int offset, final char left) {
        if (pass.masks != null) {
            int candidates = pass.candidates(input.charAt(offset));
            while (candidates != 0) {
                final Rule rule = pass.rules[Integer.numberOfTrailingZeros(candidates)];
                if (rule.left.matches(left, offset == 0) && rule.matches(input, offset, 1)) {
                    return rule;
                }
                candidates &= candidates - 1;
            }
            return null;
        }
        for (final Rule rule : pass.rules) {
            if (rule.left.matches(left, offset == 0) && rule.matches(input, offset, 0)) {
                return rule;
            }
        }
        return null;
    }

    private static String restart(final Pass pass, final String input, final int cap) {
        int offset = 0;
        if (pass.restartTrigger >= 0) {
            final int displacement = pass.rules[0].left.tag == 2 ? 1 : 0;
            final int first = input.indexOf(pass.restartTrigger, displacement);
            if (first < 0) {
                return input;
            }
            offset = first - displacement;
        }
        int remaining = pass.rewriteLimit;
        StringBuilder builder = null;
        CharSequence current = input;
        while (offset < current.length()) {
            final Rule rule = chooseRestartRule(pass, current, offset);
            if (rule == null) {
                offset++;
                continue;
            }
            if (remaining == 0) {
                throw rewriteLimitExceeded();
            }
            remaining--;
            checkLength(current.length() - rule.pattern.length + rule.replacement.length(), cap);
            if (builder == null) {
                builder = copyInput(input);
                current = builder;
            }
            final int start = rule.left.tag == 2 ? offset + 1 : offset;
            builder.replace(start, start + rule.pattern.length, rule.replacement);
        }
        return unchangedOrResult(input, builder);
    }

    private static StringBuilder copyInput(final String input) {
        return new StringBuilder(input);
    }

    private static Rule chooseRestartRule(final Pass pass, final CharSequence input, final int offset) {
        final char unit = input.charAt(offset);
        if (pass.masks != null) {
            int candidates = pass.candidates(unit);
            while (candidates != 0) {
                final Rule rule = pass.rules[Integer.numberOfTrailingZeros(candidates)];
                // A restart left class matches the cursor itself and is already tested by the index.
                if (rule.left.tag == 2 ? rule.matches(input, offset + 1, 0)
                        : (rule.left.tag == 0 || offset == 0) && rule.matches(input, offset, 1)) {
                    return rule;
                }
                candidates &= candidates - 1;
            }
            return null;
        }
        for (final Rule rule : pass.rules) {
            if (rule.left.matches(unit, offset == 0 && rule.left.tag == 1)
                    && rule.matches(input, rule.left.tag == 2 ? offset + 1 : offset, 0)) {
                return rule;
            }
        }
        return null;
    }

    private static String unchangedOrResult(final String original, final StringBuilder builder) {
        return builder == null || original.contentEquals(builder) ? original : builder.toString();
    }

    /* default */ static IllegalStateException rewriteLimitExceeded() {
        return new IllegalStateException("Radixor v8 restart filter exceeded its rewrite limit.");
    }

    /* default */ static void checkLength(final int length, final int cap) {
        if (length > cap) {
            throw new IllegalStateException("Radixor v8 filter exceeded its compiled length cap.");
        }
    }

    /* default */ record Pass(int minimumLength, int rewriteLimit, Rule[] rules, boolean prefixOnly, int restartTrigger,
                V8ScalarRewrite scalar, int[] masks, int maskBase, int outsideMask) {

        private static final int BOUNDARY = 1;
        private static final int MAX_INDEX_SPAN = 512;
        private static final int MIN_PREFIX_INDEX_RULES = 8;

        /* default */ Pass(final int minimumLength, final int rewriteLimit, final Rule... rules) {
            this(minimumLength, rewriteLimit, rules, rewriteLimit == 0 && onlyBoundaryRules(rules),
                    restartTrigger(rewriteLimit, rules), null, null, 0, 0);
        }

        private static int restartTrigger(final int rewriteLimit, final Rule... rules) {
            if (rewriteLimit == 0 || rules.length != 1) {
                return -1;
            }
            final CharacterClass first = rules[0].pattern[0];
            return !first.negated && first.characters.length == 1 ? first.characters[0] : -1;
        }

        private static boolean onlyBoundaryRules(final Rule... rules) {
            for (final Rule rule : rules) {
                if (rule.left.tag != BOUNDARY) {
                    return false;
                }
            }
            return true;
        }

        private Pass indexed(final LongPredicate reserveBytes) {
            if (this.prefixOnly && this.rules.length < MIN_PREFIX_INDEX_RULES) {
                return this;
            }
            if (!this.prefixOnly) {
                final V8ScalarRewrite substitution = V8ScalarRewrite.tryCreate(this.rules, this.rewriteLimit,
                        reserveBytes);
                if (substitution != null) {
                    return new Pass(this.minimumLength, this.rewriteLimit, this.rules, false, this.restartTrigger,
                            substitution, null, 0, 0);
                }
            }
            if (this.rules.length < 2 || this.rules.length > Integer.SIZE) {
                return this;
            }
            int minimum = Character.MAX_VALUE;
            int end = 0;
            int defaults = 0;
            for (int i = 0; i < this.rules.length; i++) {
                final CharacterClass filter = discriminator(this.rules[i]);
                if (filter.negated) {
                    defaults |= 1 << i;
                }
                if (filter.characters.length != 0) {
                    minimum = Math.min(minimum, filter.characters[0]);
                    end = Math.max(end, filter.characters[filter.characters.length - 1] + 1);
                }
            }
            final int base = end <= MAX_INDEX_SPAN ? 0 : minimum;
            final int span = end - base;
            if (span <= 0 || span > MAX_INDEX_SPAN || !reserveBytes.test(96L + span * Integer.BYTES)) {
                return this;
            }
            final int[] index = new int[span];
            Arrays.fill(index, defaults);
            for (int i = 0; i < this.rules.length; i++) {
                for (final char unit : discriminator(this.rules[i]).characters) {
                    index[unit - base] ^= 1 << i;
                }
            }
            return new Pass(this.minimumLength, this.rewriteLimit, this.rules, this.prefixOnly, this.restartTrigger,
                    null, index, base, defaults);
        }

        private CharacterClass discriminator(final Rule rule) {
            return this.rewriteLimit != 0 && rule.left.tag == 2 ? rule.left.characters : rule.pattern[0];
        }

        private int candidates(final char unit) {
            final int index = unit - this.maskBase;
            return index >= 0 && index < this.masks.length ? this.masks[index] : this.outsideMask;
        }
    }

    /* default */ record Rule(Context left, CharacterClass[] pattern, Context right, String replacement) {

        /* default */ boolean matches(final CharSequence input, final int start, final int firstUnchecked) {
            if (this.pattern.length > input.length() - start) {
                return false;
            }
            for (int index = firstUnchecked; index < this.pattern.length; index++) {
                if (!this.pattern[index].matches(input.charAt(start + index))) {
                    return false;
                }
            }
            final int next = start + this.pattern.length;
            final boolean boundary = next == input.length();
            return this.right.matches(boundary ? '\0' : input.charAt(next), boundary);
        }
    }

    /* default */ record Context(int tag, CharacterClass characters) {

        /* default */ boolean matches(final char unit, final boolean boundary) {
            return switch (this.tag) {
                case 0 -> true;
                case 1 -> boundary;
                case 2 -> !boundary && this.characters.matches(unit);
                case 3 -> boundary || this.characters.matches(unit);
                default -> throw new AssertionError(this.tag);
            };
        }
    }

    /* default */ record CharacterClass(boolean negated, char[] characters) {

        /* default */ boolean matches(final char unit) {
            return (Arrays.binarySearch(this.characters, unit) >= 0) != this.negated;
        }
    }
}
