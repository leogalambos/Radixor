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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rewrites the character-normalising loops of a grammar so that the explorer keeps track of which input
 * character a rewritten character came from.
 *
 * <p>Grammars normalise characters with a stream loop such as {@code repeat ( [substring] among ( 'á'
 * (<- 'a' set foreign) ... '' (next) ) )} (Esperanto accents, Arabic letter forms). Executed literally,
 * every rewrite puts a literal into the buffer, so a word with rewritten characters at different
 * positions ends in a different machine state: the states multiply with the word length. Here each
 * single-character entry that writes a single character, and the {@code next} that passes any other
 * character, instead applies one character map {@code M} to the cell (see {@link Cmd.MapSlice}): the
 * cell then reads "M of the input character at this position", the same for every word, and the runs
 * stay together. Characters the map does not change are left as they are, so the result is identical.
 *
 * <p>Single-character entries that write one character or leave the slice alone (setting flags is fine)
 * are mapped; every other entry keeps its action, and the loop's behaviour is unchanged.
 */
final class StreamMaps {
    private final CharMaps registry;

    StreamMaps(final CharMaps registry) {
        this.registry = registry;
    }

    /**
     * The rewritten grammar and the maps its loops apply.
     *
     * @param grammar the grammar
     * @param maps the ids of the one-to-one maps put into loops, in no particular order
     * @param pairs the map pairs that expand one character into two, as {loop's one-to-one map, first,
     *     second} ids
     */
    record Result(Grammar grammar, List<Integer> maps, List<int[]> pairs) { }

    /**
     * Rewrites every eligible stream loop of a grammar, reporting the maps used.
     *
     * @param grammar the grammar
     * @return the rewritten grammar (the grammar itself if nothing qualifies) and its maps
     */
    Result rewrite(Grammar grammar) {
        List<Integer> maps = new ArrayList<>();
        List<int[]> pairs = new ArrayList<>();
        Map<String, Grammar.Routine> routines = new HashMap<>();
        boolean changed = false;
        for (String routineName : new java.util.TreeSet<>(grammar.routines().keySet())) {
            final Grammar.Routine r = grammar.routines().get(routineName);
            Cmd body = rewrite(r.body(), maps, pairs);
            changed |= body != r.body();
            routines.put(r.name(), new Grammar.Routine(r.name(), body, r.backward()));
        }
        return new Result(changed ? new Grammar(Map.copyOf(routines), grammar.externals(), grammar.groupings(),
                grammar.integers(), grammar.booleans(), grammar.strings(), grammar.literalChars()) : grammar,
                List.copyOf(maps), List.copyOf(pairs));
    }

    private Cmd rewrite(Cmd c, List<Integer> maps, List<int[]> pairs) {
        return switch (c) {
            case Cmd.Unary u when u.op() == Cmd.UnaryOp.REPEAT -> {
                Cmd loop = loop(u.body(), maps, pairs);
                yield loop != null ? new Cmd.Unary(Cmd.UnaryOp.REPEAT, loop)
                        : same(u, rewrite(u.body(), maps, pairs));
            }
            case Cmd.Unary u -> same(u, rewrite(u.body(), maps, pairs));
            case Cmd.Seq s -> {
                List<Cmd> items = rewriteAll(s.items(), maps, pairs);
                yield items == s.items() ? s : new Cmd.Seq(items);
            }
            case Cmd.Or o -> {
                List<Cmd> items = rewriteAll(o.items(), maps, pairs);
                yield items == o.items() ? o : new Cmd.Or(items);
            }
            case Cmd.And a -> {
                List<Cmd> items = rewriteAll(a.items(), maps, pairs);
                yield items == a.items() ? a : new Cmd.And(items);
            }
            default -> c;
        };
    }

    /**
     * Returns what the grammar's loops do to each character they change, composed in the order the
     * external routine runs them: a character mapped by the first loop and again by a later one gets
     * both, an expanded character gets the later maps on each of its two characters.
     *
     * @param result the rewrite
     * @param external the external routine
     * @return each changed character and the text the loops make of it
     */
    Map<Character, String> composedOutput(Result result, String external) {
        Map<Integer, int[]> pairBySingle = new HashMap<>();
        result.pairs().forEach(p -> pairBySingle.put(p[0], new int[] {p[1], p[2]}));
        List<int[]> loops = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        order(result.grammar().routine(external).body(), result.grammar(), new java.util.HashSet<>(), seen, loops,
                pairBySingle);
        java.util.Set<Character> domain = new java.util.TreeSet<>();
        for (int[] loop : loops) {
            for (int id : loop) {
                if (id != 0) {
                    for (char c : this.registry.get(id).from()) {
                        domain.add(c);
                    }
                }
            }
        }
        Map<Character, String> output = new java.util.LinkedHashMap<>();
        for (char c : domain) {
            String text = String.valueOf(c);
            for (int[] loop : loops) {
                StringBuilder next = new StringBuilder();
                for (char ch : text.toCharArray()) {
                    CharMaps.CharMap first = loop[1] == 0 ? null : this.registry.get(loop[1]);
                    if (first != null && java.util.Arrays.binarySearch(first.from(), ch) >= 0) {
                        next.append(first.apply(ch)).append(this.registry.get(loop[2]).apply(ch));
                    } else {
                        next.append(this.registry.get(loop[0]).apply(ch));
                    }
                }
                text = next.toString();
            }
            if (!text.equals(String.valueOf(c))) {
                output.put(c, text);
            }
        }
        return output;
    }

