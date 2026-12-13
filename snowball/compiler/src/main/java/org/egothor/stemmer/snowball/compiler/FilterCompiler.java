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

import org.egothor.stemmer.snowball.compiler.snowball.Among;
import org.egothor.stemmer.snowball.compiler.snowball.Cmd;
import org.egothor.stemmer.snowball.compiler.snowball.Grammar;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.egothor.stemmer.snowball.compiler.RewriteFilter;
import org.egothor.stemmer.snowball.compiler.RewriteFilter.CharClass;
import org.egothor.stemmer.snowball.compiler.RewriteFilter.Context;
import org.egothor.stemmer.snowball.compiler.RewriteFilter.Pass;
import org.egothor.stemmer.snowball.compiler.RewriteFilter.Rule;

/**
 * Separates whole-word rewriting (Snowball {@code prelude}/{@code postlude} and similar) from the rest
 * of a grammar and turns it into Radixor {@link RewriteFilter}s.
 *
 * <p>Whole-word rewriting makes a suffix trie read every word to its beginning and grows it
 * exponentially with the word length; as a filter it costs one linear pass. The compiler looks at the
 * commands executed at the top level of the external routine. A command (or a call of a routine) before
 * the first {@code backwards} that translates into filter passes becomes part of the input filter; one
 * after the last {@code backwards} becomes part of the output filter. Translated are the rewriting idioms
 * the Snowball stemmers use:
 * <ul>
 * <li>{@code repeat goto ( ALT or ALT ... )} where an alternative is an optional one-character left
 * context, {@code [ pattern ]}, an optional one-character right context (possibly negated) and
 * {@code <- 'text'} or {@code delete};</li>
 * <li>{@code repeat ( goto ( ... [ pattern ] ... ) <- 'text' )};</li>
 * <li>{@code repeat ( [substring] among ( ... '' (next) ) )} and {@code repeat goto ( [substring]
 * among ( ... ) )}, entries rewritten, kept or conditioned on a negated next character;</li>
 * <li>a one-off rewrite at the start of the word, such as {@code do ( ['y'] <- 'Y' )};</li>
 * <li>sequences of the above under {@code do}, {@code test} and {@code try}, boolean flags ignored.</li>
 * </ul>
 *
 * <p>The decomposition is only a hypothesis until checked: {@link #decompose} keeps a set of filters only
 * if {@code stem(w) == output(core(input(w)))} holds on every test word, where {@code core} is the grammar
 * with the filtered commands removed. The test words are all short words over the grammar's characters
 * plus random longer ones built from its literals.
 */
final class FilterCompiler {

    /**
     * The result of separating filters from a grammar.
     *
     * @param core the grammar with the filtered commands replaced by {@code true}
     * @param input the input filter, applied to the word before the core
     * @param output the output filter, applied to the core's result
     * @param extracted a description of each command turned into a filter
     */
    record Decomposition(Grammar core, RewriteFilter input, RewriteFilter output, List<String> extracted) {
    }

    /**
     * A filter candidate.
     *
     * @param command the command the filter replaces
     * @param pre input (true) or output filter
     * @param passes the filter passes
     * @param description for messages
     * @param parent the routine call the command is a step of, or {@code null}
     * @param rewrites when not empty, the command stays and these commands are swapped instead (part
     *     of an among moves into the filter); when empty, the command is removed
     */
    private record Candidate(Cmd command, boolean pre, List<Pass> passes, String description, Cmd parent,
            Map<Cmd, Cmd> rewrites) {

        Candidate(Cmd command, boolean pre, List<Pass> passes, String description, Cmd parent) {
            this(command, pre, passes, description, parent, Map.of());
        }
    }

    private final Grammar grammar;
    private final String external;
    private final CompilationLimits.Budget budget;
    /** The grammar's literals used to build test words, sorted. */
    private List<String> fragments = List.of();

    private FilterCompiler(Grammar grammar, String external, CompilationLimits.Budget budget) {
        this.grammar = grammar;
        this.external = external;
        this.budget = budget;
    }

