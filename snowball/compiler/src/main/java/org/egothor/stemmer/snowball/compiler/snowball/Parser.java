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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses the Snowball language (https://snowballstem.org/compiler/snowman.html) into a
 * {@link Grammar}.
 *
 * <p>The accepted language covers what the stemmers shipped with Snowball use: declarations,
 * {@code stringescapes}, {@code stringdef} (including {@code hex} and {@code decimal}),
 * groupings, routines, {@code backwardmode}, and every command except {@code reverse},
 * {@code =>}, the {@code $s C} string-variable mode, and among prefix commands, which are rejected
 * with a {@link GrammarException}. Precedence and desugaring follow the reference analyser: {@code or}
 * and {@code and} are left-associative with equal precedence and bind single commands.
 */
public final class Parser {

    private static final Set<String> KEYWORDS = Set.of("as", "do", "or", "and", "not", "test", "try", "fail",
            "goto", "gopast", "repeat", "loop", "atleast", "insert", "attach", "delete", "hop", "next",
            "setmark", "tomark", "atmark", "tolimit", "atlimit", "setlimit", "for", "backwards", "reverse",
            "substring", "among", "set", "unset", "non", "true", "false", "define", "routines", "externals",
            "integers", "booleans", "strings", "groupings", "stringescapes", "stringdef", "backwardmode",
            "cursor", "limit", "size", "sizeof", "len", "lenof", "maxint", "minint", "get", "hex", "decimal");

    private static final String[] SYMBOLS = {"<-", "->", "<+", "=>", "==", "!=", "<=", ">=", "+=", "-=", "*=",
        "/=", "(", ")", "[", "]", "$", "=", "<", ">", "+", "-", "*", "/", "?", ","};

    private enum Kind { NAME, STR, NUM, SYM, EOF }

    private record Token(Kind kind, String text, int line) { }

    private final String src;
    private int pos;
    private int line = 1;
    private Token peeked;

    private char escOpen;
    private char escClose;
    private final Map<String, String> stringDefs = new HashMap<>();
    private final StringBuilder literalChars = new StringBuilder();

    private final Map<String, String> types = new HashMap<>();
    private final List<String> externals = new ArrayList<>();
    private final List<String> integers = new ArrayList<>();
    private final List<String> booleans = new ArrayList<>();
    private final List<String> strings = new ArrayList<>();
    private final Map<String, String> groupings = new LinkedHashMap<>();
    private final Map<String, Grammar.Routine> routines = new LinkedHashMap<>();

    private boolean backward;
    private Among[] pendingSubstring;
    private int amongCount;

    private Parser(String src) {
        this.src = src;
    }

    /**
     * Parses a Snowball program.
     *
     * @param source the program text; must not be {@code null}
     * @return the parsed grammar
     * @throws GrammarException if the program is malformed or uses an unsupported construct
     */
    public static Grammar parse(String source) {
        Parser p = new Parser(source);
        p.program();
        Set<String> chars = new LinkedHashSet<>();
        p.literalChars.chars().forEach(c -> chars.add(String.valueOf((char) c)));
        return new Grammar(Map.copyOf(p.routines), List.copyOf(p.externals), Map.copyOf(p.groupings),
                List.copyOf(p.integers), List.copyOf(p.booleans), List.copyOf(p.strings), String.join("", chars));
    }

    private void program() {
        while (peek().kind != Kind.EOF) {
            topLevel();
        }
    }

    private void topLevel() {
        Token t = next();
        switch (t.text) {
            case "routines", "externals", "integers", "booleans", "strings", "groupings" -> declare(t.text);
            case "stringescapes" -> {
                escOpen = rawChar();
                escClose = rawChar();
            }
            case "stringdef" -> stringDef();
            case "define" -> define();
            case "backwardmode" -> {
                expectSym("(");
                boolean saved = backward;
                backward = true;
                while (!isSym(peek(), ")")) {
                    topLevel();
                }
                next();
                backward = saved;
            }
            default -> throw error(t, "unexpected '" + t.text + "' at top level");
        }
    }

    private void declare(String kind) {
        expectSym("(");
        while (!isSym(peek(), ")")) {
            Token n = expect(Kind.NAME);
            String type = switch (kind) {
                case "externals", "routines" -> "routine";
                case "integers" -> "integer";
                case "booleans" -> "boolean";
                case "strings" -> "string";
                default -> "grouping";
            };
            types.put(n.text, type);
            switch (kind) {
                case "externals" -> externals.add(n.text);
                case "integers" -> integers.add(n.text);
                case "booleans" -> booleans.add(n.text);
                case "strings" -> strings.add(n.text);
                default -> { }
            }
        }
        next();
    }

    private void stringDef() {
        String name = rawWord();
        Token t = next();
        String value;
        if (t.kind == Kind.NAME && (t.text.equals("hex") || t.text.equals("decimal"))) {
            Token s = expect(Kind.STR);
            int radix = t.text.equals("hex") ? 16 : 10;
            StringBuilder sb = new StringBuilder();
            for (String part : s.text.trim().split("\\s+")) {
                if (!part.isEmpty()) {
                    sb.appendCodePoint(Integer.parseInt(part, radix));
                }
            }
            value = sb.toString();
        } else if (t.kind == Kind.STR) {
            value = t.text;
        } else {
            throw error(t, "string expected in stringdef");
        }
        stringDefs.put(name, value);
        // A stringdef names a letter of the language even if no rule uses it (Czech defines ď this way).
        literalChars.append(value);
    }

    private void define() {
        Token name = expect(Kind.NAME);
        String type = types.get(name.text);
        if (isName(peek(), "as")) {
            next();
            if (!"routine".equals(type)) {
                throw error(name, "'" + name.text + "' is not declared as a routine or external");
            }
            pendingSubstring = null;
            Cmd body = chained(command());
            routines.put(name.text, new Grammar.Routine(name.text, body, backward));
            return;
        }
        if (!"grouping".equals(type)) {
            throw error(name, "'" + name.text + "' is not declared as a grouping");
        }
        StringBuilder members = new StringBuilder(groupingTerm());
        while (isSym(peek(), "+") || isSym(peek(), "-")) {
            boolean add = next().text.equals("+");
            String term = groupingTerm();
            if (add) {
                members.append(term);
            } else {
                for (char c : term.toCharArray()) {
                    int i;
                    while ((i = members.indexOf(String.valueOf(c))) >= 0) {
                        members.deleteCharAt(i);
                    }
                }
            }
        }
        groupings.put(name.text, members.toString());
        literalChars.append(members);
    }

    private String groupingTerm() {
        Token t = next();
        if (t.kind == Kind.STR) {
            return t.text;
        }
        if (t.kind == Kind.NAME && groupings.containsKey(t.text)) {
            return groupings.get(t.text);
        }
        throw error(t, "string or defined grouping expected");
    }

    private Cmd chained(Cmd first) {
        Cmd q = first;
        while (isName(peek(), "or") || isName(peek(), "and")) {
            boolean or = next().text.equals("or");
            List<Cmd> items = new ArrayList<>();
            items.add(q);
            items.add(command());
            while (isName(peek(), or ? "or" : "and")) {
                next();
                items.add(command());
            }
            q = or ? new Cmd.Or(items) : new Cmd.And(items);
        }
        return q;
    }

    private Cmd commandList() {
        List<Cmd> items = new ArrayList<>();
        while (!isSym(peek(), ")")) {
            if (peek().kind == Kind.EOF) {
                throw error(peek(), "')' expected");
            }
            items.add(chained(command()));
        }
        next();
        return items.size() == 1 ? items.get(0) : new Cmd.Seq(List.copyOf(items));
    }

    private Cmd command() {
        Token t = next();
        if (t.kind == Kind.STR) {
            literalChars.append(t.text);
            return new Cmd.Literal(t.text);
        }
        if (t.kind == Kind.SYM) {
            return symbolCommand(t);
        }
        if (t.kind != Kind.NAME) {
            throw error(t, "command expected");
        }
        switch (t.text) {
            case "not" -> {
                return new Cmd.Unary(Cmd.UnaryOp.NOT, command());
            }
            case "test" -> {
                return new Cmd.Unary(Cmd.UnaryOp.TEST, command());
            }
            case "try" -> {
                return new Cmd.Unary(Cmd.UnaryOp.TRY, command());
            }
            case "do" -> {
                return new Cmd.Unary(Cmd.UnaryOp.DO, command());
            }
            case "fail" -> {
                return new Cmd.Unary(Cmd.UnaryOp.FAIL, command());
            }
            case "repeat" -> {
                return new Cmd.Unary(Cmd.UnaryOp.REPEAT, command());
            }
            case "goto" -> {
                return new Cmd.Unary(Cmd.UnaryOp.GOTO, command());
            }
            case "gopast" -> {
                return new Cmd.Unary(Cmd.UnaryOp.GOPAST, command());
            }
            case "backwards" -> {
                boolean saved = backward;
                backward = true;
                Cmd body = command();
                backward = saved;
                return new Cmd.Unary(Cmd.UnaryOp.BACKWARDS, body);
            }
            case "loop", "atleast" -> {
                AExpr n = aexpr();
                return new Cmd.Loop(t.text.equals("atleast"), n, command());
            }
            case "setlimit" -> {
                Cmd limiter = command();
                Token f = next();
                if (!isName(f, "for")) {
                    throw error(f, "'for' expected after setlimit");
                }
                return new Cmd.SetLimit(limiter, command());
            }
            case "setmark" -> {
                return new Cmd.IntAssign(intVar(expect(Kind.NAME)), '=', new AExpr.Cursor());
            }
            case "atmark" -> {
                return new Cmd.Compare(new AExpr.Cursor(), "==", aexpr());
            }
            case "tomark" -> {
                return new Cmd.ToMark(aexpr());
            }
            case "hop" -> {
                return new Cmd.Hop(aexpr());
            }
            case "next" -> {
                return new Cmd.Hop(new AExpr.Num(1));
            }
            case "delete" -> {
                return new Cmd.StringOp(Cmd.StringOpKind.SLICE_FROM, "", -1);
            }
            case "insert" -> {
                return stringOp(Cmd.StringOpKind.INSERT);
            }
            case "attach" -> {
                return stringOp(Cmd.StringOpKind.ATTACH);
            }
            case "tolimit" -> {
                return new Cmd.ToLimit();
            }
            case "atlimit" -> {
                return new Cmd.Compare(new AExpr.Cursor(), backward ? "<=" : ">=", new AExpr.Limit());
            }
            case "substring" -> {
                pendingSubstring = new Among[1];
                return new Cmd.Substring(pendingSubstring);
            }
            case "among" -> {
                return among(t);
            }
            case "set", "unset" -> {
                return new Cmd.Bool(boolVar(expect(Kind.NAME)),
                        t.text.equals("set") ? Cmd.BoolKind.SET : Cmd.BoolKind.UNSET);
            }
            case "true" -> {
                return new Cmd.Const(true);
            }
            case "false" -> {
                return new Cmd.Const(false);
            }
            case "non" -> {
                if (isSym(peek(), "-")) {
                    next();
                }
                Token g = expect(Kind.NAME);
                if (!groupings.containsKey(g.text) && !"grouping".equals(types.get(g.text))) {
                    throw error(g, "grouping expected after non");
                }
                return new Cmd.GroupingTest(g.text, true);
            }
            case "reverse" -> throw new GrammarException(t.line(), "'reverse' is not supported", true);
            default -> {
                return nameCommand(t);
            }
        }
    }

    private Cmd symbolCommand(Token t) {
        switch (t.text) {
            case "(" -> {
                return commandList();
            }
            case "[" -> {
                return new Cmd.Slice(true);
            }
            case "]" -> {
                return new Cmd.Slice(false);
            }
            case "<-" -> {
                return stringOp(Cmd.StringOpKind.SLICE_FROM);
            }
            case "<+" -> {
                return stringOp(Cmd.StringOpKind.INSERT);
            }
            case "=" -> {
                return stringOp(Cmd.StringOpKind.ASSIGN);
            }
            case "->" -> {
                return new Cmd.SliceTo(stringVar(expect(Kind.NAME)));
            }
            case "?" -> {
                return new Cmd.Const(true);
            }
            case "$" -> {
                return dollar();
            }
            default -> throw error(t, "unexpected '" + t.text + "'");
        }
    }

    private Cmd dollar() {
        if (isSym(peek(), "(")) {
            next();
            AExpr left = aexpr();
            String op = comparison(next());
            AExpr right = aexpr();
            expectSym(")");
            return new Cmd.Compare(left, op, right);
        }
        Token n = expect(Kind.NAME);
        if ("string".equals(types.get(n.text))) {
            throw new GrammarException(n.line(), "the '$s C' string-variable mode is not supported", true);
        }
        int var = intVar(n);
        Token op = next();
        if (op.kind != Kind.SYM) {
            throw error(op, "operator expected after $" + n.text);
        }
        return switch (op.text) {
            case "=" -> new Cmd.IntAssign(var, '=', aexpr());
            case "+=", "-=", "*=", "/=" -> new Cmd.IntAssign(var, op.text.charAt(0), aexpr());
            default -> new Cmd.Compare(new AExpr.IntVar(var), comparison(op), aexpr());
        };
    }

    private String comparison(Token op) {
        if (op.kind == Kind.SYM && Set.of("==", "!=", "<", "<=", ">", ">=").contains(op.text)) {
            return op.text;
        }
        throw error(op, "comparison operator expected");
    }

    private Cmd nameCommand(Token t) {
        String type = types.get(t.text);
        if (type == null) {
            throw error(t, "undeclared name '" + t.text + "'");
        }
        return switch (type) {
            case "routine" -> new Cmd.Call(t.text);
            case "grouping" -> new Cmd.GroupingTest(t.text, false);
            case "string" -> new Cmd.StringVarTest(strings.indexOf(t.text));
            case "boolean" -> new Cmd.Bool(booleans.indexOf(t.text), Cmd.BoolKind.TEST);
            default -> throw error(t, "'" + t.text + "' cannot be used as a command");
        };
    }

    private Cmd stringOp(Cmd.StringOpKind kind) {
        Token t = next();
        if (t.kind == Kind.STR) {
            literalChars.append(t.text);
            return new Cmd.StringOp(kind, t.text, -1);
        }
        if (t.kind == Kind.NAME && "string".equals(types.get(t.text))) {
            return new Cmd.StringOp(kind, null, strings.indexOf(t.text));
        }
        throw error(t, "string or string variable expected");
    }

    private Cmd among(Token at) {
        expectSym("(");
        Among[] holder = pendingSubstring;
        pendingSubstring = null;
        List<Among.Entry> entries = new ArrayList<>();
        List<Cmd> actions = new ArrayList<>();
        List<String[]> waiting = new ArrayList<>();
        while (!isSym(peek(), ")")) {
            Token t = next();
            if (t.kind == Kind.STR) {
                String guard = null;
                if (peek().kind == Kind.NAME && "routine".equals(types.get(peek().text))) {
                    guard = next().text;
                }
                literalChars.append(t.text);
                waiting.add(new String[] {t.text, guard});
            } else if (isSym(t, "(")) {
                if (waiting.isEmpty()) {
                    throw new GrammarException(t.line(), "among prefix commands are not supported", true);
                }
                Cmd action = commandList();
                pendingSubstring = null;
                for (String[] w : waiting) {
                    entries.add(new Among.Entry(w[0], w[1], actions.size()));
                }
                actions.add(action);
                waiting.clear();
            } else {
                throw error(t, "string or '(' expected in among");
            }
        }
        next();
        for (String[] w : waiting) {
            entries.add(new Among.Entry(w[0], w[1], -1));
        }
        Among among = new Among(amongCount++, List.copyOf(entries), List.copyOf(actions), holder != null);
        if (holder != null) {
            holder[0] = among;
        }
        if (entries.isEmpty()) {
            throw error(at, "empty among");
        }
        return new Cmd.AmongCmd(among);
    }

    private AExpr aexpr() {
        AExpr left = term();
        while (isSym(peek(), "+") || isSym(peek(), "-")) {
            char op = next().text.charAt(0);
            left = new AExpr.Bin(op, left, term());
        }
        return left;
    }

    private AExpr term() {
        AExpr left = factor();
        while (isSym(peek(), "*") || isSym(peek(), "/")) {
            char op = next().text.charAt(0);
            left = new AExpr.Bin(op, left, factor());
        }
        return left;
    }

    private AExpr factor() {
        Token t = next();
        if (t.kind == Kind.NUM) {
            return new AExpr.Num(Integer.parseInt(t.text));
        }
        if (isSym(t, "-")) {
            return new AExpr.Neg(factor());
        }
        if (isSym(t, "(")) {
            AExpr e = aexpr();
            expectSym(")");
            return e;
        }
        if (t.kind == Kind.NAME) {
            switch (t.text) {
                case "cursor" -> {
                    return new AExpr.Cursor();
                }
                case "limit" -> {
                    return new AExpr.Limit();
                }
                case "size", "len" -> {
                    return new AExpr.Size();
                }
                case "sizeof", "lenof" -> {
                    if (peek().kind == Kind.STR) {
                        // sizeof/lenof of a literal is a constant.
                        return new AExpr.Num(next().text.length());
                    }
                    return new AExpr.SizeOf(stringVar(expect(Kind.NAME)));
                }
                case "maxint" -> {
                    return new AExpr.Num(Integer.MAX_VALUE);
                }
                case "minint" -> {
                    return new AExpr.Num(Integer.MIN_VALUE);
                }
                default -> {
                    return new AExpr.IntVar(intVar(t));
                }
            }
        }
        throw error(t, "arithmetic expression expected");
    }

    private int intVar(Token t) {
        int i = integers.indexOf(t.text);
        if (i < 0) {
            throw error(t, "'" + t.text + "' is not an integer variable");
        }
        return i;
    }

    private int boolVar(Token t) {
        int i = booleans.indexOf(t.text);
        if (i < 0) {
            throw error(t, "'" + t.text + "' is not a boolean variable");
        }
        return i;
    }

    private int stringVar(Token t) {
        int i = strings.indexOf(t.text);
        if (i < 0) {
            throw error(t, "'" + t.text + "' is not a string variable");
        }
        return i;
    }

    private static boolean isSym(Token t, String s) {
        return t.kind == Kind.SYM && t.text.equals(s);
    }

    private static boolean isName(Token t, String s) {
        return t.kind == Kind.NAME && t.text.equals(s);
    }

    private void expectSym(String s) {
        Token t = next();
        if (!isSym(t, s)) {
            throw error(t, "'" + s + "' expected");
        }
    }

    private Token expect(Kind kind) {
        Token t = next();
        if (t.kind != kind) {
            throw error(t, kind.name().toLowerCase() + " expected, found '" + t.text + "'");
        }
        return t;
    }

    private GrammarException error(Token t, String message) {
        return new GrammarException(t.line, message);
    }

    private Token peek() {
        if (peeked == null) {
            peeked = lex();
        }
        return peeked;
    }

    private Token next() {
        Token t = peek();
        peeked = null;
        return t;
    }

    private void skipSpace() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '\n') {
                line++;
                pos++;
            } else if (Character.isWhitespace(c)) {
                pos++;
            } else if (src.startsWith("//", pos)) {
                while (pos < src.length() && src.charAt(pos) != '\n') {
                    pos++;
                }
            } else if (src.startsWith("/*", pos)) {
                int end = src.indexOf("*/", pos + 2);
                if (end < 0) {
                    throw new GrammarException(line, "unterminated comment");
                }
                for (int i = pos; i < end; i++) {
                    if (src.charAt(i) == '\n') {
                        line++;
                    }
                }
                pos = end + 2;
            } else {
                return;
            }
        }
    }

    private char rawChar() {
        skipSpace();
        if (pos >= src.length()) {
            throw new GrammarException(line, "unexpected end of input");
        }
        return src.charAt(pos++);
    }

    private String rawWord() {
        skipSpace();
        int start = pos;
        while (pos < src.length() && !Character.isWhitespace(src.charAt(pos))) {
            pos++;
        }
        return src.substring(start, pos);
    }

    private Token lex() {
        skipSpace();
        if (pos >= src.length()) {
            return new Token(Kind.EOF, "<end of input>", line);
        }
        char c = src.charAt(pos);
        if (Character.isLetter(c) || c == '_') {
            int start = pos;
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) {
                pos++;
            }
            return new Token(Kind.NAME, src.substring(start, pos), line);
        }
        if (Character.isDigit(c)) {
            int start = pos;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
                pos++;
            }
            return new Token(Kind.NUM, src.substring(start, pos), line);
        }
        if (c == '\'') {
            return new Token(Kind.STR, stringLiteral(), line);
        }
        for (String s : SYMBOLS) {
            if (src.startsWith(s, pos)) {
                pos += s.length();
                return new Token(Kind.SYM, s, line);
            }
        }
        throw new GrammarException(line, "unexpected character '" + c + "'");
    }

    private String stringLiteral() {
        pos++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= src.length()) {
                throw new GrammarException(line, "unterminated string");
            }
            char c = src.charAt(pos++);
            if (c == '\'') {
                return sb.toString();
            }
            if (escOpen != 0 && c == escOpen) {
                int end = src.indexOf(escClose, pos);
                if (end < 0) {
                    throw new GrammarException(line, "unterminated escape");
                }
                String name = src.substring(pos, end);
                pos = end + 1;
                sb.append(escape(name));
            } else {
                if (c == '\n') {
                    line++;
                }
                sb.append(c);
            }
        }
    }

    private String escape(String name) {
        if (name.startsWith("U+")) {
            return new String(Character.toChars(Integer.parseInt(name.substring(2), 16)));
        }
        // A stringdef wins over the built-in escapes: Russian and Ukrainian define {'} as the soft sign.
        String v = stringDefs.get(name);
        if (v == null && (name.equals("'") || name.equals(String.valueOf(escOpen)))) {
            return name;
        }
        if (v == null) {
            throw new GrammarException(line, "undefined stringdef '" + name + "'");
        }
        return v;
    }
}
