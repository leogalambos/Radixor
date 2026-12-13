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
