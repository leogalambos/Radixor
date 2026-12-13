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

import org.egothor.stemmer.snowball.compiler.snowball.AExpr;
import org.egothor.stemmer.snowball.compiler.snowball.Among;
import org.egothor.stemmer.snowball.compiler.snowball.Cmd;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Runs a Snowball program on a word whose characters are only partly known.
 *
 * <p>The word has a fixed length; each character is described by a {@link CharSet} of the values it
 * may take. When the program tests a character against a set and the answer is the same for every
 * allowed value, the run continues; otherwise the run stops with a {@link Split} that names the
 * character and the set, and the caller re-runs the program once for each half. Repeating this until
 * no run splits enumerates every distinct behaviour of the program, which is the finite automaton the
 * trie is built from. With every character known (singleton sets) the machine is an ordinary
 * interpreter.
 *
 * <p>The semantics mirror the Snowball reference code generator and runtime (cursor saving relative to
 * the limit in backward mode, {@code replace_s} cursor adjustment, longest-match {@code find_among},
 * {@code insert}/{@code attach} cursor rules). Buffer cells are either literal characters or references
 * to an input position, so the result records which input characters were kept, moved or replaced.
 *
 * <p>An instance runs once and is not thread-safe.
 */
final class Machine {

    /**
     * Cells at or above this value refer to an input character: the one at {@link #position}, mapped by
     * the {@link CharMaps} map {@link #mapOf} (0 for none). Below it a cell is a literal character.
     */
    static final int INPUT = 0x10000;

    /** Bound on word positions in the cell encoding. */
    private static final int MAX_POSITION = 1 << 12;

    /**
     * Returns the input position a cell refers to.
     *
     * @param cell a cell at or above {@link #INPUT}
     * @return the position
     */
    static int position(int cell) {
        return (cell - INPUT) % MAX_POSITION;
    }

    /**
     * Returns the map a cell applies to its input character.
     *
     * @param cell a cell at or above {@link #INPUT}
     * @return the map id, 0 for none
     */
    static int mapOf(int cell) {
        return (cell - INPUT) / MAX_POSITION;
    }

    /**
     * Returns the character a cell holds for a given input character at its position.
     *
     * @param cell a cell at or above {@link #INPUT}
     * @param input the input character at {@link #position}
     * @return the character
     */
    char valueOf(int cell, char input) {
        int m = mapOf(cell);
        return m == 0 ? input : this.characterMaps.get(m).apply(input);
    }

    /**
     * Returns the cell for an input position under a map.
     *
     * @param position the input position
     * @param map the map id, 0 for none
     * @return the cell
     */
    static int cell(int position, int map) {
        return INPUT + map * MAX_POSITION + position;
    }

    /** Applies a map to a cell: literals are mapped now, input references remember the map. */
    private int mapCell(int cell, int map) {
        if (cell < INPUT) {
            return this.characterMaps.get(map).apply((char) cell);
        }
        int inner = mapOf(cell);
        int combined = inner == 0 ? map : this.characterMaps.register(this.characterMaps.get(map).after(this.characterMaps.get(inner)));
        return cell(position(cell), combined);
    }

    private static final int STEP_BUDGET = 5_000_000;

    /** Thrown when a character test cannot be decided under the current constraints. */
    static final class Split extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int index;
        final transient CharSet set;

