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
package org.egothor.stemmer.snowball.compiler.snowball;

import java.util.List;
import java.util.Map;

/**
 * A parsed Snowball program.
 *
 * @param routines the routines and externals by name, each with its body and direction
 * @param externals the names declared as {@code externals}, in declaration order
 * @param groupings the groupings by name, as strings of their member characters
 * @param integers the integer variable names; a variable's index is its position
 * @param booleans the boolean variable names; a variable's index is its position
 * @param strings the string variable names; a variable's index is its position
 * @param literalChars every character that occurs in a literal, grouping or stringdef of the program
 */
public record Grammar(Map<String, Routine> routines, List<String> externals, Map<String, String> groupings,
        List<String> integers, List<String> booleans, List<String> strings, String literalChars) {

    /**
     * A routine or external definition.
     *
     * @param name the name
     * @param body the body
     * @param backward {@code true} if defined inside {@code backwardmode}
     */
    public record Routine(String name, Cmd body, boolean backward) { }

    /**
     * Returns the routine of the given name.
     *
     * @param name the name
     * @return the routine
     * @throws IllegalArgumentException if no such routine is defined
     */
    public Routine routine(String name) {
        Routine r = routines.get(name);
        if (r == null) {
            throw new IllegalArgumentException("undefined routine: " + name);
        }
        return r;
    }
}
