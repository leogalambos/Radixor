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

import org.egothor.stemmer.PatchCommandEncoder;
import org.egothor.stemmer.WordTraversalDirection;

/** Derives backward commands and certifies their behavior over symbolic inputs. */
final class SymbolicPatch {
    private static final int CANDIDATE_MATRIX_CAP = 1_000_000;
    private static final String NOOP = "Na";
    private final PatchCommandEncoder encoder =
            PatchCommandEncoder.builder().traversalDirection(WordTraversalDirection.BACKWARD).build();

    TerminalAction action(final CharSet[] constraints, final int[] cells) {
        if (cells.length == 0) {
            return TerminalAction.Original.RETURN_ORIGINAL;
        }
        if ((constraints.length + 1L) * (cells.length + 1L) <= CANDIDATE_MATRIX_CAP) {
            final String candidate = candidate(constraints, cells);
            if (proves(candidate, constraints, cells)) {
                return new TerminalAction.Patch(candidate);
            }
        }
        final String patch = fromProvenance(constraints, cells);
        if (patch == null || !proves(patch, constraints, cells)) {
            throw new UnrepresentablePatchException("Cannot encode a symbolic stem at word length "
                    + constraints.length + '.');
        }
        return new TerminalAction.Patch(patch);
    }

    private String candidate(final CharSet[] constraints, final int[] cells) {
        final char[] source = new char[constraints.length];
        for (int index = 0; index < source.length; index++) {
            source[index] = constraints[index].isSingleton() ? constraints[index].single() : (char) (0xe000 + index);
        }
        final char[] target = new char[cells.length];
        for (int index = 0; index < target.length; index++) {
            final int cell = cells[index];
            target[index] = cell >= Machine.INPUT ? source[cell - Machine.INPUT] : (char) cell;
        }
        return this.encoder.encode(new String(source), new String(target));
    }

    private static boolean proves(final String patch, final CharSet[] constraints, final int[] expectation) {
        int source = constraints.length - 1;
        int target = expectation.length - 1;
        if (!NOOP.equals(patch)) {
            if (patch.isEmpty() || (patch.length() & 1) != 0) {
                return false;
            }
            for (int offset = 0; offset < patch.length(); offset += 2) {
                final char opcode = patch.charAt(offset);
                final char operand = patch.charAt(offset + 1);
                switch (opcode) {
                    case 'I', 'R' -> {
                        if (target < 0 || !same(operand, expectation[target--], constraints)) {
                            return false;
                        }
                        if (opcode == 'R' && source-- < 0) {
                            return false;
                        }
                    }
                    case 'D', '-' -> {
                        final int count = operand - 'a' + 1;
                        if (count < 1 || count > source + 1) {
                            return false;
                        }
                        if (opcode == '-') {
                            if (count > target + 1) {
                                return false;
                            }
                            for (int index = 0; index < count; index++) {
                                if (!same(Machine.INPUT + source - index, expectation[target - index], constraints)) {
                                    return false;
                                }
                            }
                            target -= count;
                        }
                        source -= count;
                    }
                    default -> {
                        return false;
                    }
                }
            }
        }
        if (source != target) {
            return false;
        }
        while (source >= 0) {
            if (!same(Machine.INPUT + source, expectation[source], constraints)) {
                return false;
            }
            source--;
        }
        return true;
    }

    private static boolean same(final int left, final int right, final CharSet[] constraints) {
        return left == right || canonical(left, constraints) == canonical(right, constraints);
    }

    private static int canonical(final int cell, final CharSet[] constraints) {
        if (cell >= Machine.INPUT && constraints[cell - Machine.INPUT].isSingleton()) {
            return constraints[cell - Machine.INPUT].single();
        }
        return cell;
    }

    private static String fromProvenance(final CharSet[] constraints, final int[] expectation) {
        final int[] previousReference = new int[expectation.length];
        int last = -1;
        for (int index = 0; index < expectation.length; index++) {
            previousReference[index] = last;
            final int cell = canonical(expectation[index], constraints);
            if (cell >= Machine.INPUT) {
                final int position = cell - Machine.INPUT;
                if (position <= last) {
                    return null;
                }
                last = position;
            }
        }

        final StringBuilder commands = new StringBuilder();
        int source = constraints.length - 1;
        for (int target = expectation.length - 1; target >= 0; target--) {
            final int cell = canonical(expectation[target], constraints);
            if (cell >= Machine.INPUT) {
                final int position = cell - Machine.INPUT;
                appendCount(commands, 'D', source - position);
                appendCount(commands, '-', 1);
                source = position - 1;
            } else if (source > previousReference[target]) {
                if (canonical(Machine.INPUT + source, constraints) == cell) {
                    appendCount(commands, '-', 1);
                } else {
                    commands.append('R').append((char) cell);
                }
                source--;
            } else {
                commands.append('I').append((char) cell);
            }
        }
        appendCount(commands, 'D', source + 1);
        if (!commands.isEmpty() && commands.charAt(commands.length() - 2) == '-') {
            commands.setLength(commands.length() - 2);
        }
        return commands.isEmpty() ? NOOP : commands.toString();
    }

    private static void appendCount(final StringBuilder commands, final char opcode, final int count) {
        if (count == 0) {
            return;
        }
        final int size = commands.length();
        if (size >= 2 && commands.charAt(size - 2) == opcode) {
            commands.setCharAt(size - 1, (char) (commands.charAt(size - 1) + count));
        } else {
            commands.append(opcode).append((char) ('a' + count - 1));
        }
    }

    static final class UnrepresentablePatchException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        UnrepresentablePatchException(final String message) {
            super(message);
        }
    }
}