    /** Collects the loops' maps as {single, first, second} in the order the routines run them. */
    private static void order(Cmd c, Grammar g, java.util.Set<String> visiting, java.util.Set<Integer> seen,
            List<int[]> loops, Map<Integer, int[]> pairBySingle) {
        switch (c) {
            case Cmd.MapNext m -> loop(m.map(), seen, loops, pairBySingle);
            case Cmd.MapSlice m -> {
                if (m.second() == 0) {
                    loop(m.map(), seen, loops, pairBySingle);
                }
            }
            case Cmd.Seq x -> x.items().forEach(i -> order(i, g, visiting, seen, loops, pairBySingle));
            case Cmd.Or x -> x.items().forEach(i -> order(i, g, visiting, seen, loops, pairBySingle));
            case Cmd.And x -> x.items().forEach(i -> order(i, g, visiting, seen, loops, pairBySingle));
            case Cmd.Unary x -> order(x.body(), g, visiting, seen, loops, pairBySingle);
            case Cmd.Loop x -> order(x.body(), g, visiting, seen, loops, pairBySingle);
            case Cmd.SetLimit x -> {
                order(x.limiter(), g, visiting, seen, loops, pairBySingle);
                order(x.body(), g, visiting, seen, loops, pairBySingle);
            }
            case Cmd.Call k -> {
                if (visiting.add(k.name())) {
                    order(g.routine(k.name()).body(), g, visiting, seen, loops, pairBySingle);
                }
            }
            case Cmd.AmongCmd a -> a.among().actions().forEach(i -> order(i, g, visiting, seen, loops, pairBySingle));
            default -> { }
        }
    }

    /** Records a loop, known by its one-to-one map, with the expanding pair it may have. */
    private static void loop(int single, java.util.Set<Integer> seen, List<int[]> loops,
            Map<Integer, int[]> pairBySingle) {
        if (seen.add(single)) {
            int[] pair = pairBySingle.getOrDefault(single, new int[] {0, 0});
            loops.add(new int[] {single, pair[0], pair[1]});
        }
    }

    private static Cmd same(Cmd.Unary u, Cmd body) {
        return body == u.body() ? u : new Cmd.Unary(u.op(), body);
    }

    private List<Cmd> rewriteAll(List<Cmd> items, List<Integer> maps, List<int[]> pairs) {
        List<Cmd> out = new ArrayList<>(items.size());
        boolean changed = false;
        for (Cmd i : items) {
            Cmd r = rewrite(i, maps, pairs);
            changed |= r != i;
            out.add(r);
        }
        return changed ? out : items;
    }

