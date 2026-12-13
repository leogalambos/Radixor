/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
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