    /**
     * Separates the filters of a grammar, keeping only those the check confirms.
     *
     * @param grammar the grammar
     * @param external the external routine that stems a word
     * @param seed the seed of the random test words
     * @return the decomposition; with identity filters and the original grammar if nothing qualifies
     */
    static Decomposition decompose(Grammar grammar, String external, long seed, CompilationLimits.Budget budget) {
        FilterCompiler fc = new FilterCompiler(grammar, external, budget);
        List<Candidate> candidates = new ArrayList<>(fc.candidates());
        // Output filters first: an input filter often only verifies once the output filter undoes its
        // marks unconditionally (English postlude runs only when a prelude step set a flag).
        candidates.sort(Comparator.comparing((Candidate c) -> c.pre));
        List<String> words = new ArrayList<>(fc.testWords(seed));
        words.addAll(fc.preimageWords(candidates));
        Explorer reference = new Explorer(grammar, external, 1_000, CompilationLimits.defaults(), budget);
        Map<String, String> expected = new HashMap<>();
        for (String w : words) {
            budget.checkTime("checking extracted filter behavior");
            try {
                expected.put(w, reference.stemDirectly(w));
            } catch (CompilationLimitException | CompilationLimits.InterruptedCompilationException limit) {
                throw limit;
            } catch (RuntimeException e) {
                expected.put(w, null);
            }
        }
        List<Candidate> accepted = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c.parent != null && accepted.stream().anyMatch(a -> a.command == c.parent)) {
                continue;
            }
            List<Candidate> trial = new ArrayList<>(accepted);
            trial.add(c);
            if (debug) {
                System.err.println("trying " + (c.pre ? "input " : "output ") + c.description + " on "
                        + c.command + " with " + accepted.stream().map(Candidate::description).toList());
            }
            if (fc.verify(trial, words, expected)) {
                accepted = trial;
                continue;
            }
            // A grammar may keep short words unchanged before it rewrites (Early Modern English: "not hop
            // 3" before expanding ligatures). If only such short words break the filter, a pass that
            // leaves them alone may still be exact.
            int shortest = c.pre ? fc.shortestSafeLength(trial, words, expected) : -1;
            if (shortest > 0) {
                List<Pass> limited = new ArrayList<>();
                c.passes.forEach(p -> limited.add(new Pass(p.restart(), p.rules(), shortest)));
                Candidate lc = new Candidate(c.command, c.pre, limited,
                        c.description + " (words of " + shortest + "+ chars)", c.parent, c.rewrites);
                trial.set(trial.size() - 1, lc);
                if (fc.verify(trial, words, expected)) {
                    accepted = trial;
                }
            }
        }
        return fc.build(accepted);
    }

    private Decomposition build(List<Candidate> accepted) {
        List<Pass> in = new ArrayList<>();
        List<Pass> out = new ArrayList<>();
        List<String> described = new ArrayList<>();
        Map<Cmd, Cmd> removed = new java.util.IdentityHashMap<>();
        for (Candidate c : accepted) {
            (c.pre ? in : out).addAll(c.passes);
            described.add((c.pre ? "input: " : "output: ") + c.description);
            if (c.rewrites.isEmpty()) {
                removed.put(c.command, new Cmd.Const(true));
            } else {
                removed.putAll(c.rewrites);
            }
        }
        return new Decomposition(withoutCommands(removed), in.isEmpty() ? RewriteFilter.IDENTITY
                : new RewriteFilter(in), out.isEmpty() ? RewriteFilter.IDENTITY : new RewriteFilter(out),
                List.copyOf(described));
    }

    /** When set, the first counterexample of a failed verification is printed (diagnostics). */
    static boolean debug = Boolean.getBoolean("org.egothor.stemmer.snowball.compiler.filters.debug");

    /** The longest word a filter may leave alone because the grammar keeps it unchanged. */
    private static final int MAX_SHORT_WORD = 3;

    /**
     * Returns one more than the length of the longest word the trial filters get wrong, if all such
     * words are at most {@link #MAX_SHORT_WORD} characters long; otherwise -1.
     */
    private int shortestSafeLength(List<Candidate> trial, List<String> words, Map<String, String> expected) {
        Decomposition d = build(trial);
        Explorer core = new Explorer(d.core(), external, 1_000, CompilationLimits.defaults(), this.budget);
        int longest = 0;
        for (String w : words) {
            this.budget.checkTime("checking extracted filter behavior");
            String want = expected.get(w);
            if (want == null) {
                continue;
            }
            String got;
            try {
                got = d.output().apply(core.stemDirectly(d.input().apply(w)));
            } catch (CompilationLimitException | CompilationLimits.InterruptedCompilationException limit) {
                throw limit;
            } catch (RuntimeException e) {
                got = null;
            }
            if (!want.equals(got)) {
                if (w.length() > MAX_SHORT_WORD) {
                    if (debug) {
                        System.err.println("not only short words: '" + w + "' gives '" + got + "', expected '" + want
                                + "'");
                    }
                    return -1;
                }
                longest = Math.max(longest, w.length());
            }
        }
        return longest == 0 ? -1 : longest + 1;
    }

    private boolean verify(List<Candidate> trial, List<String> words, Map<String, String> expected) {
        Decomposition d = build(trial);
        Explorer core = new Explorer(d.core(), external, 1_000, CompilationLimits.defaults(), this.budget);
        for (String w : words) {
            this.budget.checkTime("checking extracted filter behavior");
            String want = expected.get(w);
            if (want == null) {
                continue;
            }
            String got;
            try {
                got = d.output().apply(core.stemDirectly(d.input().apply(w)));
            } catch (CompilationLimitException | CompilationLimits.InterruptedCompilationException limit) {
                throw limit;
            } catch (RuntimeException e) {
                if (debug) {
                    System.err.println("filters " + d.extracted() + " fail on '" + w + "': " + e);
                }
                return false;
            }
            if (!got.equals(want)) {
                if (debug) {
                    System.err.println("filters " + d.extracted() + " fail on '" + w + "': input filter gives '"
                            + d.input().apply(w) + "', result '" + got + "', expected '" + want + "'");
                }
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- candidates

    private List<Candidate> candidates() {
        List<Candidate> found = new ArrayList<>();
        Cmd body = grammar.routine(external).body();
        if (body instanceof Cmd.Or o) {
            Candidate exceptions = wholeWordMarker(o.items().get(0));
            if (exceptions != null) {
                found.add(exceptions);
            }
        }
        collect(body, found);
        if (debug) {
            found.forEach(c -> System.err.println("filter candidate: " + (c.pre ? "input " : "output ") + c.description));
        }
        return found;
    }

    /**
     * Walks the top-level structure of the external routine: sequences and the alternatives of
     * {@code or}. In a sequence, items before the first {@code backwards} are input candidates and items
     * after the last one are output candidates.
     */
    private void collect(Cmd body, List<Candidate> found) {
        switch (body) {
            case Cmd.Seq s -> {
                int first = -1;
                int last = -1;
                for (int i = 0; i < s.items().size(); i++) {
                    if (containsBackwards(s.items().get(i))) {
                        first = first < 0 ? i : first;
                        last = i;
                    }
                }
                for (int i = 0; i < s.items().size(); i++) {
                    Cmd item = s.items().get(i);
                    boolean pre = first < 0 || i < first;
                    boolean post = last >= 0 && i > last;
                    if (pre) {
                        Candidate flags = startFlags(item);
                        if (flags != null) {
                            found.add(flags);
                        }
                    }
                    if (pre || post) {
                        List<Pass> passes = translate(item);
                        if (passes != null && !passes.isEmpty()) {
                            found.add(new Candidate(item, pre, passes, describe(item), null));
                        }
                        // The steps of a called routine are offered separately as well, because only some
                        // of them may commute with the commands that run before them.
                        Cmd.Seq steps = routineSteps(item);
                        if (steps != null) {
                            List<Rule> earlierStartDeletions = new ArrayList<>();
                            for (Cmd step : steps.items()) {
                                List<Pass> sub = translate(step);
                                if (sub == null && pre) {
                                    Candidate part = partialAmong(step, describe(item) + " (part)", item);
                                    if (part != null) {
                                        found.add(part);
                                    }
                                }
                                if (sub != null && !sub.isEmpty()) {
                                    found.add(new Candidate(step, pre,
                                            afterStartDeletions(sub, earlierStartDeletions),
                                            describe(item) + " (step)", item));
                                    earlierStartDeletions.addAll(startDeletions(sub));
                                }
                            }
                        }
                        if (passes != null && !passes.isEmpty()) {
                            continue;
                        }
                    }
                    if (item instanceof Cmd.Or o && atStart(s.items(), i)) {
                        // The first alternative of a leading or sees the raw word (English exceptions).
                        Candidate exceptions = wholeWordMarker(o.items().get(0));
                        if (exceptions != null) {
                            found.add(exceptions);
                        }
                    }
                    if (item instanceof Cmd.Seq || item instanceof Cmd.Or) {
                        collect(item, found);
                    } else if (i == first && item instanceof Cmd.Unary u && u.op() == Cmd.UnaryOp.BACKWARDS) {
                        backwardLead(u.body(), found);
                    }
                    if (i == last && i == s.items().size() - 1) {
                        trailingSteps(item, found);
                    }
                }
            }
            case Cmd.Or o -> o.items().forEach(i -> collect(i, found));
            case Cmd.Unary u when u.op() == Cmd.UnaryOp.BACKWARDS -> backwardLead(u.body(), found);
            default -> { }
        }
    }

    /**
     * Offers the first command inside a {@code backwards} that runs from the very end as an input filter,
     * if it maps single characters without context (Greek lower-cases the whole word this way). Such a
     * mapping gives the same result scanned in either direction.
     */
    private void backwardLead(Cmd body, List<Candidate> found) {
        Cmd first = body instanceof Cmd.Seq s ? (s.items().isEmpty() ? null : s.items().get(0)) : body;
        Cmd target = first instanceof Cmd.Unary u && (u.op() == Cmd.UnaryOp.DO || u.op() == Cmd.UnaryOp.TRY)
                ? u.body() : first;
        if (target instanceof Cmd.Call k && grammar.routine(k.name()).backward()) {
            target = grammar.routine(k.name()).body();
        }
        if (!(target instanceof Cmd.Unary r && r.op() == Cmd.UnaryOp.REPEAT)) {
            return;
        }
        List<Rule> rules = amongRules(r.body(), true);
        if (rules == null || rules.isEmpty()) {
            return;
        }
        for (Rule rule : rules) {
            if (rule.left() != null || rule.right() != null || rule.pattern().size() != 1) {
                return;
            }
        }
        found.add(new Candidate(first, true, List.of(new Pass(false, rules)), describe(first), null));
    }

    /**
     * Offers as output filters the steps of the routine the sequence ends with that come after its last
     * backward step (Arabic normalises a final hamza backwards, then every other hamza forwards).
     */
    private void trailingSteps(Cmd item, List<Candidate> found) {
        Cmd.Seq steps = routineSteps(item);
        if (steps == null) {
            return;
        }
        int lastBackward = -1;
        for (int j = 0; j < steps.items().size(); j++) {
            if (containsBackwards(steps.items().get(j))) {
                lastBackward = j;
            }
        }
        for (int j = lastBackward + 1; j < steps.items().size(); j++) {
            Cmd step = steps.items().get(j);
            List<Pass> sub = translate(step);
            if (sub != null && !sub.isEmpty()) {
                found.add(new Candidate(step, false, sub, describe(item) + " (step)", item));
            }
        }
    }

    private Cmd.Seq routineSteps(Cmd item) {
        Cmd target = item instanceof Cmd.Unary u && (u.op() == Cmd.UnaryOp.DO || u.op() == Cmd.UnaryOp.TRY
                || u.op() == Cmd.UnaryOp.TEST) ? u.body() : item;
        if (target instanceof Cmd.Call k && !grammar.routine(k.name()).backward()
                && grammar.routine(k.name()).body() instanceof Cmd.Seq s && s.items().size() > 1) {
            return s;
        }
        return null;
    }

    /** Returns the rules of passes that only delete something at the start of the word. */
    private static List<Rule> startDeletions(List<Pass> passes) {
        List<Rule> found = new ArrayList<>();
        for (Pass p : passes) {
            boolean allStartDeletes = !p.rules().isEmpty();
            for (Rule r : p.rules()) {
                allStartDeletes &= isStartAnchored(r) && r.replacement().isEmpty();
            }
            if (allStartDeletes) {
                found.addAll(p.rules());
            }
        }
        return found;
    }

    private static boolean isStartAnchored(Rule r) {
        return r.left() != null && r.left().boundary() && r.left().chars() == null;
    }

    /**
     * Adapts the start-anchored rules of a step to run before earlier start-anchored deletions that stay
     * in the grammar. In the grammar the step sees the word after the deletion (English deletes a leading
     * apostrophe, then marks an initial {@code y}); as a filter it runs first, so each start rule gets a
     * twin that skips the deletable prefix and keeps it: {@code 'y} becomes {@code 'Y}.
     */
    private static List<Pass> afterStartDeletions(List<Pass> passes, List<Rule> deletions) {
        if (deletions.isEmpty()) {
            return passes;
        }
        List<Pass> adapted = new ArrayList<>();
        for (Pass p : passes) {
            List<Rule> rules = new ArrayList<>();
            for (Rule r : p.rules()) {
                if (isStartAnchored(r)) {
                    for (Rule d : deletions) {
                        if (d.right() != null) {
                            continue;
                        }
                        StringBuilder kept = new StringBuilder();
                        boolean literal = true;
                        for (CharClass c : d.pattern()) {
                            literal &= !c.negated() && c.chars().length == 1;
                            kept.append(literal ? c.chars()[0] : '?');
                        }
                        if (!literal) {
                            continue;
                        }
                        List<CharClass> pattern = new ArrayList<>(d.pattern());
                        pattern.addAll(r.pattern());
                        rules.add(new Rule(r.left(), pattern, r.right(), kept + r.replacement()));
                    }
                }
                rules.add(r);
            }
            adapted.add(new Pass(p.restart(), rules, p.minLength()));
        }
        return adapted;
    }

    private boolean containsBackwards(Cmd c) {
        return switch (c) {
            case Cmd.Unary u -> u.op() == Cmd.UnaryOp.BACKWARDS || containsBackwards(u.body());
            case Cmd.Seq s -> s.items().stream().anyMatch(this::containsBackwards);
            case Cmd.Or o -> o.items().stream().anyMatch(this::containsBackwards);
            case Cmd.And a -> a.items().stream().anyMatch(this::containsBackwards);
            case Cmd.Call k -> grammar.routine(k.name()).backward() || containsBackwards(grammar.routine(k.name()).body());
            default -> false;
        };
    }

    private static String describe(Cmd c) {
        if (c instanceof Cmd.Unary u && u.body() instanceof Cmd.Call k) {
            return k.name();
        }
        return c instanceof Cmd.Call k ? k.name() : "inline " + c.getClass().getSimpleName().toLowerCase();
    }

    // ---------------------------------------------------------------- translation

    /**
     * Translates a command into filter passes.
     *
     * @return the passes, or {@code null} if the command is not a recognised rewriting idiom
     */
    List<Pass> translate(Cmd c) {
        return switch (c) {
            case Cmd.Call k -> {
                Grammar.Routine r = grammar.routine(k.name());
                yield r.backward() ? null : translate(r.body());
            }
            case Cmd.Unary u -> switch (u.op()) {
                case DO, TEST, TRY -> {
                    // The body runs from the cursor the command starts at, which is the start of the
                    // word for the top-level commands and sequence items considered here.
                    List<Pass> passes = translate(u.body());
                    yield passes != null ? passes : startAnchored(u.body());
                }
                case REPEAT -> repeat(u.body());
                default -> null;
            };
            case Cmd.Seq s -> sequence(s.items());
            default -> null;
        };
    }

    private List<Pass> sequence(List<Cmd> items) {
        List<Pass> passes = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Cmd item = items.get(i);
            if (item instanceof Cmd.Bool) {
                continue;
            }
            boolean restoresCursor = item instanceof Cmd.Unary u
                    && (u.op() == Cmd.UnaryOp.DO || u.op() == Cmd.UnaryOp.TEST);
            boolean isLast = i == items.size() - 1;
            if (!restoresCursor && !isLast && !(item instanceof Cmd.Unary r && r.op() == Cmd.UnaryOp.REPEAT
                    && laterItemsRestore(items, i))) {
                return null;
            }
            List<Pass> sub = translate(item);
            if (sub == null) {
                return null;
            }
            passes.addAll(sub);
        }
        return passes;
    }

    /** A {@code repeat} may be followed only by items that do not depend on where it left the cursor. */
    private static boolean laterItemsRestore(List<Cmd> items, int index) {
        for (int i = index + 1; i < items.size(); i++) {
            Cmd item = items.get(i);
            if (!(item instanceof Cmd.Bool) && !(item instanceof Cmd.Unary u
                    && (u.op() == Cmd.UnaryOp.DO || u.op() == Cmd.UnaryOp.TEST))) {
                return false;
            }
        }
        return true;
    }

    private List<Pass> repeat(Cmd body) {
        // repeat goto ( X )
        if (body instanceof Cmd.Unary g && g.op() == Cmd.UnaryOp.GOTO) {
            return single(true, gotoRules(g.body(), List.of()));
        }
        // repeat ( goto ( X ) tail )
        if (body instanceof Cmd.Seq s && !s.items().isEmpty() && s.items().get(0) instanceof Cmd.Unary g
                && g.op() == Cmd.UnaryOp.GOTO) {
            return single(true, gotoRules(g.body(), s.items().subList(1, s.items().size())));
        }
        // repeat ( ( [substring] among ( ... ) ) or next ), the same loop written with an alternative
        if (body instanceof Cmd.Or o && o.items().size() == 2 && isNext(o.items().get(1))) {
            Cmd first = o.items().get(0);
            if (first instanceof Cmd.Seq one && one.items().size() == 1) {
                first = one.items().get(0);
            }
            return single(false, amongRules(first, false));
        }
        // repeat ( [substring] among ( ... '' (next) ) )
        List<Rule> among = amongRules(body, true);
        return single(false, among);
    }

    /** Wraps rules into one pass: restart mode for {@code repeat goto}, stream mode for the among loop. */
    private static List<Pass> single(boolean restart, List<Rule> rules) {
        return rules == null ? null : List.of(new Pass(restart, rules));
    }

    private List<Rule> gotoRules(Cmd target, List<Cmd> tail) {
        List<Rule> among = amongRules(target, false);
        if (among != null) {
            return tail.isEmpty() ? among : null;
        }
        List<Rule> rules = new ArrayList<>();
        for (List<Cmd> line : linearize(target)) {
            List<Cmd> full = new ArrayList<>(line);
            full.addAll(tail);
            Rule r = rule(full, false);
            if (r == null) {
                return null;
            }
            rules.add(r);
        }
        return rules;
    }

    private List<Pass> startAnchored(Cmd body) {
        if (body instanceof Cmd.Call k) {
            Grammar.Routine r = grammar.routine(k.name());
            return r.backward() ? null : startAnchored(r.body());
        }
        List<Rule> among = amongRules(body, false);
        if (among != null) {
            List<Rule> anchored = new ArrayList<>();
            for (Rule r : among) {
                anchored.add(new Rule(new Context(true, null), r.pattern(), r.right(), r.replacement()));
            }
            return List.of(new Pass(false, anchored));
        }
        List<Rule> rules = new ArrayList<>();
        for (List<Cmd> line : linearize(body)) {
            Rule r = rule(line, true);
            if (r == null) {
                return null;
            }
            rules.add(r);
        }
        return List.of(new Pass(false, rules));
    }

    /** Expands {@code or} into alternative linear command sequences, in priority order. */
    private static List<List<Cmd>> linearize(Cmd c) {
        List<List<Cmd>> result = new ArrayList<>();
        switch (c) {
            case Cmd.Seq s -> {
                result.add(new ArrayList<>());
                for (Cmd item : s.items()) {
                    List<List<Cmd>> next = new ArrayList<>();
                    for (List<Cmd> prefix : result) {
                        for (List<Cmd> suffix : linearize(item)) {
                            List<Cmd> joined = new ArrayList<>(prefix);
                            joined.addAll(suffix);
                            next.add(joined);
                        }
                    }
                    result = next;
                }
            }
            case Cmd.Or o -> {
                for (Cmd item : o.items()) {
                    result.addAll(linearize(item));
                }
            }
            default -> result.add(new ArrayList<>(List.of(c)));
        }
        return result;
    }

    /**
     * Turns {@code [left] '[' pattern ']' [right] <- 'text'} into a rule.
     *
     * @param startAnchored {@code true} if the rewrite happens once at the start of the word
     */
    private Rule rule(List<Cmd> line, boolean startAnchored) {
        Context left = startAnchored ? new Context(true, null) : null;
        List<CharClass> pattern = new ArrayList<>();
        Context right = null;
        String replacement = null;
        int state = 0;
        for (Cmd c : line) {
            if (c instanceof Cmd.Bool) {
                continue;
            }
            if (replacement != null) {
                return null;
            }
            switch (state) {
                case 0 -> {
                    if (c instanceof Cmd.Slice s && s.left()) {
                        state = 1;
                    } else if (left == null) {
                        CharClass cls = singleClass(c);
                        if (cls == null) {
                            return null;
                        }
                        left = new Context(false, cls);
                    } else {
                        return null;
                    }
                }
                case 1 -> {
                    if (c instanceof Cmd.Slice s && !s.left()) {
                        if (pattern.isEmpty()) {
                            return null;
                        }
                        state = 2;
                    } else if (c instanceof Cmd.Literal l) {
                        for (char ch : l.text().toCharArray()) {
                            pattern.add(CharClass.of(String.valueOf(ch)));
                        }
                    } else if (c instanceof Cmd.GroupingTest) {
                        pattern.add(singleClass(c));
                    } else {
                        return null;
                    }
                }
                default -> {
                    if (c instanceof Cmd.StringOp op && op.op() == Cmd.StringOpKind.SLICE_FROM && op.literal() != null) {
                        replacement = op.literal();
                    } else if (right == null && isNotAtLimit(c)) {
                        right = new Context(false, ANY);
                    } else if (right == null && c instanceof Cmd.Unary u && u.op() == Cmd.UnaryOp.NOT
                            && singleClass(u.body()) != null) {
                        right = new Context(true, singleClass(u.body()).complement());
                    } else if (right == null && singleClass(c) != null) {
                        right = new Context(false, singleClass(c));
                    } else {
                        return null;
                    }
                }
            }
        }
        return replacement == null ? null : new Rule(left, pattern, right, replacement);
    }

    private static final CharClass ANY = new CharClass(true, new char[0]);

    /** Recognises {@code not atlimit} in forward mode: some character follows. */
    private static boolean isNotAtLimit(Cmd c) {
        return c instanceof Cmd.Unary u && u.op() == Cmd.UnaryOp.NOT && u.body() instanceof Cmd.Compare cmp
                && cmp.left() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Cursor
                && cmp.right() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Limit && cmp.op().equals(">=");
    }

    /** Returns the one-character class a command tests, or {@code null}. */
    private CharClass singleClass(Cmd c) {
        if (c instanceof Cmd.Literal l && l.text().length() == 1) {
            return CharClass.of(l.text());
        }
        if (c instanceof Cmd.GroupingTest g) {
            CharClass cls = CharClass.of(grammar.groupings().get(g.name()));
            return g.negated() ? cls.complement() : cls;
        }
        return null;
    }

    /**
     * Translates {@code [substring] among(...)}.
     *
     * @param requireDefault {@code true} for {@code repeat ( ... )}, which only covers the whole word if
     *     the among has an empty entry that advances
     */
    private List<Rule> amongRules(Cmd c, boolean requireDefault) {
        if (!(c instanceof Cmd.Seq s) || s.items().size() < 4
                || !(s.items().get(0) instanceof Cmd.Slice open)
                || !(s.items().get(1) instanceof Cmd.Substring)
                || !(s.items().get(2) instanceof Cmd.Slice close) || open.left() == close.left()) {
            return null;
        }
        // [substring] (the brackets swap their roles in backward mode) [not atlimit] among(...) [<- 'text' | delete]
        int k = 3;
        Context sharedRight = null;
        if (isNotAtLimit(s.items().get(k))) {
            sharedRight = new Context(false, ANY);
            k++;
        }
        if (k >= s.items().size() || !(s.items().get(k) instanceof Cmd.AmongCmd a)) {
            return null;
        }
        String sharedReplacement = null;
        if (k + 1 < s.items().size()) {
            if (k + 2 != s.items().size() || !(s.items().get(k + 1) instanceof Cmd.StringOp op)
                    || op.op() != Cmd.StringOpKind.SLICE_FROM || op.literal() == null) {
                return null;
            }
            sharedReplacement = op.literal();
        }
        Among among = a.among();
        List<Among.Entry> entries = new ArrayList<>(among.entries());
        entries.sort(Comparator.comparingInt((Among.Entry e) -> -e.text().length()));
        List<Rule> rules = new ArrayList<>();
        boolean hasDefault = false;
        for (Among.Entry e : entries) {
            if (e.guard() != null) {
                return null;
            }
            Cmd action = e.action() < 0 ? new Cmd.Const(true) : among.actions().get(e.action());
            if (e.text().isEmpty()) {
                if (!isNext(action)) {
                    return null;
                }
                hasDefault = true;
                continue;
            }
            if (sharedReplacement != null && e.action() >= 0) {
                return null;
            }
            Rule r = amongEntry(e.text(), action);
            if (r == null || r.right() != null && sharedRight != null) {
                return null;
            }
            rules.add(new Rule(r.left(), r.pattern(), r.right() != null ? r.right() : sharedRight,
                    sharedReplacement != null ? sharedReplacement : r.replacement()));
        }
        return requireDefault && !hasDefault ? null : rules;
    }

    /**
     * Splits a stream loop {@code repeat ( [substring] among ( ... '' (next) ) )} whose among mixes plain
     * rewrites with entries that do something else (Esperanto sets a "foreign" flag for accented vowels):
     * the plain rewrites become a filter pass and leave the among, the other entries stay. The pass and
     * the remaining loop scan the word in turn instead of together, which the verification confirms.
     *
     * @return the candidate, or {@code null} if the command is not such a loop or nothing can move
     */
    private Candidate partialAmong(Cmd step, String description, Cmd parent) {
        if (!(step instanceof Cmd.Unary r && r.op() == Cmd.UnaryOp.REPEAT && r.body() instanceof Cmd.Seq body)
                || body.items().size() != 4 || !(body.items().get(1) instanceof Cmd.Substring sub)
                || !(body.items().get(3) instanceof Cmd.AmongCmd a) || sub.among()[0] != a.among()) {
            return null;
        }
        Among among = a.among();
        List<Rule> rules = new ArrayList<>();
        List<Among.Entry> kept = new ArrayList<>();
        boolean hasDefault = false;
        for (Among.Entry e : among.entries()) {
            Cmd action = e.action() < 0 ? null : among.actions().get(e.action());
            if (e.text().isEmpty()) {
                hasDefault |= action != null && isNext(action);
                kept.add(e);
                continue;
            }
            Rule rule = e.guard() == null && action != null ? amongEntry(e.text(), action) : null;
            if (rule != null && rule.right() == null && !rule.replacement().equals(e.text())) {
                rules.add(rule);
            } else {
                kept.add(e);
            }
        }
        if (!hasDefault || rules.isEmpty() || kept.size() == among.entries().size()) {
            return null;
        }
        rules.sort(Comparator.comparingInt((Rule x) -> -x.pattern().size()));
        Among rest = new Among(among.id(), List.copyOf(kept), among.actions(), among.boundToSubstring());
        Map<Cmd, Cmd> rewrites = new java.util.IdentityHashMap<>();
        rewrites.put(sub, new Cmd.Substring(new Among[] {rest}));
        rewrites.put(a, new Cmd.AmongCmd(rest));
        return new Candidate(step, true, List.of(new Pass(false, rules)), description, parent, rewrites);
    }

    /** Tells whether the items before {@code index} only set flags, so the item sees the raw word. */
    private static boolean atStart(List<Cmd> items, int index) {
        for (int i = 0; i < index; i++) {
            if (!(items.get(i) instanceof Cmd.Bool b) || b.kind() == Cmd.BoolKind.TEST
                    || b.kind() == Cmd.BoolKind.TEST_NOT) {
                return false;
            }
        }
        return true;
    }

    /** Marks a raw word found in a whole-word exception list. */
    private static final char WORD_MARKER = '\uE0FF';

    /**
     * Moves a whole-word exception list, {@code [substring] atlimit among ( 'word' (<- 'stem') 'other' ... )}
     * run on the raw word, into the input filter: the filter puts a marker before a word that is exactly
     * one of the entries, and the grammar keeps the list with the marker in front of every entry. A
     * later filter that rewrites characters then cannot turn another word into an exception (Early
     * Modern English must not treat 'ſingly' as 'singly').
     *
     * @return the candidate, or {@code null} if the command is not such a list
     */
    private Candidate wholeWordMarker(Cmd item) {
        if (!(item instanceof Cmd.Call k) || grammar.routine(k.name()).backward()
                || !(grammar.routine(k.name()).body() instanceof Cmd.Seq body) || body.items().size() != 5
                || !(body.items().get(0) instanceof Cmd.Slice open) || !(body.items().get(1) instanceof Cmd.Substring sub)
                || !(body.items().get(2) instanceof Cmd.Slice close) || open.left() == close.left()
                || !(body.items().get(3) instanceof Cmd.Compare atLimit)
                || !(atLimit.left() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Cursor)
                || !(atLimit.right() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Limit) || !atLimit.op().equals(">=")
                || !(body.items().get(4) instanceof Cmd.AmongCmd a) || sub.among()[0] != a.among()) {
            return null;
        }
        Among among = a.among();
        List<Rule> rules = new ArrayList<>();
        List<Among.Entry> entries = new ArrayList<>();
        List<Cmd> actions = new ArrayList<>(among.actions());
        String marker = String.valueOf(WORD_MARKER);
        for (Among.Entry e : among.entries()) {
            if (e.text().isEmpty() || e.guard() != null) {
                return null;
            }
            int action = e.action();
            if (action < 0) {
                // The slice now holds the marker too, so an entry that keeps the word must write it back.
                actions.add(new Cmd.StringOp(Cmd.StringOpKind.SLICE_FROM, e.text(), 0));
                action = actions.size() - 1;
            } else if (!(among.actions().get(action) instanceof Cmd.StringOp op)
                    || op.op() != Cmd.StringOpKind.SLICE_FROM || op.literal() == null) {
                return null;
            }
            entries.add(new Among.Entry(marker + e.text(), null, action));
            List<CharClass> pattern = new ArrayList<>();
            for (char ch : e.text().toCharArray()) {
                pattern.add(CharClass.of(String.valueOf(ch)));
            }
            rules.add(new Rule(new Context(true, null), pattern, new Context(true, null), marker + e.text()));
        }
        Among reader = new Among(among.id(), List.copyOf(entries), List.copyOf(actions), true);
        Cmd read = new Cmd.Seq(List.of(open, new Cmd.Substring(new Among[] {reader}), close, atLimit,
                new Cmd.AmongCmd(reader)));
        Map<Cmd, Cmd> rewrites = new java.util.IdentityHashMap<>();
        rewrites.put(item, read);
        return new Candidate(item, true, List.of(new Pass(false, rules)), k.name() + " (marker)", null, rewrites);
    }

    /** First private-use character used to mark the outcome of a start test in the input filter. */
    private static final char MARKER = '\uE000';

    /**
     * Moves a test of the raw word's beginning into the input filter, for {@code do R} where R is {@code
     * [substring] among ( 'text' ($(len > n) set f unset g ...) ... )}: Arabic decides "noun with a
     * definite article" from the raw prefix and length before it normalises the word, which keeps the
     * normalisation out of the filter unless the decision is taken first. The filter writes a marker
     * character for the action at the start of matching words of sufficient length; the grammar keeps a
     * test that reads the marker, sets the flags and deletes it.
     *
     * @return the candidate, or {@code null} if the command is not such a test
     */
    private Candidate startFlags(Cmd item) {
        Cmd target = item instanceof Cmd.Unary u && (u.op() == Cmd.UnaryOp.DO || u.op() == Cmd.UnaryOp.TRY)
                ? u.body() : null;
        if (!(target instanceof Cmd.Call k) || grammar.routine(k.name()).backward()
                || !(grammar.routine(k.name()).body() instanceof Cmd.Seq body) || body.items().size() != 4
                || !(body.items().get(0) instanceof Cmd.Slice open) || !(body.items().get(1) instanceof Cmd.Substring sub)
                || !(body.items().get(2) instanceof Cmd.Slice close) || open.left() == close.left()
                || !(body.items().get(3) instanceof Cmd.AmongCmd a) || sub.among()[0] != a.among()) {
            return null;
        }
        Among among = a.among();
        Map<Integer, List<Rule>> byLength = new java.util.TreeMap<>();
        List<Among.Entry> markers = new ArrayList<>();
        List<Cmd> actions = new ArrayList<>();
        Map<Integer, Integer> markerAction = new HashMap<>();
        for (Among.Entry e : among.entries()) {
            if (e.text().isEmpty() || e.guard() != null || e.action() < 0) {
                return null;
            }
            Cmd action = among.actions().get(e.action());
            List<Cmd> steps = action instanceof Cmd.Seq sq ? sq.items() : List.of(action);
            int minLength = 0;
            List<Cmd> flags = new ArrayList<>();
            for (int i = 0; i < steps.size(); i++) {
                Cmd step = steps.get(i);
                if (i == 0 && step instanceof Cmd.Compare cmp && cmp.left() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Size
                        && cmp.right() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Num n
                        && (cmp.op().equals(">") || cmp.op().equals(">="))) {
                    minLength = cmp.op().equals(">") ? n.value() + 1 : n.value();
                } else if (step instanceof Cmd.Bool b && (b.kind() == Cmd.BoolKind.SET
                        || b.kind() == Cmd.BoolKind.UNSET)) {
                    flags.add(step);
                } else {
                    return null;
                }
            }
            // Entries that are prefixes of each other would need the among's longest-match rule.
            for (Among.Entry other : among.entries()) {
                if (other != e && other.text().startsWith(e.text())) {
                    return null;
                }
            }
            Integer act = markerAction.get(e.action());
            if (act == null) {
                List<Cmd> readSteps = new ArrayList<>();
                readSteps.add(new Cmd.StringOp(Cmd.StringOpKind.SLICE_FROM, "", 0));
                readSteps.addAll(flags);
                actions.add(new Cmd.Seq(List.copyOf(readSteps)));
                act = actions.size() - 1;
                markerAction.put(e.action(), act);
                markers.add(new Among.Entry(String.valueOf((char) (MARKER + act)), null, act));
            }
            String marker = String.valueOf((char) (MARKER + act));
            List<CharClass> pattern = new ArrayList<>();
            for (char ch : e.text().toCharArray()) {
                pattern.add(CharClass.of(String.valueOf(ch)));
            }
            byLength.computeIfAbsent(minLength, x -> new ArrayList<>())
                    .add(new Rule(new Context(true, null), pattern, null, marker + e.text()));
        }
        List<Pass> passes = new ArrayList<>();
        byLength.forEach((minLength, rules) -> passes.add(new Pass(false, rules, minLength)));
        Among reader = new Among(among.id(), List.copyOf(markers), List.copyOf(actions), true);
        Cmd read = new Cmd.Unary(Cmd.UnaryOp.DO, new Cmd.Seq(List.of(new Cmd.Slice(true),
                new Cmd.Substring(new Among[] {reader}), new Cmd.Slice(false), new Cmd.AmongCmd(reader))));
        Map<Cmd, Cmd> rewrites = new java.util.IdentityHashMap<>();
        rewrites.put(item, read);
        return new Candidate(item, true, passes, k.name() + " (marker)", null, rewrites);
    }

    private static boolean isNext(Cmd action) {
        return action instanceof Cmd.Hop h && h.distance() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Num n
                && n.value() == 1;
    }

    private Rule amongEntry(String text, Cmd action) {
        List<CharClass> pattern = new ArrayList<>();
        for (char ch : text.toCharArray()) {
            pattern.add(CharClass.of(String.valueOf(ch)));
        }
        List<Cmd> steps = action instanceof Cmd.Seq s ? s.items() : List.of(action);
        Context right = null;
        String replacement = text;
        for (Cmd step : steps) {
            if (step instanceof Cmd.Const k && k.value()) {
                continue;
            }
            if (step instanceof Cmd.StringOp op && op.op() == Cmd.StringOpKind.SLICE_FROM && op.literal() != null) {
                replacement = op.literal();
            } else if (step instanceof Cmd.Unary u && u.op() == Cmd.UnaryOp.NOT && singleClass(u.body()) != null
                    && right == null) {
                right = new Context(true, singleClass(u.body()).complement());
            } else {
                return null;
            }
        }
        return new Rule(null, pattern, right, replacement);
    }

    // ---------------------------------------------------------------- the reduced grammar

    private Grammar withoutCommands(Map<Cmd, Cmd> removed) {
        if (removed.isEmpty()) {
            return grammar;
        }
        Map<String, Grammar.Routine> routines = new HashMap<>();
        for (Grammar.Routine r : grammar.routines().values()) {
            routines.put(r.name(), new Grammar.Routine(r.name(), replace(r.body(), removed), r.backward()));
        }
        return new Grammar(Map.copyOf(routines), grammar.externals(), grammar.groupings(), grammar.integers(),
                grammar.booleans(), grammar.strings(), grammar.literalChars());
    }

    private static Cmd replace(Cmd c, Map<Cmd, Cmd> removed) {
        Cmd swapped = removed.get(c);
        if (swapped != null) {
            return swapped;
        }
        return switch (c) {
            case Cmd.Seq s -> new Cmd.Seq(s.items().stream().map(i -> replace(i, removed)).toList());
            case Cmd.Or o -> new Cmd.Or(o.items().stream().map(i -> replace(i, removed)).toList());
            case Cmd.And a -> new Cmd.And(a.items().stream().map(i -> replace(i, removed)).toList());
            case Cmd.Unary u -> new Cmd.Unary(u.op(), replace(u.body(), removed));
            default -> c;
        };
    }

    // ---------------------------------------------------------------- test words

    /**
     * Returns test words that a filter could confuse with the grammar's own literals: each literal with
     * one occurrence of a rule's replacement written as the rule's pattern ('singly' as 'ſingly' when a
     * rule maps 'ſ' to 's'). A grammar that compares the raw word with such literals before rewriting it
     * behaves differently on them, and random words rarely hit them.
     */
    private List<String> preimageWords(List<Candidate> candidates) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Candidate c : candidates) {
            for (Pass p : c.passes) {
                for (Rule r : p.rules()) {
                    StringBuilder pattern = new StringBuilder();
                    boolean literal = true;
                    for (CharClass cls : r.pattern()) {
                        literal &= !cls.negated() && cls.chars().length == 1;
                        if (literal) {
                            pattern.append(cls.chars()[0]);
                        }
                    }
                    String rep = r.replacement();
                    // Upper-case characters are the grammars' internal marks, never input.
                    if (!literal || rep.isEmpty()
                            || !pattern.toString().equals(pattern.toString().toLowerCase(java.util.Locale.ROOT))) {
                        continue;
                    }
                    for (String f : fragments) {
                        for (int k = f.indexOf(rep); k >= 0; k = f.indexOf(rep, k + 1)) {
                            out.add(f.substring(0, k) + pattern + f.substring(k + rep.length()));
                            if (out.size() > 50_000) {
                                return new ArrayList<>(out);
                            }
                        }
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private List<String> testWords(long seed) {
        List<String> fragments = new ArrayList<>();
        StringBuilder alphabet = new StringBuilder();
        for (char ch : grammar.literalChars().toCharArray()) {
            // Snowball stems lower-case words; upper-case characters are the grammars' internal marks.
            if (!Character.isWhitespace(ch) && Character.toLowerCase(ch) == ch) {
                alphabet.append(ch);
            }
        }
        alphabet.append("bxж");
        collectLiterals(grammar, fragments);
        fragments.removeIf(f -> !f.equals(f.toLowerCase(java.util.Locale.ROOT)));
        // The routines come in no fixed order; sorted fragments keep the test words, and so the
        // decomposition, the same from run to run.
        fragments = new ArrayList<>(new java.util.TreeSet<>(fragments));
        this.fragments = fragments;
        List<String> words = new ArrayList<>();
        String a = alphabet.toString();
        words.add("");
        for (int len = 1; len <= 3; len++) {
            int total = (int) Math.min(Math.pow(a.length(), len), 200_000);
            Random r = new Random(seed + len);
            for (int n = 0; n < total; n++) {
                StringBuilder w = new StringBuilder();
                for (int i = 0; i < len; i++) {
                    w.append(a.charAt(r.nextInt(a.length())));
                }
                words.add(w.toString());
            }
        }
        Random r = new Random(seed);
        for (int n = 0; n < 60_000; n++) {
            StringBuilder w = new StringBuilder();
            int target = 4 + r.nextInt(12);
            while (w.length() < target) {
                if (!fragments.isEmpty() && r.nextInt(3) == 0) {
                    w.append(fragments.get(r.nextInt(fragments.size())));
                } else {
                    w.append(a.charAt(r.nextInt(a.length())));
                }
            }
            words.add(w.toString());
        }
        return words;
    }

    private static void collectLiterals(Grammar g, List<String> out) {
        for (Grammar.Routine r : g.routines().values()) {
            literals(r.body(), out);
        }
    }

    private static void literals(Cmd c, List<String> out) {
        switch (c) {
            case Cmd.Seq s -> s.items().forEach(i -> literals(i, out));
            case Cmd.Or o -> o.items().forEach(i -> literals(i, out));
            case Cmd.And a -> a.items().forEach(i -> literals(i, out));
            case Cmd.Unary u -> literals(u.body(), out);
            case Cmd.Loop l -> literals(l.body(), out);
            case Cmd.SetLimit s -> {
                literals(s.limiter(), out);
                literals(s.body(), out);
            }
            case Cmd.Literal l -> out.add(l.text());
            case Cmd.AmongCmd a -> {
                a.among().entries().forEach(e -> {
                    if (!e.text().isEmpty()) {
                        out.add(e.text());
                    }
                });
                a.among().actions().forEach(i -> literals(i, out));
            }
            default -> { }
        }
    }
}
