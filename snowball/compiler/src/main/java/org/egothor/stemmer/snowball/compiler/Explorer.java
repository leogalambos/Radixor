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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.egothor.stemmer.snowball.compiler.snowball.AExpr;
import org.egothor.stemmer.snowball.compiler.snowball.Among;
import org.egothor.stemmer.snowball.compiler.snowball.Cmd;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;

/**
 * Interprets an unmodified Snowball program symbolically for every word of one
 * length. Runs at a common instruction and identical machine state share an
 * exact union of their input sets in a multi-valued decision diagram.
 */
final class Explorer {
    private final Grammar grammar;
    private final String external;
    private final int maxIterations;
    private final CompilationLimits limits;
    private final CompilationLimits.Budget budget;
    private final Map<String, CharSet> groupingSets = new HashMap<>();
    private final int amongCount;
    private final CharSet alphabet;
    private final SymbolicPatch patches = new SymbolicPatch();
    private final CharMaps characterMaps;
    private Spine spine;
    private long states;
    private long approximations;
    private String firstApproximation;
    private int maxResultLength;
    private int currentLength;
    private int currentPc;
    private Spine.Instr currentInstruction;

    Explorer(final Grammar grammar, final String external, final int maxIterations, final CompilationLimits limits,
            final CompilationLimits.Budget budget) {
        this(grammar, external, maxIterations, limits, budget, new CharMaps());
    }

    Explorer(final Grammar grammar, final String external, final int maxIterations, final CompilationLimits limits,
            final CompilationLimits.Budget budget, final CharMaps characterMaps) {
        this.grammar = grammar;
        this.external = external;
        this.maxIterations = maxIterations;
        this.limits = limits;
        this.budget = budget;
        this.characterMaps = characterMaps;
        this.alphabet = CharSet.of(defaultAlphabet(grammar.literalChars(), ""));
        this.amongCount = countAmongs(grammar);
        this.grammar.groupings().forEach((name, members) -> this.groupingSets.put(name, CharSet.of(members)));
    }

    /** The disjoint symbolic input sets ending in each terminal action. */
    record PatchSets(Map<TerminalAction, Mdd.Node> byPatch) { }

    private int rawLength = Integer.MAX_VALUE;
    private List<String> lengthening = List.of();
    private int growth = 1;

    /**
     * Restricts words longer than any raw word to those an input filter can produce from one: words
     * that hold enough replacements of its lengthening rules (see {@link FilterReach}).
     *
     * @param r the longest raw word
     * @param texts the replacements of the lengthening rules
     * @param maxGrowth the most characters one rule adds
     */
    void restrictLongWords(int r, List<String> texts, int maxGrowth) {
        rawLength = r;
        lengthening = List.copyOf(texts);
        growth = Math.max(1, maxGrowth);
    }

    /** What the output filter makes of each character it changes, see {@link #deferMaps}. */
    private Map<Character, String> deferredOutput = Map.of();
    private CharSet deferredDomain = CharSet.EMPTY;

    /**
     * Leaves character maps to an output filter that rewrites each character of the stem as given. A
     * stem cell holding a mapped input character then keeps the input character when the filter turns
     * it into what the cell holds, so patches need not spell out mapped characters, which would split
     * the words by where they have them.
     *
     * @param output each changed character and its replacement; empty to defer nothing
     */
    void deferMaps(Map<Character, String> output) {
        deferredOutput = Map.copyOf(output);
        StringBuilder d = new StringBuilder();
        output.keySet().forEach(d::append);
        deferredDomain = d.isEmpty() ? CharSet.EMPTY : CharSet.of(d);
    }