    /**
     * Rewrites the body of a stream loop, {@code [substring] among ( ... '' (next) )} or {@code (
     * [substring] among ( ... ) ) or next}.
     *
     * @return the new body, or {@code null} if the body is not such a loop
     */
    private Cmd loop(Cmd body, List<Integer> maps, List<int[]> pairs) {
        Cmd.Seq scan;
        boolean nextAlternative = false;
        if (body instanceof Cmd.Or o && o.items().size() == 2 && isNext(o.items().get(1))) {
            Cmd first = o.items().get(0);
            if (first instanceof Cmd.Seq one && one.items().size() == 1 && one.items().get(0) instanceof Cmd.Seq in) {
                first = in;
            }
            if (!(first instanceof Cmd.Seq s)) {
                return null;
            }
            scan = s;
            nextAlternative = true;
        } else if (body instanceof Cmd.Seq s) {
            scan = s;
        } else {
            return null;
        }
        if (scan.items().size() != 4 || !(scan.items().get(0) instanceof Cmd.Slice open)
                || !(scan.items().get(1) instanceof Cmd.Substring sub)
                || !(scan.items().get(2) instanceof Cmd.Slice close) || open.left() == close.left()
                || !(scan.items().get(3) instanceof Cmd.AmongCmd a) || sub.among()[0] != a.among()) {
            return null;
        }
        Among among = a.among();
        Map<Character, Character> single = new HashMap<>();
        Map<Character, Character> firstOfTwo = new HashMap<>();
        Map<Character, Character> secondOfTwo = new HashMap<>();
        java.util.Set<String> eligible = new java.util.HashSet<>();
        java.util.Set<String> expanding = new java.util.HashSet<>();
        boolean hasDefault = false;
        for (Among.Entry e : among.entries()) {
            Cmd action = e.action() < 0 ? null : among.actions().get(e.action());
            if (e.text().isEmpty()) {
                if (action == null || !isNext(action) || nextAlternative) {
                    return null;
                }
                hasDefault = true;
                continue;
            }
            if (e.text().length() != 1) {
                continue;
            }
            String image = e.guard() == null ? image(action) : null;
            if (image == null) {
                // Deleting or otherwise rewriting entries keep their action.
                continue;
            }
            char c = e.text().charAt(0);
            if (image.length() == 2) {
                expanding.add(e.text());
                firstOfTwo.put(c, image.charAt(0));
                secondOfTwo.put(c, image.charAt(1));
            } else {
                eligible.add(e.text());
                single.put(c, image.isEmpty() ? c : image.charAt(0));
            }
        }
        if (!hasDefault && !nextAlternative) {
            return null;
        }
        CharMaps.CharMap map = CharMaps.CharMap.of(single);
        if (map.from().length == 0 && expanding.isEmpty()) {
            return null;
        }
        int id = this.registry.register(map);
        maps.add(id);
        int firstId = 0;
        int secondId = 0;
        if (!expanding.isEmpty()) {
            firstId = this.registry.register(identityElsewhere(firstOfTwo));
            secondId = this.registry.register(identityElsewhere(secondOfTwo));
            pairs.add(new int[] {id, firstId, secondId});
        }
        List<Cmd> actions = new ArrayList<>(among.actions());
        List<Among.Entry> entries = new ArrayList<>();
        // Mapped copies of actions, by original action (-1 for entries without one).
        Map<Integer, Integer> mappedAction = new HashMap<>();
        int nextAction = -1;
        for (Among.Entry e : among.entries()) {
            if (e.text().isEmpty()) {
                if (nextAction < 0) {
                    actions.add(new Cmd.MapNext(id));
                    nextAction = actions.size() - 1;
                }
                entries.add(new Among.Entry(e.text(), e.guard(), nextAction));
            } else if (eligible.contains(e.text())) {
                int key = e.action();
                Integer target = mappedAction.get(key);
                if (target == null) {
                    actions.add(mapped(key < 0 ? null : among.actions().get(key), new Cmd.MapSlice(id, 0)));
                    target = actions.size() - 1;
                    mappedAction.put(key, target);
                }
                entries.add(new Among.Entry(e.text(), e.guard(), target));
            } else if (expanding.contains(e.text())) {
                actions.add(mapped(among.actions().get(e.action()), new Cmd.MapSlice(firstId, secondId)));
                entries.add(new Among.Entry(e.text(), e.guard(), actions.size() - 1));
            } else {
                entries.add(e);
            }
        }
        Among rewritten = new Among(among.id(), List.copyOf(entries), List.copyOf(actions), among.boundToSubstring());
        Cmd.Seq newScan = new Cmd.Seq(List.of(scan.items().get(0), new Cmd.Substring(new Among[] {rewritten}),
                scan.items().get(2), new Cmd.AmongCmd(rewritten)));
        return nextAlternative ? new Cmd.Or(List.of(newScan, new Cmd.MapNext(id))) : newScan;
    }

    /** A map of the given characters, the identity elsewhere (identity pairs are kept as changes). */
    private static CharMaps.CharMap identityElsewhere(Map<Character, Character> pairs) {
        java.util.TreeMap<Character, Character> sorted = new java.util.TreeMap<>(pairs);
        char[] f = new char[sorted.size()];
        char[] t = new char[sorted.size()];
        int i = 0;
        for (Map.Entry<Character, Character> e : sorted.entrySet()) {
            f[i] = e.getKey();
            t[i++] = e.getValue();
        }
        return new CharMaps.CharMap(f, t);
    }

    /**
     * Returns the text (one or two characters) an action writes over the one-character slice, the empty
     * string if it only sets flags, or {@code null} if it does anything else.
     */
    private static String image(Cmd action) {
        if (action == null) {
            return "";
        }
        List<Cmd> steps = action instanceof Cmd.Seq s ? s.items() : List.of(action);
        String written = "";
        for (int i = 0; i < steps.size(); i++) {
            Cmd step = steps.get(i);
            if (i == 0 && step instanceof Cmd.StringOp op && op.op() == Cmd.StringOpKind.SLICE_FROM
                    && op.literal() != null && (op.literal().length() == 1 || op.literal().length() == 2)) {
                written = op.literal();
            } else if (!(step instanceof Cmd.Bool b && b.kind() != Cmd.BoolKind.TEST
                    && b.kind() != Cmd.BoolKind.TEST_NOT) && !(step instanceof Cmd.Const k && k.value())) {
                return null;
            }
        }
        return written;
    }

    /** The action with its write replaced by the map, or the map put before its flag settings. */
    private static Cmd mapped(Cmd action, Cmd.MapSlice map) {
        List<Cmd> steps = new ArrayList<>();
        steps.add(map);
        if (action != null) {
            List<Cmd> old = action instanceof Cmd.Seq s ? s.items() : List.of(action);
            for (Cmd step : old) {
                if (!(step instanceof Cmd.StringOp)) {
                    steps.add(step);
                }
            }
        }
        return steps.size() == 1 ? steps.get(0) : new Cmd.Seq(List.copyOf(steps));
    }

    private static boolean isNext(Cmd c) {
        return c instanceof Cmd.Hop h && h.distance() instanceof org.egothor.stemmer.snowball.compiler.snowball.AExpr.Num n && n.value() == 1;
    }
}
