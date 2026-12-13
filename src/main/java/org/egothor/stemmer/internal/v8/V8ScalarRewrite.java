/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

import java.util.Arrays;
import java.util.function.LongPredicate;

import org.egothor.stemmer.internal.v8.V8RewriteFilter.CharacterClass;
import org.egothor.stemmer.internal.v8.V8RewriteFilter.Rule;

/** Immutable one-unit dispatch compiled from a context-free rewrite pass. */
final class V8ScalarRewrite {

    private static final int PAGE_BITS = Byte.SIZE;
    private static final int PAGE_SIZE = 1 << PAGE_BITS;
    private static final int MAX_RULES = 256;
    private static final int MAX_MEMBERS = 4096;
    private static final int MAX_REPLACEMENT_UNITS = 4096;
    private static final int MAX_DENSE_SPAN = 512;
    private static final long ARRAY_OVERHEAD = 32;
    private static final long OBJECT_OVERHEAD = 64;

    private final int first;
    private final char[] fixed;
    private final String[][] pages;
    private final int rewriteLimit;

    private V8ScalarRewrite(final int first, final char[] fixed, final String[][] pages, final int rewriteLimit) {
        this.first = first;
        this.fixed = fixed;
        this.pages = pages;
        this.rewriteLimit = rewriteLimit;
    }

    static V8ScalarRewrite tryCreate(final Rule[] rules, final int rewriteLimit, final LongPredicate reserveBytes) {
        if (rules.length > MAX_RULES) {
            return null;
        }
        int members = 0;
        int replacementUnits = 0;
        int first = Character.MAX_VALUE;
        int last = -1;
        boolean fixed = true;
        for (final Rule rule : rules) {
            if (rule.left().tag() != 0 || rule.right().tag() != 0 || rule.pattern().length != 1
                    || rule.pattern()[0].negated()) {
                return null;
            }
            final char[] units = rule.pattern()[0].characters();
            members += units.length;
            replacementUnits += rule.replacement().length();
            if (members > MAX_MEMBERS || replacementUnits > MAX_REPLACEMENT_UNITS) {
                return null;
            }
            if (units.length != 0) {
                first = Math.min(first, units[0]);
                last = Math.max(last, units[units.length - 1]);
            }
            fixed &= rule.replacement().length() == 1 && rule.replacement().charAt(0) != '\0';
        }
        if (last < first || (rewriteLimit != 0 && rewritesItsOwnOutput(rules))) {
            return null;
        }
        final int span = last - first + 1;
        // The owning pass is also replaced when the decoder selects this representation.
        final long overhead = 2 * OBJECT_OVERHEAD + ARRAY_OVERHEAD;
        if (fixed && span <= MAX_DENSE_SPAN) {
            if (!reserveBytes.test(overhead + (long) span * Character.BYTES)) {
                return null;
            }
            final char[] replacements = new char[span];
            for (final Rule rule : rules) {
                for (final char unit : rule.pattern()[0].characters()) {
                    if (replacements[unit - first] == '\0') {
                        replacements[unit - first] = rule.replacement().charAt(0);
                    }
                }
            }
            return new V8ScalarRewrite(first, replacements, null, rewriteLimit);
        }
        return paged(rules, first >>> PAGE_BITS, (last >>> PAGE_BITS) - (first >>> PAGE_BITS) + 1,
                rewriteLimit, overhead, reserveBytes);
    }

    private static V8ScalarRewrite paged(final Rule[] rules, final int firstPage, final int pageCount,
            final int rewriteLimit, final long overhead, final LongPredicate reserveBytes) {
        if (!reserveBytes.test(overhead + (long) pageCount * Long.BYTES)) {
            return null;
        }
        final String[][] table = new String[pageCount][];
        for (final Rule rule : rules) {
            for (final char unit : rule.pattern()[0].characters()) {
                final int page = (unit >>> PAGE_BITS) - firstPage;
                if (table[page] == null) {
                    if (!reserveBytes.test(ARRAY_OVERHEAD + (long) PAGE_SIZE * Long.BYTES)) {
                        return null;
                    }
                    table[page] = new String[PAGE_SIZE];
                }
                final int slot = unit & (PAGE_SIZE - 1);
                if (table[page][slot] == null) {
                    table[page][slot] = rule.replacement();
                }
            }
        }
        return new V8ScalarRewrite(firstPage, null, table, rewriteLimit);
    }

    private static boolean rewritesItsOwnOutput(final Rule[] rules) {
        // A restart pass visits every emitted unit, so streaming is equivalent only if none can match.
        for (final Rule rule : rules) {
            final String output = rule.replacement();
            for (int i = 0; i < output.length(); i++) {
                final char unit = output.charAt(i);
                for (final Rule candidate : rules) {
                    final CharacterClass trigger = candidate.pattern()[0];
                    if (Arrays.binarySearch(trigger.characters(), unit) >= 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    String apply(final String input, final int cap) {
        return this.fixed == null ? replaceVariable(input, cap) : replaceFixed(input);
    }

    private String replaceFixed(final String input) {
        char[] result = null;
        int remaining = this.rewriteLimit;
        for (int i = 0, length = input.length(); i < length; i++) {
            final char unit = input.charAt(i);
            final int index = unit - this.first;
            if (index >= 0 && index < this.fixed.length) {
                final char replacement = this.fixed[index];
                if (replacement != '\0' && replacement != unit) {
                    if (this.rewriteLimit != 0 && remaining-- == 0) {
                        throw V8RewriteFilter.rewriteLimitExceeded();
                    }
                    if (result == null) {
                        result = input.toCharArray();
                    }
                    result[i] = replacement;
                }
            }
        }
        return result == null ? input : new String(result);
    }

    private String replaceVariable(final String input, final int cap) {
        StringBuilder builder = null;
        int remaining = this.rewriteLimit;
        int copied = 0;
        int currentLength = input.length();
        for (int i = 0, length = input.length(); i < length; i++) {
            final char unit = input.charAt(i);
            final String replacement = replacement(unit);
            if (replacement == null || (replacement.length() == 1 && replacement.charAt(0) == unit)) {
                continue;
            }
            if (this.rewriteLimit != 0 && remaining-- == 0) {
                throw V8RewriteFilter.rewriteLimitExceeded();
            }
            currentLength += replacement.length() - 1;
            if (this.rewriteLimit != 0) {
                V8RewriteFilter.checkLength(currentLength, cap);
            }
            if (builder == null) {
                builder = new StringBuilder(Math.min(cap, length + 8));
            }
            V8RewriteFilter.checkLength(builder.length() + i - copied + replacement.length(), cap);
            builder.append(input, copied, i).append(replacement);
            copied = i + 1;
        }
        if (builder == null) {
            return input;
        }
        V8RewriteFilter.checkLength(currentLength, cap);
        builder.append(input, copied, input.length());
        return input.contentEquals(builder) ? input : builder.toString();
    }

    private String replacement(final char unit) {
        final int page = (unit >>> PAGE_BITS) - this.first;
        if (page < 0 || page >= this.pages.length) {
            return null;
        }
        final String[] replacements = this.pages[page];
        return replacements == null ? null : replacements[unit & (PAGE_SIZE - 1)];
    }
}
