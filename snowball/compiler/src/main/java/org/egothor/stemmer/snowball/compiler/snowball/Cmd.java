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
 * A command of the Snowball language.
 *
 * <p>Each record is one syntactic form; the semantics are those of the Snowball manual and of the
 * reference code generator, implemented in {@code org.egothor.stemmer.snowball.compiler.Machine}. Commands such as
 * {@code delete}, {@code next} or {@code setmark} are desugared by the parser into the more general
 * forms below, exactly as the Snowball compiler does.
 */
public sealed interface Cmd {

    /**
     * Commands run one after another; fails at the first failure.
     *
     * @param items the commands
     */
    record Seq(List<Cmd> items) implements Cmd { }

    /**
     * {@code C1 or C2 ...}: the first alternative that succeeds, cursor restored between tries.
     *
     * @param items the alternatives
     */
    record Or(List<Cmd> items) implements Cmd { }

    /**
     * {@code C1 and C2 ...}: all must succeed, each started from the same cursor.
     *
     * @param items the conjuncts
     */
    record And(List<Cmd> items) implements Cmd { }

    /**
     * A prefix operator applied to one command.
     *
     * @param op the operator
     * @param body the operand
     */
    record Unary(UnaryOp op, Cmd body) implements Cmd { }

    /**
     * {@code loop N C} or {@code atleast N C}.
     *
     * @param atLeast {@code true} for {@code atleast}
     * @param count the repetition count
     * @param body the repeated command
     */
    record Loop(boolean atLeast, AExpr count, Cmd body) implements Cmd { }

    /**
     * {@code setlimit C1 for C2}.
     *
     * @param limiter the command that moves the cursor to the new limit
     * @param body the command run under the new limit
     */
    record SetLimit(Cmd limiter, Cmd body) implements Cmd { }

    /**
     * A string literal test, {@code 'abc'}.
     *
     * @param text the string
     */
    record Literal(String text) implements Cmd { }

    /**
     * A string variable test, {@code s}.
     *
     * @param index the string variable's index
     */
    record StringVarTest(int index) implements Cmd { }

    /**
     * A grouping test, {@code g} or {@code non g}.
     *
     * @param name the grouping's name, a key of {@link Grammar#groupings()}
     * @param negated {@code true} for {@code non g}
     */
    record GroupingTest(String name, boolean negated) implements Cmd { }

    /**
     * A call of a routine or external.
     *
     * @param name the routine's name
     */
    record Call(String name) implements Cmd { }

    /**
     * {@code substring}: matches the strings of the following among and remembers which one.
     *
     * @param among the among it is bound to; set by the parser once the among is read
     */
    record Substring(Among[] among) implements Cmd { }

    /**
     * {@code among(...)}.
     *
     * @param among the among
     */
    record AmongCmd(Among among) implements Cmd { }

    /**
     * {@code [} (left) or {@code ]} (right).
     *
     * @param left {@code true} for {@code [}
     */
    record Slice(boolean left) implements Cmd { }

    /**
     * A string-changing command whose argument is a literal or a string variable.
     *
     * @param op the command
     * @param literal the literal argument, or {@code null}
     * @param var the string variable's index when {@code literal} is {@code null}
     */
    record StringOp(StringOpKind op, String literal, int var) implements Cmd { }

    /**
     * {@code -> s}: copies the slice into a string variable.
     *
     * @param var the string variable's index
     */
    record SliceTo(int var) implements Cmd { }

    /**
     * {@code hop AE}; {@code next} is {@code hop 1}.
     *
     * @param distance the distance
     */
    record Hop(AExpr distance) implements Cmd { }

    /** {@code tolimit}. */
    record ToLimit() implements Cmd { }

    /**
     * {@code tomark AE}.
     *
     * @param mark the target position
     */
    record ToMark(AExpr mark) implements Cmd { }

    /**
     * An integer assignment such as {@code $x = AE} or {@code $x += AE}; {@code setmark x} is
     * {@code $x = cursor}.
     *
     * @param var the integer variable's index
     * @param op one of {@code = + - * /} (the compound operators are named by their arithmetic)
     * @param value the assigned expression
     */
    record IntAssign(int var, char op, AExpr value) implements Cmd { }

    /**
     * An integer comparison such as {@code $x < AE} or {@code $(AE == AE)}; {@code atmark} and
     * {@code atlimit} are desugared to it.
     *
     * @param left the left operand
     * @param op one of {@code == != < <= > >=}
     * @param right the right operand
     */
    record Compare(AExpr left, String op, AExpr right) implements Cmd { }

    /**
     * {@code set b}, {@code unset b} or the test {@code b}.
     *
     * @param var the boolean variable's index
     * @param kind what to do with it
     */
    record Bool(int var, BoolKind kind) implements Cmd { }

    /**
     * {@code true} or {@code false}.
     *
     * @param value the signal
     */
    record Const(boolean value) implements Cmd { }

    /**
     * Not Snowball syntax: replaces the one-character slice by its image under a character map, keeping
     * track of which input character it came from. A compiler rewrite puts it where an among maps single
     * characters to single characters (see {@code org.egothor.stemmer.snowball.compiler.StreamMaps}).
     *
     * <p>With a second map the character expands into two: the first map gives the first character and
     * the second map the second (Arabic writes a lam-alef ligature as two letters).
     *
     * @param map the map's id in {@code org.egothor.stemmer.snowball.compiler.CharMaps}
     * @param second the second character's map, or 0 for a single character
     */
    record MapSlice(int map, int second) implements Cmd { }

    /**
     * Not Snowball syntax: {@code next} that also maps the character it passes (see {@link MapSlice}).
     *
     * @param map the map's id in {@code org.egothor.stemmer.snowball.compiler.CharMaps}
     */
    record MapNext(int map) implements Cmd { }

    /** Prefix operators. */
    enum UnaryOp {
        /** {@code not C}. */
        NOT,
        /** {@code test C}. */
        TEST,
        /** {@code try C}. */
        TRY,
        /** {@code do C}. */
        DO,
        /** {@code fail C}. */
        FAIL,
        /** {@code repeat C}. */
        REPEAT,
        /** {@code goto C}. */
        GOTO,
        /** {@code gopast C}. */
        GOPAST,
        /** {@code backwards C}. */
        BACKWARDS
    }

    /** String-changing commands. */
    enum StringOpKind {
        /** {@code <- S}, and {@code delete} as {@code <- ''}. */
        SLICE_FROM,
        /** {@code <+ S} or {@code insert S}. */
        INSERT,
        /** {@code attach S}. */
        ATTACH,
        /** {@code = S}. */
        ASSIGN
    }

    /** Boolean variable operations. */
    enum BoolKind {
        /** {@code set b}. */
        SET,
        /** {@code unset b}. */
        UNSET,
        /** The test {@code b}. */
        TEST,
        /** The test {@code not b}. */
        TEST_NOT
    }
}
