/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler.snowball;

/**
 * An arithmetic expression of the Snowball language.
 *
 * <p>Evaluation is the interpreter's job; these records only carry the syntax tree.
 */
public sealed interface AExpr {

    /**
     * An integer literal.
     *
     * @param value the value
     */
    record Num(int value) implements AExpr { }

    /**
     * A reference to an integer variable.
     *
     * @param index the variable's index in {@link Grammar#integers()}
     */
    record IntVar(int index) implements AExpr { }

    /** The cursor position, {@code cursor}. */
    record Cursor() implements AExpr { }

    /** The limit in the current direction, {@code limit}. */
    record Limit() implements AExpr { }

    /** The length of the string being processed, {@code size} or {@code len}. */
    record Size() implements AExpr { }

    /**
     * The length of a string variable, {@code sizeof s} or {@code lenof s}.
     *
     * @param index the string variable's index in {@link Grammar#strings()}
     */
    record SizeOf(int index) implements AExpr { }

    /**
     * Arithmetic negation.
     *
     * @param operand the negated expression
     */
    record Neg(AExpr operand) implements AExpr { }

    /**
     * A binary arithmetic operation.
     *
     * @param op one of {@code + - * /}
     * @param left the left operand
     * @param right the right operand
     */
    record Bin(char op, AExpr left, AExpr right) implements AExpr { }
}
