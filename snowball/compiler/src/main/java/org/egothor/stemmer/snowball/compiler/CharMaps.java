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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Character maps that buffer cells may refer to: a cell can stand for "the input character at position i,
 * mapped by M" instead of a literal, so that runs whose characters were rewritten by the same map stay in
 * one machine state. A map changes finitely many characters and leaves every other character alone.
 *
 * <p>Maps are registered once and identified by a small positive number; the registry is scoped to one compilation, and equal maps get the same number.
 */
final class CharMaps {

    /**
     * A character map.
     *
     * @param from the changed characters, ascending
     * @param to their images
     */
    record CharMap(char[] from, char[] to) {

        /**
         * Builds a map from character pairs, dropping pairs that map a character to itself.
         *
         * @param pairs the map
         * @return the map
         */
        static CharMap of(Map<Character, Character> pairs) {
            TreeMap<Character, Character> changed = new TreeMap<>();
            pairs.forEach((k, v) -> {
                if (!k.equals(v)) {
                    changed.put(k, v);
                }
            });
            char[] f = new char[changed.size()];
            char[] t = new char[changed.size()];
            int i = 0;
            for (Map.Entry<Character, Character> e : changed.entrySet()) {
                f[i] = e.getKey();
                t[i++] = e.getValue();
            }
            return new CharMap(f, t);
        }

        /**
         * Maps a character.
         *
         * @param c the character
         * @return its image
         */
        char apply(char c) {
            int k = Arrays.binarySearch(from, c);
            return k >= 0 ? to[k] : c;
        }

        /**
         * Returns the characters the map changes.
         *
         * @return the domain of change
         */
        CharSet changed() {
            return CharSet.of(new String(from));
        }

        /**
         * Returns the characters whose image lies in a set.
         *
         * @param set the set of images
         * @return the preimage
         */
        CharSet preimage(CharSet set) {
            CharSet result = set.minus(changed());
            StringBuilder extra = new StringBuilder();
            for (int k = 0; k < from.length; k++) {
                if (set.contains(to[k])) {
                    extra.append(from[k]);
                }
            }
            return extra.isEmpty() ? result : result.union(CharSet.of(extra));
        }

        /**
         * Returns the map that applies {@code inner} first and then this map.
         *
         * @param inner the first map
         * @return the composition
         */
        CharMap after(CharMap inner) {
            Map<Character, Character> pairs = new HashMap<>();
            for (char c : from) {
                pairs.put(c, apply(c));
            }
            for (char c : inner.from) {
                pairs.put(c, apply(inner.apply(c)));
            }
            return of(pairs);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CharMap m && Arrays.equals(from, m.from) && Arrays.equals(to, m.to);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(from) * 31 + Arrays.hashCode(to);
        }
    }

    private final List<CharMap> maps = new ArrayList<>();
    private final Map<CharMap, Integer> ids = new HashMap<>();

    CharMaps() {
    }

    /**
     * Returns the number of a map, registering it if needed.
     *
     * @param map the map
     * @return its number, at least 1
     */
    int register(CharMap map) {
        Integer id = this.ids.get(map);
        if (id == null) {
            if (this.maps.size() >= 16_384) {
                throw new CompilationLimitException("Too many symbolic character maps.");
            }
            this.maps.add(map);
            id = this.maps.size();
            this.ids.put(map, id);
        }
        return id;
    }

    /**
     * Returns a registered map.
     *
     * @param id its number
     * @return the map
     */
    CharMap get(int id) {
        return this.maps.get(id - 1);
    }
}
