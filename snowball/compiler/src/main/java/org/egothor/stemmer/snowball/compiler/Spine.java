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

import org.egothor.stemmer.snowball.compiler.snowball.Cmd;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * The control structure of a stemming routine flattened into straight-line code with forward jumps.
 *
 * <p>The explorer runs the grammar one instruction at a time and, before each instruction, merges the
 * partial runs that have reached the same machine state (see {@link Explorer#leavesMerged}). That needs
 * points where a run can be suspended and resumed, which the recursive interpreter does not offer.
 * This class provides them: sequences, {@code or}, {@code and}, {@code do}, {@code try}, {@code test},
 * {@code not} and {@code backwards} of the external routine, and of the routines it calls (inlined up to
 * {@link #INLINE_DEPTH} levels), become instructions, and so do the loops {@code repeat}, {@code goto}
 * and {@code gopast}, whose iterations become passes through their body with a jump back to its
 * start; every other command is executed as one {@link Op#EXEC} step by {@link Machine#step}. The code
 * reproduces the interpreter's semantics exactly: the signal register holds the result of the last
 * command, cursor saves are relative to the limit in backward mode, {@code backwards} resets the cursor
 * only on success, and a {@code repeat} counts its iterations without progress against Q.
 *
 * <p>Jumps go forward except the jump from the end of a loop body back to its start. Processing the
 * lowest pending position first therefore finishes every loop, for all runs, before anything after it,
 * and lets the runs of one iteration meet at the loop start.
 *
 * <p>Registers (cursor saves, progress marks, stall counters) and the signal are only kept where some
 * later instruction may read them; {@link #canonicalSlots} and {@link #signalLive} let the explorer
 * forget dead values, so that runs differing only in them merge.
 */
final class Spine {

    /** How deep routine calls are inlined to expose their steps as merge points. */
    static final int INLINE_DEPTH = 3;

    /** Instruction kinds. */
    enum Op {
        /** Execute {@link Instr#cmd()}; the signal becomes its result. */
        EXEC,
        /** Jump to {@link Instr#arg()} if the signal is false. */
        JF,
        /** Jump to {@link Instr#arg()} if the signal is true. */
        JT,
        /** Jump to {@link Instr#arg()}. */
        JMP,
        /** Save the cursor (relative to the limit in backward mode) into slot {@link Instr#arg()}. */
        SAVE,
        /** Restore the cursor from slot {@link Instr#arg()}. */
        RESTORE,
        /** Set the signal to {@link Instr#flag()}. */
        SIGNAL,
        /** Enter {@code backwards}: the backward limit becomes the cursor, the cursor the limit. */
        ENTER,
        /** Leave {@code backwards}, returning to the direction {@link Instr#flag()} (true = backward). */
        EXIT,
        /** Set slot {@link Instr#arg()} to the remaining length (see {@link Machine#remainingLength}). */
        MARK,
        /**
         * After a {@code repeat} iteration: if the remaining length is not below the mark in slot
         * {@link Instr#arg()}, count a stalled iteration in slot {@code arg + 1} and fail beyond Q.
         */
        PROGRESS,
        /** Set slot {@link Instr#arg()} to zero. */
        CLEAR,
        /** Move the cursor one character towards the limit; the signal is false if it was at the limit. */
        ADVANCE,
        /**
         * Count an iteration of {@code atleast} in slot {@link Instr#arg()}, saturating at the loop's count
         * ({@link Instr#cmd()} is the loop), since only reaching the count matters.
         */
        COUNT,
        /** Set the signal to whether slot {@link Instr#arg()} has reached the count of the loop in {@link Instr#cmd()}. */
        REACHED,
        /** End of the routine. */
        END
    }

    /**
     * One instruction.
     *
     * @param op the kind
     * @param cmd the command for {@link Op#EXEC}, else {@code null}
     * @param arg the jump target or slot
     * @param flag the signal for {@link Op#SIGNAL}, the outer direction for {@link Op#EXIT}
     * @param routine the routine the instruction belongs to, for messages
     */
    record Instr(Op op, Cmd cmd, int arg, boolean flag, String routine) { }

    private final Grammar grammar;
    private final List<Instr> code = new ArrayList<>();
    private int slots;
    private BitSet[] liveSlots;
    private boolean[] liveSignal;
    private BitSet[] liveVars;

    private Spine(Grammar grammar) {
        this.grammar = grammar;
    }

    /**
     * Compiles the external routine of a grammar.
     *
     * @param grammar the grammar
     * @param external the external routine
     * @return the compiled spine
     */
    static Spine compile(Grammar grammar, String external) {
        Spine s = new Spine(grammar);
        Grammar.Routine r = grammar.routine(external);
        s.emit(r.body(), r.backward(), external, 0);
        s.code.add(new Instr(Op.END, null, 0, false, external));
        s.liveness();
        return s;
    }

    /**
     * Returns slot values with the slots that no instruction from {@code pc} on can read set to zero.
     *
     * @param pc the instruction about to run
     * @param values the slot values
     * @return the values themselves if all are live or already zero, else a cleaned copy
     */
    int[] canonicalSlots(int pc, int[] values) {
        BitSet live = liveSlots[pc];
        int[] out = values;
        for (int i = 0; i < values.length; i++) {
            if (values[i] != 0 && !live.get(i)) {
                if (out == values) {
                    out = values.clone();
                }
                out[i] = 0;
            }
        }
        return out;
    }

    /**
     * Tells whether the signal at an instruction can still be read before it is overwritten.
     *
     * @param pc the instruction about to run
     * @return true if the signal is live there
     */
    boolean signalLive(int pc) {
        return liveSignal[pc];
    }

    /**
     * Tells which grammar variables may still be read from an instruction on. Variables are numbered
     * integers first, then booleans, then strings, then the pending results of {@code substring}
     * commands by among id.
     *
     * @param pc the instruction about to run
     * @return the live variables; must not be modified
     */
    BitSet liveVariables(int pc) {
        return liveVars[pc];
    }

    void requireStatelessEntry(final String external) {
        // Generated Snowball retains these instance fields across words, while a trie has no invocation state.
        // The success-sensitive routine summary excludes assignments skipped only on exiting paths.
        final int first = routineEffect(external).exposed().nextSetBit(0);
        final int stringBase = ints() + bools();
        if (first < 0 || first >= stringBase + this.grammar.strings().size()) {
            return;
        }
        final String name = first < ints() ? this.grammar.integers().get(first)
                : first < stringBase ? this.grammar.booleans().get(first - ints())
                : this.grammar.strings().get(first - stringBase);
        throw new UnsupportedGrammarException("Cannot prove independent invocations of '" + external
                + "' because of entry-live variable '" + name + "'.");
    }

    private int ints() {
        return grammar.integers().size();
    }

    private int bools() {
        return grammar.booleans().size();
    }

    private int amongVar(int id) {
        return ints() + bools() + grammar.strings().size() + id;
    }

    /**
     * What a command does to the variables: the ones it may read before writing them ({@code exposed}),
     * the ones it writes whenever it succeeds ({@code onSuccess}) and whenever it ends at all
     * ({@code always}). The results of {@code substring} commands awaiting their {@code among} count as
     * variables too.
     */
    private record Effect(BitSet exposed, BitSet onSuccess, BitSet always) { }

    private final java.util.Map<Cmd, Effect> effects = new java.util.IdentityHashMap<>();
    private final java.util.Map<String, Effect> routineEffects = new java.util.HashMap<>();

    private Effect effect(Cmd c) {
        Effect known = effects.get(c);
        if (known != null) {
            return known;
        }
        BitSet exposed = new BitSet();
        BitSet onSuccess = new BitSet();
        BitSet always = new BitSet();
        switch (c) {
            case Cmd.Seq x -> sequence(x.items(), exposed, onSuccess, always);
            case Cmd.And x -> sequence(x.items(), exposed, onSuccess, always);
            case Cmd.Or x -> {
                boolean first = true;
                for (Cmd i : x.items()) {
                    Effect e = effect(i);
                    exposed.or(e.exposed());
                    if (first) {
                        onSuccess.or(e.onSuccess());
                        always.or(e.always());
                        first = false;
                    } else {
                        onSuccess.and(e.onSuccess());
                    }
                }
            }
            case Cmd.Unary x -> {
                Effect e = effect(x.body());
                exposed.or(e.exposed());
                switch (x.op()) {
                    case TEST, BACKWARDS -> onSuccess.or(e.onSuccess());
                    case NOT, TRY, DO, FAIL -> onSuccess.or(e.always());
                    default -> { }
                }
                if (x.op() != Cmd.UnaryOp.REPEAT && x.op() != Cmd.UnaryOp.GOTO && x.op() != Cmd.UnaryOp.GOPAST) {
                    always.or(e.always());
                }
            }
            case Cmd.Loop x -> {
                expr(x.count(), exposed);
                exposed.or(effect(x.body()).exposed());
            }
            case Cmd.SetLimit x -> {
                Effect l = effect(x.limiter());
                Effect b = effect(x.body());
                exposed.or(l.exposed());
                BitSet rest = (BitSet) b.exposed().clone();
                rest.andNot(l.onSuccess());
                exposed.or(rest);
                onSuccess.or(l.onSuccess());
                onSuccess.or(b.onSuccess());
                always.or(l.always());
            }
            case Cmd.StringVarTest x -> exposed.set(ints() + bools() + x.index());
            case Cmd.Call x -> {
                Effect r = routineEffect(x.name());
                exposed.or(r.exposed());
                onSuccess.or(r.onSuccess());
                always.or(r.always());
            }
            case Cmd.Substring x -> {
                for (org.egothor.stemmer.snowball.compiler.snowball.Among a : x.among()) {
                    guards(a, exposed);
                    always.set(amongVar(a.id()));
                }
                onSuccess.or(always);
            }
            case Cmd.AmongCmd x -> {
                org.egothor.stemmer.snowball.compiler.snowball.Among a = x.among();
                if (a.boundToSubstring()) {
                    exposed.set(amongVar(a.id()));
                } else {
                    guards(a, exposed);
                }
                a.actions().forEach(act -> exposed.or(effect(act).exposed()));
            }
            case Cmd.StringOp x -> {
                if (x.literal() == null) {
                    exposed.set(ints() + bools() + x.var());
                }
            }
            case Cmd.SliceTo x -> {
                always.set(ints() + bools() + x.var());
                onSuccess.set(ints() + bools() + x.var());
            }
            case Cmd.Hop x -> expr(x.distance(), exposed);
            case Cmd.ToMark x -> expr(x.mark(), exposed);
            case Cmd.IntAssign x -> {
                expr(x.value(), exposed);
                if (x.op() != '=') {
                    exposed.set(x.var());
                }
                always.set(x.var());
                onSuccess.set(x.var());
            }
            case Cmd.Compare x -> {
                expr(x.left(), exposed);
                expr(x.right(), exposed);
            }
            case Cmd.Bool x -> {
                if (x.kind() == Cmd.BoolKind.TEST || x.kind() == Cmd.BoolKind.TEST_NOT) {
                    exposed.set(ints() + x.var());
                } else {
                    always.set(ints() + x.var());
                    onSuccess.set(ints() + x.var());
                }
            }
            default -> { }
        }
        Effect e = new Effect(exposed, onSuccess, always);
        effects.put(c, e);
        return e;
    }

    /** Items run in order while they succeed: a later item's reads are exposed unless an earlier one wrote. */
    private void sequence(List<Cmd> items, BitSet exposed, BitSet onSuccess, BitSet always) {
        boolean alwaysReachesItem = true;
        for (int i = 0; i < items.size(); i++) {
            final Cmd item = items.get(i);
            Effect e = effect(item);
            BitSet reads = (BitSet) e.exposed().clone();
            reads.andNot(onSuccess);
            exposed.or(reads);
            onSuccess.or(e.onSuccess());
            if (alwaysReachesItem) {
                always.or(e.always());
                alwaysReachesItem = cannotFail(item);
            }
        }
    }

    private static boolean cannotFail(final Cmd command) {
        return switch (command) {
            case Cmd.Slice ignored -> true;
            case Cmd.IntAssign ignored -> true;
            case Cmd.SliceTo ignored -> true;
            case Cmd.StringOp ignored -> true;
            case Cmd.Const value -> value.value();
            case Cmd.Bool value -> value.kind() == Cmd.BoolKind.SET || value.kind() == Cmd.BoolKind.UNSET;
            case Cmd.Seq sequence -> sequence.items().stream().allMatch(Spine::cannotFail);
            case Cmd.And conjunction -> conjunction.items().stream().allMatch(Spine::cannotFail);
            case Cmd.Or disjunction -> disjunction.items().stream().anyMatch(Spine::cannotFail);
            case Cmd.Unary unary -> switch (unary.op()) {
                case DO, TRY, REPEAT -> true;
                case TEST, BACKWARDS -> cannotFail(unary.body());
                default -> false;
            };
            default -> false;
        };
    }

    private Effect routineEffect(String name) {
        Effect known = routineEffects.get(name);
        if (known != null) {
            return known;
        }
        // While a recursive routine is analysed, assume it reads everything and writes nothing.
        BitSet everything = new BitSet();
        everything.set(0, amongVar(1 << 12));
        routineEffects.put(name, new Effect(everything, new BitSet(), new BitSet()));
        Effect e = effect(grammar.routine(name).body());
        routineEffects.put(name, e);
        return e;
    }

    private void guards(org.egothor.stemmer.snowball.compiler.snowball.Among a, BitSet exposed) {
        for (org.egothor.stemmer.snowball.compiler.snowball.Among.Entry e : a.entries()) {
            if (e.guard() != null) {
                exposed.or(routineEffect(e.guard()).exposed());
            }
        }
    }

    private static void expr(org.egothor.stemmer.snowball.compiler.snowball.AExpr e, BitSet u) {
        switch (e) {
            case org.egothor.stemmer.snowball.compiler.snowball.AExpr.IntVar v -> u.set(v.index());
            case org.egothor.stemmer.snowball.compiler.snowball.AExpr.Neg n -> expr(n.operand(), u);
            case org.egothor.stemmer.snowball.compiler.snowball.AExpr.Bin b -> {
                expr(b.left(), u);
                expr(b.right(), u);
            }
            default -> { }
        }
    }

    /** Backward data-flow analysis of the slots and the signal, iterated to a fixpoint over the loops. */
    private void liveness() {
        int n = code.size();
        liveSlots = new BitSet[n];
        liveSignal = new boolean[n];
        liveVars = new BitSet[n];
        Arrays.setAll(liveSlots, i -> new BitSet());
        Arrays.setAll(liveVars, i -> new BitSet());
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int pc = n - 1; pc >= 0; pc--) {
                Instr in = code.get(pc);
                BitSet out = new BitSet();
                BitSet vars = new BitSet();
                boolean sig = false;
                for (int succ : successors(pc, in)) {
                    out.or(liveSlots[succ]);
                    vars.or(liveVars[succ]);
                    sig |= liveSignal[succ];
                }
                if (in.op() == Op.EXEC) {
                    Effect e = effect(in.cmd());
                    vars.andNot(e.always());
                    vars.or(e.exposed());
                }
                switch (in.op()) {
                    case SAVE, MARK, CLEAR -> out.clear(in.arg());
                    case RESTORE -> out.set(in.arg());
                    case PROGRESS -> out.set(in.arg(), in.arg() + 2);
                    case COUNT, REACHED -> out.set(in.arg());
                    default -> { }
                }
                switch (in.op()) {
                    case EXEC, SIGNAL, ADVANCE, REACHED -> sig = false;
                    case JF, JT, EXIT -> sig = true;
                    default -> { }
                }
                if (!out.equals(liveSlots[pc]) || sig != liveSignal[pc] || !vars.equals(liveVars[pc])) {
                    liveSlots[pc] = out;
                    liveSignal[pc] = sig;
                    liveVars[pc] = vars;
                    changed = true;
                }
            }
        }
    }

    private int[] successors(int pc, Instr in) {
        return switch (in.op()) {
            case JF, JT -> new int[] {pc + 1, in.arg()};
            case JMP -> new int[] {in.arg()};
            case END -> new int[0];
            default -> new int[] {pc + 1};
        };
    }

    /**
     * Returns the instructions.
     *
     * @return the code, in order
     */
    List<Instr> code() {
        return code;
    }

    /**
     * Returns the number of cursor save slots the code uses.
     *
     * @return the slot count
     */
    int slots() {
        return slots;
    }

    private int here() {
        return code.size();
    }

    private int placeholder(Op op, String routine) {
        code.add(new Instr(op, null, -1, false, routine));
        return code.size() - 1;
    }

    private void patch(int at, int target) {
        Instr i = code.get(at);
        code.set(at, new Instr(i.op(), i.cmd(), target, i.flag(), i.routine()));
    }

    private void emit(Cmd c, boolean backward, String routine, int depth) {
        switch (c) {
            case Cmd.Seq s -> {
                List<Integer> exits = new ArrayList<>();
                for (int i = 0; i < s.items().size(); i++) {
                    emit(s.items().get(i), backward, routine, depth);
                    if (i < s.items().size() - 1) {
                        exits.add(placeholder(Op.JF, routine));
                    }
                }
                exits.forEach(e -> patch(e, here()));
                if (s.items().isEmpty()) {
                    code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
                }
            }
            case Cmd.Or o -> chain(o.items(), Op.JT, backward, routine, depth);
            case Cmd.And a -> chain(a.items(), Op.JF, backward, routine, depth);
            case Cmd.Unary u -> unary(u, backward, routine, depth);
            case Cmd.Loop l when l.atLeast() && l.count() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Num -> atLeast(l,
                    backward, routine, depth);
            case Cmd.Call k -> {
                Grammar.Routine r = grammar.routine(k.name());
                if (depth < INLINE_DEPTH && r.backward() == backward && structural(r.body())) {
                    emit(r.body(), backward, k.name(), depth + 1);
                } else {
                    code.add(new Instr(Op.EXEC, c, 0, false, routine));
                }
            }
            default -> code.add(new Instr(Op.EXEC, c, 0, false, routine));
        }
    }

    private static boolean structural(Cmd c) {
        return c instanceof Cmd.Seq || c instanceof Cmd.Or || c instanceof Cmd.And
                || c instanceof Cmd.Unary u && u.op() != Cmd.UnaryOp.FAIL;
    }

    /** {@code or}: try alternatives from the same cursor; {@code and}: all from the same cursor. */
    private void chain(List<Cmd> items, Op leaveOn, boolean backward, String routine, int depth) {
        int slot = slots++;
        code.add(new Instr(Op.SAVE, null, slot, false, routine));
        List<Integer> exits = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            emit(items.get(i), backward, routine, depth);
            if (i < items.size() - 1) {
                exits.add(placeholder(leaveOn, routine));
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
            }
        }
        exits.forEach(e -> patch(e, here()));
    }

    private void unary(Cmd.Unary u, boolean backward, String routine, int depth) {
        switch (u.op()) {
            case DO -> {
                int slot = slots++;
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                emit(u.body(), backward, routine, depth);
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
            }
            case TRY -> {
                int slot = slots++;
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                emit(u.body(), backward, routine, depth);
                int ok = placeholder(Op.JT, routine);
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                patch(ok, here());
                code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
            }
            case TEST -> {
                int slot = slots++;
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                emit(u.body(), backward, routine, depth);
                int fail = placeholder(Op.JF, routine);
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                patch(fail, here());
            }
            case NOT -> {
                int slot = slots++;
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                emit(u.body(), backward, routine, depth);
                int succeeded = placeholder(Op.JT, routine);
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
                int done = placeholder(Op.JMP, routine);
                patch(succeeded, here());
                code.add(new Instr(Op.SIGNAL, null, 0, false, routine));
                patch(done, here());
            }
            case REPEAT -> {
                // Each iteration starts from a fresh save and mark; a failed body restores the cursor
                // and ends the loop successfully. Only iterations that do not shrink the remaining
                // string are counted, as in Machine.
                int slot = slots++;
                int mark = slots;
                slots += 2;
                code.add(new Instr(Op.CLEAR, null, mark + 1, false, routine));
                int head = here();
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                code.add(new Instr(Op.MARK, null, mark, false, routine));
                emit(u.body(), backward, routine, depth);
                int fail = placeholder(Op.JF, routine);
                code.add(new Instr(Op.PROGRESS, null, mark, false, routine));
                code.add(new Instr(Op.JMP, null, head, false, routine));
                patch(fail, here());
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
            }
            default -> scanOrBackwards(u, backward, routine, depth);
        }
    }

    /**
     * {@code atleast N C} with a constant N: like {@code repeat C}, counting iterations up to N, and
     * successful if N were reached.
     */
    private void atLeast(Cmd.Loop l, boolean backward, String routine, int depth) {
        int slot = slots++;
        int mark = slots;
        int count = slots + 2;
        slots += 3;
        code.add(new Instr(Op.CLEAR, null, mark + 1, false, routine));
        code.add(new Instr(Op.CLEAR, null, count, false, routine));
        int head = here();
        code.add(new Instr(Op.SAVE, null, slot, false, routine));
        code.add(new Instr(Op.MARK, null, mark, false, routine));
        emit(l.body(), backward, routine, depth);
        int fail = placeholder(Op.JF, routine);
        code.add(new Instr(Op.COUNT, l, count, false, routine));
        code.add(new Instr(Op.PROGRESS, null, mark, false, routine));
        code.add(new Instr(Op.JMP, null, head, false, routine));
        patch(fail, here());
        code.add(new Instr(Op.RESTORE, null, slot, false, routine));
        code.add(new Instr(Op.REACHED, l, count, false, routine));
    }

    /** {@code goto}, {@code gopast} and {@code backwards}; any other operator runs as one step. */
    private void scanOrBackwards(Cmd.Unary u, boolean backward, String routine, int depth) {
        switch (u.op()) {
            case GOTO, GOPAST -> {
                // Try the body at each position up to the limit; goto leaves the cursor before the match.
                int slot = slots++;
                int head = here();
                code.add(new Instr(Op.SAVE, null, slot, false, routine));
                emit(u.body(), backward, routine, depth);
                int fail = placeholder(Op.JF, routine);
                if (u.op() == Cmd.UnaryOp.GOTO) {
                    code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                    code.add(new Instr(Op.SIGNAL, null, 0, true, routine));
                }
                int done = placeholder(Op.JMP, routine);
                patch(fail, here());
                code.add(new Instr(Op.RESTORE, null, slot, false, routine));
                code.add(new Instr(Op.ADVANCE, null, 0, false, routine));
                code.add(new Instr(Op.JT, null, head, false, routine));
                patch(done, here());
            }
            case BACKWARDS -> {
                code.add(new Instr(Op.ENTER, null, 0, false, routine));
                emit(u.body(), true, routine, depth);
                code.add(new Instr(Op.EXIT, null, 0, backward, routine));
            }
            default -> code.add(new Instr(Op.EXEC, u, 0, false, routine));
        }
    }
}
