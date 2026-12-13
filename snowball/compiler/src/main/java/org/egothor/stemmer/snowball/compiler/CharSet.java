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

import java.util.Arrays;

/**
 * An immutable set of UTF-16 characters that is either finite or co-finite.
 *
 * <p>A co-finite set ("every character except ...") is needed because a Snowball grammar only ever
 * names finitely many characters, yet the trie must also decide words containing characters the
 * grammar never mentions. Every set operation is closed over this representation, so the universe
 * {@link #ALL} and complements are exact. Instances are immutable and thread-safe.
 */
final class CharSet {

    /** The set of every character. */
    public static final CharSet ALL = new CharSet(true, new char[0]);

    /** The empty set. */
    public static final CharSet EMPTY = new CharSet(false, new char[0]);

    private final boolean negated;
    private final char[] chars;

    private CharSet(final boolean negated, final char[] sortedUnique) {
        this.negated = sortedUnique.length == 65_536 ? !negated : negated;
        this.chars = sortedUnique.length == 65_536 ? new char[0] : sortedUnique;
    }

    /**
     * Returns the finite set of the characters of {@code s}.
     *
     * @param s the characters; must not be {@code null}, duplicates are ignored
     * @return the set, never {@code null}
     */
    public static CharSet of(CharSequence s) {
        char[] a = new char[s.length()];
        for (int i = 0; i < a.length; i++) {
            a[i] = s.charAt(i);
        }
        return new CharSet(false, normalise(a));
    }

    /**
     * Returns the singleton set of {@code c}.
     *
     * @param c the character
     * @return the singleton set
     */
    public static CharSet of(char c) {
        return new CharSet(false, new char[] {c});
    }

    /**
     * Parses the canonical form produced by {@link #toString()}.
     *
     * @param text {@code {chars}} or {@code !{chars}}; must not be {@code null}
     * @return the set
     * @throws IllegalArgumentException if the text is not in canonical form
     */
    public static CharSet parse(String text) {
        boolean neg = text.startsWith("!{");
        if (!(neg || text.startsWith("{")) || !text.endsWith("}") || text.length() < (neg ? 3 : 2)) {
            throw new IllegalArgumentException("not a character set: " + text);
        }
        CharSet s = of(text.substring(neg ? 2 : 1, text.length() - 1));
        return neg ? s.complement() : s;
    }

    private static char[] normalise(char[] a) {
        char[] b = a.clone();
        Arrays.sort(b);
        int n = 0;
        for (int i = 0; i < b.length; i++) {
            if (n == 0 || b[n - 1] != b[i]) {
                b[n++] = b[i];
            }
        }
        return Arrays.copyOf(b, n);
    }

    /**
     * Tells whether {@code c} belongs to this set.
     *
     * @param c the character
     * @return {@code true} if it belongs
     */
    public boolean contains(int c) {
        return c >= 0 && c <= Character.MAX_VALUE && (Arrays.binarySearch(chars, (char) c) >= 0) != negated;
    }

    /**
     * Returns the complement of this set.
     *
     * @return the complement
     */
    public CharSet complement() {
        return new CharSet(!negated, chars);
    }

    /**
     * Returns the intersection of this set and {@code other}.
     *
     * @param other the other set; must not be {@code null}
     * @return the intersection
     */
    public CharSet intersect(CharSet other) {
        if (other == this || other.isAll() || isEmpty()) {
            return this;
        }
        if (isAll() || other.isEmpty()) {
            return other;
        }
        if (!negated && !other.negated) {
            return new CharSet(false, intersectArrays(chars, other.chars));
        }
        if (!negated) {
            return new CharSet(false, subtractArrays(chars, other.chars));
        }
        if (!other.negated) {
            return new CharSet(false, subtractArrays(other.chars, chars));
        }
        return new CharSet(true, unionArrays(chars, other.chars));
    }

    /**
     * Returns the union of this set and {@code other}.
     *
     * @param other the other set; must not be {@code null}
     * @return the union
     */
    public CharSet union(CharSet other) {
        if (other == this || other.isEmpty() || isAll()) {
            return this;
        }
        if (isEmpty() || other.isAll()) {
            return other;
        }
        if (!negated && !other.negated) {
            return new CharSet(false, unionArrays(chars, other.chars));
        }
        if (negated && other.negated) {
            return new CharSet(true, intersectArrays(chars, other.chars));
        }
        // A co-finite set united with a finite one excludes what the finite one does not add back.
        return negated ? new CharSet(true, subtractArrays(chars, other.chars))
                : new CharSet(true, subtractArrays(other.chars, chars));
    }

    /**
     * Returns the characters of this set that are not in {@code other}.
     *
     * @param other the set to remove; must not be {@code null}
     * @return the difference
     */
    public CharSet minus(CharSet other) {
        return intersect(other.complement());
    }

    /**
     * Tells whether the set has no members.
     *
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return !negated && chars.length == 0;
    }

    /**
     * Tells whether the set is the universe.
     *
     * @return {@code true} if it contains every character
     */
    public boolean isAll() {
        return negated && chars.length == 0;
    }

    /**
     * Tells whether the set is finite.
     *
     * @return {@code true} if finite
     */
    public boolean isFinite() {
        return !negated;
    }

    /**
     * Tells whether the set has exactly one member.
     *
     * @return {@code true} for a singleton
     */
    public boolean isSingleton() {
        return !negated && chars.length == 1;
    }

