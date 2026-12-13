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
package org.egothor.stemmer.internal.v8;

import java.io.IOException;
import org.egothor.stemmer.CompiledPatchCommand;
import org.egothor.stemmer.WordTraversalDirection;

/** Holds a validated backward patch and the lengths required to apply it. */
final class V8Patch {

    private static final String NO_OPERATION = "Na";
    private static final char FIRST_COUNT_ARGUMENT = 'a';
    private static final char DELETE = 'D';

    private final int consumed;
    private final int lengthDelta;
    private final CompiledPatchCommand command;

    private V8Patch(final int consumed, final int lengthDelta, final CompiledPatchCommand command) {
        this.consumed = consumed;
        this.lengthDelta = lengthDelta;
        this.command = command;
    }

    /* default */ static V8Patch compile(final String value) throws IOException {
        if (NO_OPERATION.equals(value)) {
            return new V8Patch(0, 0, null);
        }
        if (value.isEmpty() || (value.length() & 1) != 0) {
            throw new IOException("Radixor v8 patch must contain complete opcode and operand pairs.");
        }
        int consumed = 0;
        int lengthDelta = 0;
        boolean changes = false;
        for (int offset = 0; offset < value.length(); offset += 2) {
            final char opcode = value.charAt(offset);
            final char operand = value.charAt(offset + 1);
            switch (opcode) {
                case '-', DELETE -> {
                    if (operand < FIRST_COUNT_ARGUMENT) {
                        throw new IOException("Radixor v8 patch has an invalid count operand.");
                    }
                    final int count = operand - FIRST_COUNT_ARGUMENT + 1;
                    consumed += count;
                    if (opcode == DELETE) {
                        lengthDelta -= count;
                        changes = true;
                    }
                }
                case 'I' -> {
                    lengthDelta++;
                    changes = true;
                }
                case 'R' -> {
                    consumed++;
                    changes = true;
                }
                default -> throw new IOException("Radixor v8 patch has an unsupported opcode.");
            }
        }
        final CompiledPatchCommand command = changes
                ? CompiledPatchCommand.compile(value, WordTraversalDirection.BACKWARD)
                : null;
        return new V8Patch(consumed, lengthDelta, command);
    }

    /* default */ String apply(final String key, final int lengthCap) {
        final long length = (long) key.length() + this.lengthDelta;
        if (this.consumed > key.length() || length > lengthCap) {
            throw new IllegalStateException("Radixor v8 patch cannot be applied within the compiled bounds.");
        }
        if (this.command == null) {
            return key;
        }
        // The v7 core preserves an empty patch result. V8 handles it before invoking that command.
        return length == 0 ? "" : this.command.apply(key);
    }
}