    /** Thrown when deferring a map to the output filter would not be exact. */
    static final class DeferralException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        DeferralException(String message) {
            super(message);
        }
    }

    int maxResultLength() {
        return this.maxResultLength;
    }

    String firstApproximation() {
        return this.firstApproximation;
    }

    long approximations() {
        return this.approximations;
    }

    String location() {
        if (this.currentInstruction == null) {
            return "preparing " + this.external + " at length " + this.currentLength;
        }
        return "word length " + this.currentLength + ", routine " + this.currentInstruction.routine()
                + ", instruction " + this.currentPc + " (" + this.currentInstruction.op() + ')';
    }

    PatchSets patchSets(final int length) {
        this.currentLength = length;
        this.currentInstruction = null;
        this.states = 0;
        if (this.spine == null) {
            if (this.grammar.routine(this.external).backward()) {
                throw new UnsupportedGrammarException("The selected external must run forwards.");
            }
            final Spine compiled = Spine.compile(this.grammar, this.external);
            compiled.requireStatelessEntry(this.external);
            this.spine = compiled;
        }
        final List<Spine.Instr> code = this.spine.code();
        final Mdd mdd = new Mdd(length, this.limits.maxMddNodes());
        final TreeMap<Integer, Map<VmState, Mdd.Node>> buckets = new TreeMap<>();
        final CharSet[] all = new CharSet[length];
        Arrays.fill(all, CharSet.ALL);
        final Mdd.Node startWords = length > this.rawLength && !this.lengthening.isEmpty()
                ? FilterReach.longWords(mdd, this.lengthening, (length - this.rawLength + this.growth - 1) / this.growth)
                : mdd.cube(all);
        if (startWords == null) {
            return new PatchSets(Map.of());
        }
        add(mdd, buckets, 0, new VmState(machine(all).state(), new int[this.spine.slots()], true), startWords);
        final Map<TerminalAction, Mdd.Node> byPatch = new LinkedHashMap<>();
        while (!buckets.isEmpty()) {
            final Map.Entry<Integer, Map<VmState, Mdd.Node>> current = buckets.pollFirstEntry();
            this.currentPc = current.getKey();
            this.currentInstruction = code.get(this.currentPc);
            final Map<VmState, Mdd.Node> active = current.getValue();
            final Iterator<Map.Entry<VmState, Mdd.Node>> remaining = active.entrySet().iterator();
            while (remaining.hasNext()) {
                final Map.Entry<VmState, Mdd.Node> run = remaining.next();
                remaining.remove();
                countState();
                step(mdd, this.currentPc, this.currentInstruction, run.getKey(), run.getValue(), buckets, byPatch,
                        active.values(), startWords);
                collectIfDue(mdd, buckets, byPatch, active.values(), List.of(), startWords);
            }
        }
        Mdd.Node covered = null;
        for (Mdd.Node outcome : byPatch.values()) {
            covered = mdd.union(covered, outcome);
        }
        if (covered != startWords) {
            throw new IllegalStateException("Symbolic exploration lost input coverage at length " + length + '.');
        }
        return new PatchSets(Map.copyOf(byPatch));
    }

    private static void collectIfDue(final Mdd mdd, final Map<Integer, Map<VmState, Mdd.Node>> buckets,
            final Map<TerminalAction, Mdd.Node> byPatch, final Collection<Mdd.Node> active,
            final Collection<Mdd.Node> work, final Mdd.Node startWords) {
        if (mdd.needsCollection()) {
            // Consumed entries no longer pin word sets, but every unprocessed root must stay canonical.
            final List<Mdd.Node> roots = new ArrayList<>(byPatch.values());
            roots.add(startWords);
            roots.addAll(active);
            roots.addAll(work);
            buckets.values().forEach(bucket -> roots.addAll(bucket.values()));
            mdd.collect(roots);
        }
    }

    private void countState() {
        if (this.limits.maxStates() != 0 && this.states >= this.limits.maxStates()) {
            throw new CompilationLimitException("The symbolic state limit was exceeded at " + location() + '.');
        }
        this.states++;
        if (Thread.currentThread().isInterrupted() || this.budget.timeExpired()) {
            this.budget.checkTime(location());
        }
    }

    private void checkApproximation(final Machine machine) {
        if (machine.approximations() == 0) {
            return;
        }
        this.approximations += machine.approximations();
        if (this.firstApproximation == null) {
            this.firstApproximation = machine.firstApproximation() + " at " + location();
        }
        if (!this.limits.diagnoseApproximation()) {
            throw new UnsupportedGrammarException("Cannot prove a character equality at " + this.firstApproximation
                    + '.');
        }
    }

    private Machine machine(final CharSet[] constraints) {
        return new Machine(this.grammar, constraints, this.groupingSets, this.amongCount, this.maxIterations,
                this.alphabet, this.characterMaps);
    }

    /** The spine state of a suspended run: machine state, saved cursors and the signal register. */
    private record VmState(Machine.State machine, int[] slots, boolean signal) {
        @Override
        public boolean equals(Object o) {
            return o instanceof VmState v && signal == v.signal && machine.equals(v.machine)
                    && Arrays.equals(slots, v.slots);
        }

        @Override
        public int hashCode() {
            return (machine.hashCode() * 31 + Arrays.hashCode(slots)) * 2 + (signal ? 1 : 0);
        }
    }

    /** Queues a run at an instruction, forgetting registers the code from there on cannot read. */
    private void add(Mdd mdd, TreeMap<Integer, Map<VmState, Mdd.Node>> buckets, int pc, VmState state,
            Mdd.Node words) {
        int[] slots = spine.canonicalSlots(pc, state.slots());
        boolean signal = state.signal() && spine.signalLive(pc);
        Machine.State machine = canonicalMachine(pc, state.machine());
        if (slots != state.slots() || signal != state.signal() || machine != state.machine()) {
            state = new VmState(machine, slots, signal);
        }
        buckets.computeIfAbsent(pc, k -> new HashMap<>()).merge(state, words, mdd::union);
    }

    /**
     * Forgets the parts of a machine state the rest of the code cannot observe: grammar variables that
     * are dead there, and at the end everything but the buffer, which alone determines the patch.
     */
    private Machine.State canonicalMachine(int pc, Machine.State m) {
        if (spine.code().get(pc).op() == Spine.Op.END) {
            return new Machine.State(m.buf(), 0, 0, 0, 0, 0, new int[m.ints().length],
                    new boolean[m.bools().length], emptyStrings(m.strs()), new int[m.amongResult().length], false);
        }
        BitSet live = spine.liveVariables(pc);
        int ni = m.ints().length;
        int nb = m.bools().length;
        int[] ints = m.ints();
        boolean[] bools = m.bools();
        int[][] strs = m.strs();
        for (int i = 0; i < ni; i++) {
            if (ints[i] != 0 && !live.get(i)) {
                ints = ints == m.ints() ? ints.clone() : ints;
                ints[i] = 0;
            }
        }
        for (int i = 0; i < nb; i++) {
            if (bools[i] && !live.get(ni + i)) {
                bools = bools == m.bools() ? bools.clone() : bools;
                bools[i] = false;
            }
        }
        for (int i = 0; i < strs.length; i++) {
            if (strs[i].length != 0 && !live.get(ni + nb + i)) {
                strs = strs == m.strs() ? strs.clone() : strs;
                strs[i] = new int[0];
            }
        }
        int[] among = m.amongResult();
        int base = ni + nb + strs.length;
        for (int i = 0; i < among.length; i++) {
            if (among[i] != 0 && !live.get(base + i)) {
                among = among == m.amongResult() ? among.clone() : among;
                among[i] = 0;
            }
        }
        if (ints == m.ints() && bools == m.bools() && strs == m.strs() && among == m.amongResult()) {
            return m;
        }
        return new Machine.State(m.buf(), m.cursor(), m.limit(), m.limitBackward(), m.bra(), m.ket(), ints, bools,
                strs, among, m.backward());
    }

    private static int[][] emptyStrings(int[][] strs) {
        int[][] out = new int[strs.length][];
        Arrays.fill(out, new int[0]);
        return out;
    }

    private void step(Mdd mdd, int pc, Spine.Instr instr, VmState st, Mdd.Node words,
            TreeMap<Integer, Map<VmState, Mdd.Node>> buckets, Map<TerminalAction, Mdd.Node> byPatch,
            Collection<Mdd.Node> active, Mdd.Node startWords) {
        switch (instr.op()) {
            case EXEC -> {
                // The machine sees the smallest product containing the words; a test it cannot decide
                // there splits the set, and each part runs again.
                Deque<Mdd.Node> work = new ArrayDeque<>();
                work.push(words);
                while (!work.isEmpty()) {
                    Mdd.Node part = work.pop();
                    if (Thread.currentThread().isInterrupted() || this.budget.timeExpired()) {
                        this.budget.checkTime(location());
                    }
                    Machine m = machine(mdd.projection(part));
                    m.load(st.machine());
                    try {
                        boolean signal = m.step(instr.cmd(), instr.routine());
                        checkApproximation(m);
                        add(mdd, buckets, pc + 1, new VmState(m.state(), st.slots(), signal), part);
                    } catch (Machine.Split s) {
                        work.push(mdd.restrict(part, s.index, s.set.complement()));
                        work.push(mdd.restrict(part, s.index, s.set));
                    }
                    collectIfDue(mdd, buckets, byPatch, active, work, startWords);
                }
            }
            case JF, JT, JMP -> {
                boolean jump = instr.op() == Spine.Op.JMP || st.signal() == (instr.op() == Spine.Op.JT);
                add(mdd, buckets, jump ? instr.arg() : pc + 1, st, words);
            }
            case SIGNAL -> add(mdd, buckets, pc + 1, new VmState(st.machine(), st.slots(), instr.flag()), words);
            case COUNT -> {
                int need = ((AExpr.Num) ((Cmd.Loop) instr.cmd()).count()).value();
                int[] slots = st.slots().clone();
                slots[instr.arg()] = Math.min(slots[instr.arg()] + 1, Math.max(need, 0));
                add(mdd, buckets, pc + 1, new VmState(st.machine(), slots, st.signal()), words);
            }
            case REACHED -> {
                int need = ((AExpr.Num) ((Cmd.Loop) instr.cmd()).count()).value();
                add(mdd, buckets, pc + 1, new VmState(st.machine(), st.slots(), st.slots()[instr.arg()] >= need), words);
            }
            case CLEAR -> {
                int[] slots = st.slots().clone();
                slots[instr.arg()] = 0;
                add(mdd, buckets, pc + 1, new VmState(st.machine(), slots, st.signal()), words);
            }
            case MARK, PROGRESS, ADVANCE, SAVE, RESTORE, ENTER, EXIT -> {
                // Register operations: they read the cursor and limits, never the characters.
                Machine m = machine(mdd.projection(words));
                m.load(st.machine());
                int[] slots = st.slots();
                boolean signal = st.signal();
                switch (instr.op()) {
                    case MARK -> {
                        slots = slots.clone();
                        slots[instr.arg()] = m.remainingLength();
                    }
                    case PROGRESS -> {
                        if (m.remainingLength() >= slots[instr.arg()]) {
                            slots = slots.clone();
                            m.countStall(++slots[instr.arg() + 1], "repeat", instr.routine());
                        }
                    }
                    case ADVANCE -> signal = m.advance();
                    case SAVE -> {
                        slots = slots.clone();
                        slots[instr.arg()] = m.saveCursor();
                    }
                    case RESTORE -> m.restoreCursor(slots[instr.arg()]);
                    case ENTER -> m.enterBackwards();
                    default -> m.exitBackwards(st.signal(), instr.flag());
                }
                add(mdd, buckets, pc + 1, new VmState(m.state(), slots, signal), words);
            }
            case END -> finish(mdd, words, st.machine().buf(), byPatch);
            default -> throw new IllegalStateException("unknown instruction " + instr.op());
        }
    }


    private void finish(final Mdd mdd, final Mdd.Node words, final int[] mapped,
            final Map<TerminalAction, Mdd.Node> byPatch) {
        this.maxResultLength = Math.max(this.maxResultLength, mapped.length);
        final CharSet[] cube = mdd.projection(words);
        if (this.deferredOutput.isEmpty() && !containsMappedCell(mapped)) {
            registerPatch(mdd, words, mapped, mapped, cube, byPatch);
            return;
        }
        // Cells holding mapped input characters are settled here. Where the output filter will map the
        // stem (deferred maps), a cell, or the two adjacent cells of an expanded character, may keep the
        // input character if the filter turns every possible input into exactly what the cells hold.
        // Otherwise a mapped cell becomes a literal once its input is known, or a plain reference where
        // its map changes none of the possible inputs; if neither holds yet, the words are split.
        final int[] out = new int[mapped.length];
        int size = 0;
        for (int k = 0; k < mapped.length; k++) {
            int cell = mapped[k];
            if (cell < Machine.INPUT) {
                if (deferredDomain.contains(cell) && !deferredOutput.get((char) cell).equals(String.valueOf((char) cell))) {
                    throw new DeferralException("the stem contains '" + (char) cell + "', which the output filter "
                            + "would change (word length " + cube.length + ")");
                }
                out[size++] = cell;
                continue;
            }
            int i = Machine.position(cell);
            int group = 1;
            if (k + 1 < mapped.length && mapped[k + 1] >= Machine.INPUT && Machine.position(mapped[k + 1]) == i) {
                group = 2;
            }
            if (!deferredOutput.isEmpty()) {
                CharSet risky = deferredDomain.intersect(cube[i]);
                boolean exact = true;
                for (char c : risky.listed()) {
                    StringBuilder held = new StringBuilder();
                    for (int g = 0; g < group; g++) {
                        held.append(valueOf(mapped[k + g], c));
                    }
                    exact &= held.toString().equals(deferredOutput.get(c));
                }
                // Outside the filter's domain the cells must hold the input character itself.
                exact &= group == 1 && (Machine.mapOf(cell) == 0
                        || this.characterMaps.get(Machine.mapOf(cell)).changed().intersect(cube[i]).minus(deferredDomain)
                                .isEmpty()) || group == 2 && risky.equals(cube[i]);
                if (exact) {
                    out[size++] = Machine.cell(i, 0);
                    k += group - 1;
                    continue;
                }
                if (!risky.isEmpty() && !cube[i].isSingleton()) {
                    split(mdd, words, i, risky, mapped, byPatch);
                    return;
                }
            }
            if (Machine.mapOf(cell) == 0) {
                if (!deferredOutput.isEmpty() && !deferredDomain.isDisjoint(cube[i])) {
                    throw new DeferralException("a stem character outside the normalising loops could be changed "
                            + "by the output filter (word length " + cube.length + ")");
                }
                out[size++] = cell;
                continue;
            }
            CharSet changed = this.characterMaps.get(Machine.mapOf(cell)).changed().intersect(cube[i]);
            if (cube[i].isSingleton()) {
                char v = valueOf(cell, cube[i].single());
                if (deferredDomain.contains(v) && !deferredOutput.get(v).equals(String.valueOf(v))) {
                    throw new DeferralException("the stem holds '" + v + "', which the output filter would "
                            + "change (word length " + cube.length + ")");
                }
                out[size++] = v;
            } else if (changed.isEmpty()) {
                out[size++] = Machine.cell(i, 0);
            } else {
                split(mdd, words, i, changed, mapped, byPatch);
                return;
            }
        }
        final int[] cells = size == out.length ? out : Arrays.copyOf(out, size);
        registerPatch(mdd, words, mapped, cells, cube, byPatch);
    }

    private static boolean containsMappedCell(final int[] cells) {
        for (int cell : cells) {
            if (cell >= Machine.INPUT && Machine.mapOf(cell) != 0) {
                return true;
            }
        }
        return false;
    }

    private void registerPatch(final Mdd mdd, final Mdd.Node words, final int[] mapped, final int[] cells,
            final CharSet[] cube, final Map<TerminalAction, Mdd.Node> byPatch) {
        final TerminalAction action;
        try {
            action = this.patches.action(cube, cells);
        } catch (SymbolicPatch.UnrepresentablePatchException exception) {
            for (int cell : cells) {
                final int index = cell - Machine.INPUT;
                if (index >= 0 && cube[index].isFinite() && !cube[index].isSingleton()) {
                    for (char character : cube[index].listed()) {
                        countState();
                        final Mdd.Node part = mdd.restrict(words, index, CharSet.of(character));
                        if (part != null) {
                            finish(mdd, part, mapped, byPatch);
                        }
                    }
                    return;
                }
            }
            throw new UnsupportedGrammarException(exception.getMessage() + " At " + location() + '.');
        }
        byPatch.merge(action, words, mdd::union);
    }

    private void split(final Mdd mdd, final Mdd.Node words, final int position, final CharSet characters,
            final int[] cells, final Map<TerminalAction, Mdd.Node> byPatch) {
        this.budget.checkTime("splitting a mapped output");
        for (char character : characters.listed()) {
            final Mdd.Node part = mdd.restrict(words, position, CharSet.of(character));
            if (part != null) {
                finish(mdd, part, cells, byPatch);
            }
        }
        final Mdd.Node remaining = mdd.restrict(words, position, characters.complement());
        if (remaining != null) {
            finish(mdd, remaining, cells, byPatch);
        }
    }

    private char valueOf(final int cell, final char character) {
        final int map = Machine.mapOf(cell);
        return map == 0 ? character : this.characterMaps.get(map).apply(character);
    }

    String stemDirectly(final String word) {
        final CharSet[] constraints = new CharSet[word.length()];
        for (int index = 0; index < constraints.length; index++) {
            constraints[index] = CharSet.of(word.charAt(index));
        }
        final int[] output = machine(constraints).run(this.external);
        final StringBuilder result = new StringBuilder(output.length);
        for (int cell : output) {
            result.append(cell < Machine.INPUT ? (char) cell : valueOf(cell, word.charAt(Machine.position(cell))));
        }
        return result.toString();
    }

    private static String defaultAlphabet(String grammarChars, String extra) {
        StringBuilder sb = new StringBuilder("abcdefghijklmnopqrstuvwxyz");
        for (char c = 'ß'; c <= 'ſ'; c++) {
            if (Character.isLowerCase(c)) {
                sb.append(c);
            }
        }
        for (char c : (grammarChars + extra).toCharArray()) {
            if (sb.indexOf(String.valueOf(c)) < 0 && !Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int countAmongs(Grammar g) {
        int[] max = {0};
        for (Grammar.Routine r : g.routines().values()) {
            maxAmongId(r.body(), max);
        }
        return max[0];
    }

    private static void maxAmongId(Cmd c, int[] max) {
        switch (c) {
            case Cmd.Seq s -> s.items().forEach(i -> maxAmongId(i, max));
            case Cmd.Or o -> o.items().forEach(i -> maxAmongId(i, max));
            case Cmd.And a -> a.items().forEach(i -> maxAmongId(i, max));
            case Cmd.Unary u -> maxAmongId(u.body(), max);
            case Cmd.Loop l -> maxAmongId(l.body(), max);
            case Cmd.SetLimit s -> {
                maxAmongId(s.limiter(), max);
                maxAmongId(s.body(), max);
            }
            case Cmd.AmongCmd a -> {
                Among among = a.among();
                max[0] = Math.max(max[0], among.id() + 1);
                among.actions().forEach(i -> maxAmongId(i, max));
            }
            default -> { }
        }
    }
}
