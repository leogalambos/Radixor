/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

import java.io.IOException;
import org.egothor.stemmer.CompiledPatchCommand;
import org.egothor.stemmer.WordTraversalDirection;

final class V8Patch {

    private final int consumed;
    private final int lengthDelta;
    private final CompiledPatchCommand command;

    private V8Patch(final int consumed, final int lengthDelta, final CompiledPatchCommand command) {
        this.consumed = consumed;
        this.lengthDelta = lengthDelta;
        this.command = command;
    }

    static V8Patch compile(final String value) throws IOException {
        if (value.equals("Na")) {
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
                case '-', 'D' -> {
                    if (operand < 'a') {
                        throw new IOException("Radixor v8 patch has an invalid count operand.");
                    }
                    final int count = operand - 'a' + 1;
                    consumed += count;
                    if (opcode == 'D') {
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

    String apply(final String key, final int lengthCap) {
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