        Split(int index, CharSet set) {
            super(null, null, false, false);
            this.index = index;
            this.set = set;
        }
    }

    private final Grammar grammar;
    private final CharSet[] constraint;
    private final Map<String, CharSet> groupingSets;
    private final int maxIterations;
    private final CharSet alphabet;
    private final CharMaps characterMaps;
    private int approximations;

    private int[] buf;
    private int size;
    private int cursor;
    private int limit;
    private int limitBackward;
    private int bra;
    private int ket;
    private final int[] ints;
    private final boolean[] bools;
    private final int[][] strs;
    private final int[] amongResult;
    private boolean backward;
    private int steps;
    private String currentRoutine = "?";

    /**
     * Creates a machine for one run.
     *
     * @param grammar the program
     * @param constraint the allowed values of each input character, by position from the start;
     *     its length is the word length
     * @param groupingSets the groupings as character sets
     * @param amongCount the number of among constructs in the program
     * @param maxIterations Q, the limit for explicit counts and stalled iterations
     * @param alphabet the characters a comparison of two unknown characters is split over
     */
    Machine(Grammar grammar, CharSet[] constraint, Map<String, CharSet> groupingSets, int amongCount,
            int maxIterations, CharSet alphabet, CharMaps characterMaps) {
        this.grammar = grammar;
        this.constraint = constraint;
        this.groupingSets = groupingSets;
        this.maxIterations = maxIterations;
        this.alphabet = alphabet;
        this.characterMaps = characterMaps;
        int n = constraint.length;
        this.buf = new int[n + 16];
        for (int i = 0; i < n; i++) {
            buf[i] = INPUT + i;
        }
        this.size = n;
        this.limit = n;
        this.ints = new int[grammar.integers().size()];
        this.bools = new boolean[grammar.booleans().size()];
        this.strs = new int[grammar.strings().size()][];
        Arrays.fill(strs, new int[0]);
        this.amongResult = new int[amongCount];
    }

    /**
     * The complete state of the machine between two commands, without the character constraints:
     * everything the rest of a run can depend on besides the input characters themselves. Two runs
     * that reach equal states continue identically for every word, which is what lets the explorer
     * merge them. Equality is by content.
     *
     * @param buf the buffer cells
     * @param cursor the cursor
     * @param limit the forward limit
     * @param limitBackward the backward limit
     * @param bra the slice start
     * @param ket the slice end
     * @param ints the integer variables
     * @param bools the boolean variables
     * @param strs the string variables, as cells
     * @param amongResult the results of {@code substring} commands awaiting their among
     * @param backward the direction
     */
    record State(int[] buf, int cursor, int limit, int limitBackward, int bra, int ket, int[] ints,
            boolean[] bools, int[][] strs, int[] amongResult, boolean backward) {

        @Override
        public boolean equals(Object o) {
            return o instanceof State x && cursor == x.cursor && limit == x.limit && limitBackward == x.limitBackward
                    && bra == x.bra && ket == x.ket && backward == x.backward && Arrays.equals(buf, x.buf)
                    && Arrays.equals(ints, x.ints) && Arrays.equals(bools, x.bools)
                    && Arrays.deepEquals(strs, x.strs) && Arrays.equals(amongResult, x.amongResult);
        }

        @Override
        public int hashCode() {
            int h = Arrays.hashCode(buf);
            h = 31 * h + cursor;
            h = 31 * h + limit;
            h = 31 * h + limitBackward;
            h = 31 * h + bra;
            h = 31 * h + ket;
            h = 31 * h + Arrays.hashCode(ints);
            h = 31 * h + Arrays.hashCode(bools);
            h = 31 * h + Arrays.deepHashCode(strs);
            h = 31 * h + Arrays.hashCode(amongResult);
            return 31 * h + (backward ? 1 : 0);
        }
    }

    /**
     * Captures the current state.
     *
     * @return a deep copy of the state
     */
    State state() {
        int[][] strCopy = new int[strs.length][];
        for (int i = 0; i < strs.length; i++) {
            strCopy[i] = strs[i].clone();
        }
        return new State(Arrays.copyOf(buf, size), cursor, limit, limitBackward, bra, ket, ints.clone(),
                bools.clone(), strCopy, amongResult.clone(), backward);
    }

    /**
     * Restores a state captured by {@link #state()}, possibly from another machine over the same word
     * length.
     *
     * @param st the state
     */
    void load(State st) {
        buf = Arrays.copyOf(st.buf(), st.buf().length + 16);
        size = st.buf().length;
        cursor = st.cursor();
        limit = st.limit();
        limitBackward = st.limitBackward();
        bra = st.bra();
        ket = st.ket();
        System.arraycopy(st.ints(), 0, ints, 0, ints.length);
        System.arraycopy(st.bools(), 0, bools, 0, bools.length);
        for (int i = 0; i < strs.length; i++) {
            strs[i] = st.strs()[i].clone();
        }
        System.arraycopy(st.amongResult(), 0, amongResult, 0, amongResult.length);
        backward = st.backward();
    }

    /**
     * Executes one command in the current state, as part of the given routine.
     *
     * @param c the command
     * @param routine the routine name, for messages
     * @return the command's signal
     * @throws Split if a character test cannot be decided
     * @throws LoopLimitException if a loop exceeds Q iterations
     */
    boolean step(Cmd c, String routine) {
        currentRoutine = routine;
        return exec(c);
    }

    /** Spine operations on the machine registers, used by {@link Spine}. */
    int saveCursor() {
        return save();
    }

    void restoreCursor(int saved) {
        restore(saved);
    }

    void enterBackwards() {
        limitBackward = cursor;
        cursor = limit;
        backward = true;
    }

    /**
     * Returns how much of the string lies between the cursor and the limit in the current direction,
     * the measure of progress of a {@code repeat} iteration.
     *
     * @return the remaining length
     */
    int remainingLength() {
        return remaining();
    }

    /**
     * Records the given number of stalled loop iterations, failing beyond Q.
     *
     * @param n the stalled iterations so far, including the current one
     * @param construct the loop, for the message
     * @param routine the routine containing the loop, for the message
     * @throws LoopLimitException if {@code n} exceeds Q
     */
    void countStall(int n, String construct, String routine) {
        currentRoutine = routine;
        countIteration(n, construct);
    }

    /**
     * Moves the cursor one character towards the limit, as a {@code goto}/{@code gopast} scan does after
     * a failed attempt.
     *
     * @return false, leaving the cursor alone, if the cursor is already at the limit
     */
    boolean advance() {
        if (backward ? cursor <= limitBackward : cursor >= limit) {
            return false;
        }
        cursor += backward ? -1 : 1;
        return true;
    }

    void exitBackwards(boolean ok, boolean outerMode) {
        backward = outerMode;
        if (ok) {
            cursor = limitBackward;
        }
    }

    /**
     * Returns the current buffer.
     *
     * @return a copy of the buffer cells
     */
    int[] buffer() {
        return Arrays.copyOf(buf, size);
    }

    /**
     * Returns how many comparisons of two unknown characters outside the alphabet were decided as
     * "different" in this run.
     *
     * @return the count
     */
    int approximations() {
        return approximations;
    }

    /** Where the first approximation was made, or {@code null}. */
    private String firstApproximation;

    /**
     * Describes the first approximation of this machine.
     *
     * @return the positions, words and routine, or {@code null} if there was none
     */
    String firstApproximation() {
        return firstApproximation;
    }

    /**
     * Runs an external routine from the initial state and returns the final buffer.
     *
     * @param external the external routine's name
     * @return the buffer cells after the run
     * @throws Split if a character test cannot be decided
     * @throws LoopLimitException if a loop exceeds Q iterations
     */
    int[] run(String external) {
        call(external);
        return Arrays.copyOf(buf, size);
    }

    private boolean call(String name) {
        Grammar.Routine r = grammar.routine(name);
        boolean savedMode = backward;
        String savedRoutine = currentRoutine;
        backward = r.backward();
        currentRoutine = name;
        boolean result = exec(r.body());
        backward = savedMode;
        currentRoutine = savedRoutine;
        return result;
    }

    private boolean exec(Cmd c) {
        if (++steps > STEP_BUDGET) {
            throw new CompilationLimitException("Machine step limit exceeded in routine " + currentRoutine
                    + " for words of length " + constraint.length + '.');
        }
        if ((steps & 1023) == 0 && Thread.currentThread().isInterrupted()) {
            throw new CompilationLimits.InterruptedCompilationException();
        }
        return switch (c) {
            case Cmd.Seq s -> {
                for (Cmd item : s.items()) {
                    if (!exec(item)) {
                        yield false;
                    }
                }
                yield true;
            }
            case Cmd.Or o -> execOr(o);
            case Cmd.And a -> execAnd(a);
            case Cmd.Unary u -> execUnary(u);
            case Cmd.Loop l -> execLoop(l);
            case Cmd.SetLimit s -> execSetLimit(s);
            case Cmd.Literal l -> eqCells(toCells(l.text()));
            case Cmd.StringVarTest v -> eqCells(strs[v.index()]);
            case Cmd.GroupingTest g -> grouping(groupingSets.get(g.name()), g.negated());
            case Cmd.Call k -> call(k.name());
            case Cmd.Substring s -> {
                Among among = s.among()[0];
                int r = findAmong(among);
                // Only the action of the matched entry matters to the among, so that is what is kept
                // (0: no match, 1: an entry without action, 2 + k: action k); runs that matched
                // different entries with the same action stay in the same state.
                amongResult[among.id()] = r == 0 ? 0 : among.entries().get(r - 1).action() + 2;
                yield r != 0;
            }
            case Cmd.AmongCmd a -> execAmong(a.among());
            case Cmd.Slice s -> {
                if (s.left() != backward) {
                    bra = cursor;
                } else {
                    ket = cursor;
                }
                yield true;
            }
            case Cmd.StringOp op -> execStringOp(op);
            case Cmd.SliceTo st -> {
                checkSlice();
                strs[st.var()] = Arrays.copyOfRange(buf, bra, ket);
                yield true;
            }
            case Cmd.Hop h -> hop(eval(h.distance()));
            case Cmd.ToLimit t -> {
                cursor = backward ? limitBackward : limit;
                yield true;
            }
            case Cmd.ToMark t -> {
                int m = eval(t.mark());
                if (backward ? cursor < m : cursor > m) {
                    yield false;
                }
                cursor = m;
                yield true;
            }
            case Cmd.IntAssign a -> {
                int v = eval(a.value());
                int i = a.var();
                switch (a.op()) {
                    case '=' -> ints[i] = v;
                    case '+' -> ints[i] += v;
                    case '-' -> ints[i] -= v;
                    case '*' -> ints[i] *= v;
                    default -> ints[i] /= v;
                }
                yield true;
            }
            case Cmd.Compare cmp -> compare(eval(cmp.left()), cmp.op(), eval(cmp.right()));
            case Cmd.Bool b -> switch (b.kind()) {
                case SET -> {
                    bools[b.var()] = true;
                    yield true;
                }
                case UNSET -> {
                    bools[b.var()] = false;
                    yield true;
                }
                case TEST -> bools[b.var()];
                case TEST_NOT -> !bools[b.var()];
            };
            case Cmd.Const k -> k.value();
            case Cmd.MapSlice m -> {
                checkSlice();
                if (ket - bra != 1) {
                    throw new IllegalStateException("a mapped slice must hold one character, in routine "
                            + currentRoutine);
                }
                int source = buf[bra];
                if (m.second() == 0) {
                    buf[bra] = mapCell(source, m.map());
                } else {
                    int[] two = {mapCell(source, m.map()), mapCell(source, m.second())};
                    replace(bra, ket, two);
                    ket = bra + 2;
                }
                yield true;
            }
            case Cmd.MapNext m -> {
                if (backward ? cursor <= limitBackward : cursor >= limit) {
                    yield false;
                }
                int at = backward ? cursor - 1 : cursor;
                buf[at] = mapCell(buf[at], m.map());
                cursor += backward ? -1 : 1;
                yield true;
            }
        };
    }

    private int save() {
        return backward ? limit - cursor : cursor;
    }

    private void restore(int saved) {
        cursor = backward ? limit - saved : saved;
    }

    private boolean execOr(Cmd.Or o) {
        int saved = save();
        List<Cmd> items = o.items();
        for (int i = 0; i < items.size() - 1; i++) {
            if (exec(items.get(i))) {
                return true;
            }
            restore(saved);
        }
        return exec(items.get(items.size() - 1));
    }

    private boolean execAnd(Cmd.And a) {
        int saved = save();
        List<Cmd> items = a.items();
        for (int i = 0; i < items.size() - 1; i++) {
            if (!exec(items.get(i))) {
                return false;
            }
            restore(saved);
        }
        return exec(items.get(items.size() - 1));
    }

    private boolean execUnary(Cmd.Unary u) {
        switch (u.op()) {
            case NOT -> {
                int saved = save();
                if (exec(u.body())) {
                    return false;
                }
                restore(saved);
                return true;
            }
            case TEST -> {
                int saved = save();
                if (!exec(u.body())) {
                    return false;
                }
                restore(saved);
                return true;
            }
            case TRY -> {
                int saved = save();
                if (!exec(u.body())) {
                    restore(saved);
                }
                return true;
            }
            case DO -> {
                int saved = save();
                exec(u.body());
                restore(saved);
                return true;
            }
            case FAIL -> {
                exec(u.body());
                return false;
            }
            case REPEAT -> {
                int stalled = 0;
                while (true) {
                    int saved = save();
                    int before = remaining();
                    if (!exec(u.body())) {
                        restore(saved);
                        return true;
                    }
                    if (remaining() >= before) {
                        countIteration(++stalled, "repeat");
                    }
                }
            }
            case GOTO, GOPAST -> {
                boolean isGoto = u.op() == Cmd.UnaryOp.GOTO;
                // Scans are not counted against Q: every iteration moves the cursor one character
                // towards the limit, so the word length R already bounds them (decision 2026-12-04).
                while (true) {
                    int saved = save();
                    if (exec(u.body())) {
                        if (isGoto) {
                            restore(saved);
                        }
                        return true;
                    }
                    restore(saved);
                    if (backward ? cursor <= limitBackward : cursor >= limit) {
                        return false;
                    }
                    cursor += backward ? -1 : 1;
                }
            }
            case BACKWARDS -> {
                boolean savedMode = backward;
                limitBackward = cursor;
                cursor = limit;
                backward = true;
                boolean ok = exec(u.body());
                backward = savedMode;
                if (ok) {
                    cursor = limitBackward;
                }
                return ok;
            }
            default -> throw new IllegalStateException("unknown operator " + u.op());
        }
    }

    private boolean execLoop(Cmd.Loop l) {
        int count = eval(l.count());
        if (!l.atLeast()) {
            countIteration(count, "loop " + count);
            for (int i = 0; i < count; i++) {
                if (!exec(l.body())) {
                    return false;
                }
            }
            return true;
        }
        int n = 0;
        int stalled = 0;
        while (true) {
            int saved = save();
            int before = remaining();
            if (!exec(l.body())) {
                restore(saved);
                return n >= count;
            }
            n++;
            if (remaining() >= before) {
                countIteration(++stalled, "atleast " + count);
            }
        }
    }

    /**
     * Returns how much of the string lies between the cursor and the limit in the current direction.
     *
     * <p>An iteration of {@code repeat}/{@code atleast} that decreases it, by moving the cursor or by
     * deleting ahead of it, makes progress and is not counted against Q (decision 2026-12-04): such
     * iterations are bounded by the word length, like a scan. Only iterations without progress count, and
     * since only they can lengthen the remaining string, at most Q of them keep every loop finite.
     */
    private int remaining() {
        return backward ? cursor - limitBackward : limit - cursor;
    }

    private void countIteration(int n, String construct) {
        if (n > maxIterations) {
            throw new LoopLimitException("'" + construct + "' in routine '" + currentRoutine + "' needs more than Q="
                    + maxIterations + " iterations for words of length " + constraint.length + "; raise --q");
        }
    }

    private boolean execSetLimit(Cmd.SetLimit s) {
        int saved = save();
        if (!exec(s.limiter())) {
            return false;
        }
        if (!backward) {
            int diff = limit - cursor;
            limit = cursor;
            restore(saved);
            boolean ok = exec(s.body());
            limit += diff;
            return ok;
        }
        int savedLimit = limitBackward;
        limitBackward = cursor;
        restore(saved);
        boolean ok = exec(s.body());
        limitBackward = savedLimit;
        return ok;
    }

    private boolean execAmong(Among among) {
        int action;
        if (among.boundToSubstring()) {
            // Snowball keeps the matched result if control reaches this among again without a new substring.
            int stored = amongResult[among.id()];
            if (stored == 0) {
                return false;
            }
            action = stored - 2;
        } else {
            int r = findAmong(among);
            if (r == 0) {
                return false;
            }
            action = among.entries().get(r - 1).action();
        }
        return action < 0 || exec(among.actions().get(action));
    }

    /**
     * Implements {@code find_among}/{@code find_among_b}: the longest entry that matches at the cursor
     * and whose guard (if any) succeeds.
     *
     * @return the 1-based index of the entry, or 0 if none
     */
    private int findAmong(Among among) {
        List<Among.Entry> entries = among.entries();
        Integer[] order = new Integer[entries.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, Comparator.comparingInt((Integer i) -> -entries.get(i).text().length()));
        int c = cursor;
        for (int idx : order) {
            Among.Entry e = entries.get(idx);
            int len = e.text().length();
            if (!matchesAt(c, e.text())) {
                continue;
            }
            int after = backward ? c - len : c + len;
            cursor = after;
            if (e.guard() == null) {
                return idx + 1;
            }
            if (call(e.guard())) {
                cursor = after;
                return idx + 1;
            }
        }
        return 0;
    }

    private boolean matchesAt(int c, String s) {
        int len = s.length();
        if (backward) {
            if (c - limitBackward < len) {
                return false;
            }
            for (int k = len - 1; k >= 0; k--) {
                if (!cellIs(c - len + k, s.charAt(k))) {
                    return false;
                }
            }
            return true;
        }
        if (limit - c < len) {
            return false;
        }
        for (int k = 0; k < len; k++) {
            if (!cellIs(c + k, s.charAt(k))) {
                return false;
            }
        }
        return true;
    }

    private boolean eqCells(int[] s) {
        int len = s.length;
        if (backward) {
            if (cursor - limitBackward < len) {
                return false;
            }
            for (int k = len - 1; k >= 0; k--) {
                if (!cellEquals(cursor - len + k, s[k])) {
                    return false;
                }
            }
            cursor -= len;
            return true;
        }
        if (limit - cursor < len) {
            return false;
        }
        for (int k = 0; k < len; k++) {
            if (!cellEquals(cursor + k, s[k])) {
                return false;
            }
        }
        cursor += len;
        return true;
    }

    /**
     * Compares the buffer cell at {@code pos} with {@code cell}. When both are unknown input characters
     * the run is split until one of them is a single character of the alphabet; two characters that both
     * lie outside the alphabet cannot be told apart by character classes and are taken as different,
     * which is counted as an approximation.
     */
    private boolean cellEquals(int pos, int cell) {
        if (cell < INPUT) {
            return cellIs(pos, (char) cell);
        }
        if (buf[pos] == cell) {
            return true;
        }
        int j = position(cell);
        CharSet other = constraint[j];
        if (other.isSingleton()) {
            return cellIs(pos, valueOf(cell, other.single()));
        }
        int mine = buf[pos];
        if (mine < INPUT) {
            return cellValueIn(cell, CharSet.of((char) mine));
        }
        int i = position(mine);
        CharSet own = constraint[i];
        if (mapOf(mine) == 0 && mapOf(cell) == 0 && own.isDisjoint(other)) {
            return false;
        }
        if (own.isSingleton()) {
            return cellValueIn(cell, CharSet.of(valueOf(mine, own.single())));
        }
        CharSet shared = mapOf(mine) == 0 && mapOf(cell) == 0 ? other.intersect(own) : other;
        char[] candidates = shared.intersect(alphabet).listed();
        if (candidates.length > 0) {
            throw new Split(j, CharSet.of(candidates[0]));
        }
        approximations++;
        if (firstApproximation == null) {
            firstApproximation = "positions " + i + " and " + j + " in routine '" + currentRoutine + "'";
        }
        return false;
    }

    private boolean cellIs(int pos, char ch) {
        return cellIn(pos, CharSet.of(ch));
    }

    private boolean cellIn(int pos, CharSet set) {
        return cellValueIn(buf[pos], set);
    }

    /** Tests the character a cell holds, splitting the run on its input position if undecided. */
    private boolean cellValueIn(int cell, CharSet set) {
        if (cell < INPUT) {
            return set.contains(cell);
        }
        int index = position(cell);
        int map = mapOf(cell);
        CharSet inputs = map == 0 ? set : this.characterMaps.get(map).preimage(set);
        CharSet allowed = constraint[index];
        if (inputs.containsAll(allowed)) {
            return true;
        }
        if (inputs.isDisjoint(allowed)) {
            return false;
        }
        throw new Split(index, inputs);
    }

    private boolean grouping(CharSet g, boolean negated) {
        if (backward) {
            if (cursor <= limitBackward || cellIn(cursor - 1, g) == negated) {
                return false;
            }
            cursor--;
            return true;
        }
        if (cursor >= limit || cellIn(cursor, g) == negated) {
            return false;
        }
        cursor++;
        return true;
    }

    private boolean hop(int n) {
        if (n < 0) {
            return false;
        }
        if (n > (backward ? cursor - limitBackward : limit - cursor)) {
            return false;
        }
        cursor = backward ? cursor - n : cursor + n;
        return true;
    }

    private boolean compare(int a, String op, int b) {
        return switch (op) {
            case "==" -> a == b;
            case "!=" -> a != b;
            case "<" -> a < b;
            case "<=" -> a <= b;
            case ">" -> a > b;
            default -> a >= b;
        };
    }

    private int eval(AExpr e) {
        return switch (e) {
            case AExpr.Num n -> n.value();
            case AExpr.IntVar v -> ints[v.index()];
            case AExpr.Cursor c -> cursor;
            case AExpr.Limit l -> backward ? limitBackward : limit;
            case AExpr.Size s -> size;
            case AExpr.SizeOf s -> strs[s.index()].length;
            case AExpr.Neg n -> -eval(n.operand());
            case AExpr.Bin b -> {
                int x = eval(b.left());
                int y = eval(b.right());
                yield switch (b.op()) {
                    case '+' -> x + y;
                    case '-' -> x - y;
                    case '*' -> x * y;
                    default -> x / y;
                };
            }
        };
    }

    private boolean execStringOp(Cmd.StringOp op) {
        int[] s = op.literal() != null ? toCells(op.literal()) : strs[op.var()];
        switch (op.op()) {
            case SLICE_FROM -> {
                checkSlice();
                replace(bra, ket, s);
                ket = bra + s.length;
            }
            case INSERT, ATTACH -> {
                boolean keepCursor = op.op() == Cmd.StringOpKind.ATTACH;
                if (backward) {
                    keepCursor = !keepCursor;
                }
                int c = cursor;
                insert(cursor, cursor, s);
                if (keepCursor) {
                    cursor = c;
                }
            }
            case ASSIGN -> {
                if (backward) {
                    insert(limitBackward, cursor, s);
                } else {
                    int c = cursor;
                    insert(cursor, limit, s);
                    cursor = c;
                }
            }
            default -> throw new IllegalStateException("unknown string operation " + op.op());
        }
        return true;
    }

    private void checkSlice() {
        if (bra < 0 || bra > ket || ket > limit || limit > size) {
            throw new IllegalStateException("invalid slice [" + bra + "," + ket + ") in routine " + currentRoutine);
        }
    }

    private int replace(int from, int to, int[] s) {
        int adjustment = s.length - (to - from);
        final long expanded = (long) size + adjustment;
        if (expanded > V8Encoder.MAX_OUTPUT_LENGTH) {
            throw new CompilationLimitException("The machine buffer exceeds the v8 length limit in routine "
                    + currentRoutine + " for words of length " + constraint.length + '.');
        }
        final int newSize = (int) expanded;
        if (newSize > buf.length) {
            buf = Arrays.copyOf(buf, newSize + 16);
        }
        if (adjustment != 0 && to < size) {
            System.arraycopy(buf, to, buf, from + s.length, size - to);
        }
        System.arraycopy(s, 0, buf, from, s.length);
        size = newSize;
        limit += adjustment;
        if (cursor >= to) {
            cursor += adjustment;
        } else if (cursor > from) {
            cursor = from;
        }
        return adjustment;
    }

    private void insert(int from, int to, int[] s) {
        int adjustment = replace(from, to, s);
        if (from <= bra) {
            bra += adjustment;
        }
        if (from <= ket) {
            ket += adjustment;
        }
    }

    private static int[] toCells(String s) {
        int[] cells = new int[s.length()];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = s.charAt(i);
        }
        return cells;
    }

}