    /**
     * Returns the only member of a singleton set.
     *
     * @return the member
     * @throws IllegalStateException if the set is not a singleton
     */
    public char single() {
        if (!isSingleton()) {
            throw new IllegalStateException("not a singleton: " + this);
        }
        return chars[0];
    }

    /**
     * Returns the listed characters: the members of a finite set, or the excluded characters of a
     * co-finite set.
     *
     * @return a copy of the listed characters in ascending order
     */
    public char[] listed() {
        return chars.clone();
    }

    /**
     * Tells whether every member of {@code other} is in this set.
     *
     * @param other the candidate subset; must not be {@code null}
     * @return {@code true} if {@code other} is a subset of this set
     */
    public boolean containsAll(CharSet other) {
        if (negated) {
            // other must avoid every excluded character: a finite other shares none, a co-finite other
            // excludes all of them too.
            return other.negated ? subset(chars, other.chars) : disjoint(chars, other.chars);
        }
        return other.negated ? coversAlphabet(chars, other.chars) : subset(other.chars, chars);
    }

    /**
     * Tells whether this set and {@code other} have no common member.
     *
     * @param other the other set; must not be {@code null}
     * @return {@code true} if disjoint
     */
    public boolean isDisjoint(CharSet other) {
        if (!negated && !other.negated) {
            return disjoint(chars, other.chars);
        }
        if (!negated) {
            return subset(chars, other.chars);
        }
        if (!other.negated) {
            return subset(other.chars, chars);
        }
        return coversAlphabet(chars, other.chars);
    }

    private static boolean coversAlphabet(final char[] left, final char[] right) {
        return left.length + right.length >= 65_536 && unionArrays(left, right).length == 65_536;
    }

    /** Tells whether every character of {@code a} is in {@code b}; both ascending. */
    private static boolean subset(char[] a, char[] b) {
        if (a.length > b.length) {
            return false;
        }
        if (a.length == 1) {
            return Arrays.binarySearch(b, a[0]) >= 0;
        }
        int j = 0;
        for (char c : a) {
            while (j < b.length && b[j] < c) {
                j++;
            }
            if (j >= b.length || b[j] != c) {
                return false;
            }
        }
        return true;
    }

    /** Tells whether {@code a} and {@code b} share no character; both ascending. */
    private static boolean disjoint(char[] a, char[] b) {
        if (a.length == 1) {
            return Arrays.binarySearch(b, a[0]) < 0;
        }
        if (b.length == 1) {
            return Arrays.binarySearch(a, b[0]) < 0;
        }
        int i = 0;
        int j = 0;
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                return false;
            }
            if (a[i] < b[j]) {
                i++;
            } else {
                j++;
            }
        }
        return true;
    }

    /**
     * Orders sets from the most specific to the least: finite sets by ascending size, then
     * co-finite sets by descending number of excluded characters, ties broken by content.
     *
     * @param other the set to compare with; must not be {@code null}
     * @return a negative number if this set is more specific, zero if equal, positive otherwise
     */
    public int compareSpecificity(CharSet other) {
        if (negated != other.negated) {
            return negated ? 1 : -1;
        }
        int bySize = negated ? Integer.compare(other.chars.length, chars.length)
                : Integer.compare(chars.length, other.chars.length);
        return bySize != 0 ? bySize : Arrays.compare(chars, other.chars);
    }

    private static char[] intersectArrays(char[] a, char[] b) {
        char[] r = new char[Math.min(a.length, b.length)];
        int i = 0;
        int j = 0;
        int n = 0;
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                r[n++] = a[i];
                i++;
                j++;
            } else if (a[i] < b[j]) {
                i++;
            } else {
                j++;
            }
        }
        return Arrays.copyOf(r, n);
    }

    private static char[] subtractArrays(char[] a, char[] b) {
        char[] r = new char[a.length];
        int j = 0;
        int n = 0;
        for (char c : a) {
            while (j < b.length && b[j] < c) {
                j++;
            }
            if (j >= b.length || b[j] != c) {
                r[n++] = c;
            }
        }
        return Arrays.copyOf(r, n);
    }

    private static char[] unionArrays(char[] a, char[] b) {
        char[] r = new char[a.length + b.length];
        int i = 0;
        int j = 0;
        int n = 0;
        while (i < a.length || j < b.length) {
            if (j >= b.length || i < a.length && a[i] < b[j]) {
                r[n++] = a[i++];
            } else if (i >= a.length || b[j] < a[i]) {
                r[n++] = b[j++];
            } else {
                r[n++] = a[i++];
                j++;
            }
        }
        return n == r.length ? r : Arrays.copyOf(r, n);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof CharSet other && negated == other.negated && Arrays.equals(chars, other.chars);
    }

    int listedSize() {
        return this.chars.length;
    }

    private int hash;

    @Override
    public int hashCode() {
        int h = hash;
        if (h == 0) {
            h = Arrays.hashCode(chars) * 31 + (negated ? 1 : 0);
            h = h == 0 ? 1 : h;
            hash = h;
        }
        return hash;
    }

    /**
     * Returns a canonical text form: {@code {abc}} for a finite set, {@code !{abc}} for a co-finite one.
     *
     * @return the canonical form, equal for equal sets
     */
    @Override
    public String toString() {
        return (negated ? "!{" : "{") + new String(chars) + "}";
    }
}
