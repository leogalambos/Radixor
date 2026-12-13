/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

import java.util.List;

/**
 * An {@code among} construct: a list of strings, each mapped to an action.
 *
 * <p>When a {@code substring} command precedes the {@code among} in the same routine, the
 * substring performs the matching and the among only dispatches; otherwise the among matches
 * by itself. Either way the longest matching string wins, and a string with a guard routine is
 * selected only if the routine succeeds (Snowball manual, section "among").
 *
 * @param id a grammar-wide unique number, used to store the result of a {@code substring}
 * @param entries the strings, in source order
 * @param actions the actions; {@link Entry#action()} indexes this list
 * @param boundToSubstring {@code true} if a preceding {@code substring} does the matching
 */
public record Among(int id, List<Entry> entries, List<Cmd> actions, boolean boundToSubstring) {

    /**
     * One string of an among.
     *
     * @param text the string to match
     * @param guard the routine that must succeed after the match, or {@code null}
     * @param action the index into {@link Among#actions()}, or {@code -1} for no action
     */
    public record Entry(String text, String guard, int action) { }
}
