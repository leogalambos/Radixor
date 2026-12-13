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

import java.util.Arrays;
import java.util.BitSet;
import java.util.function.LongPredicate;

/** Executes an immutable backward trie using shared character group tables. */
final class V8Graph {

    /* default */ static final int NO_ACTION = -1;
    /* default */ static final int RETURN_ORIGINAL = -2;

    private final int[] tableOrRowByNode;
    private final int[] childStartByNode;
    private final int[] children;
    private final int[] endActions;
    private final int[] earlyActions;
    private final GroupTable[] groups;
    private final PackedGroups packedGroups;
    private final V8Patch[] patches;
    private final int outputLengthCap;

    /* default */ V8Graph(final int[] tableOrRowByNode, final int[] childStartByNode, final int[] children, final int[] endActions,
            final int[] earlyActions, final GroupTable[] groups, final PackedGroups packedGroups,
            final V8Patch[] patches, final int outputLengthCap) {
        this.tableOrRowByNode = tableOrRowByNode;
        this.childStartByNode = childStartByNode;
        this.children = children;
        this.endActions = endActions;
        this.earlyActions = earlyActions;
        this.groups = packedGroups == null ? groups : null;
        this.packedGroups = packedGroups;
        this.patches = patches;
        this.outputLengthCap = outputLengthCap;
    }

    /* default */ int action(final String key) {
        final PackedGroups packed = this.packedGroups;
        return packed == null ? groupedAction(key) : packedAction(key, packed);
    }

    private int groupedAction(final String key) {
        int node = this.tableOrRowByNode.length - 1;
        int offset = key.length();
        while (true) {
            final int early = this.earlyActions[node];
            if (early != NO_ACTION) {
                return early;
            }
            if (offset == 0) {
                final int end = this.endActions[node];
                if (end != NO_ACTION) {
                    return end;
                }
                break;
            }
            final int tableId = this.tableOrRowByNode[node];
            if (tableId < 0) {
                break;
            }
            final int groupId = this.groups[tableId].find(key.charAt(--offset));
            if (groupId < 0) {
                break;
            }
            node = this.children[this.childStartByNode[node] + groupId];
        }
        throw missingAction();
    }

    private int packedAction(final String key, final PackedGroups packed) {
        int node = this.tableOrRowByNode.length - 1;
        for (int offset = key.length(); offset > 0; offset--) {
            final int rowStart = this.tableOrRowByNode[node];
            // The decoder permits early actions only on leaves.
            if (rowStart < 0) {
                return requireAction(this.earlyActions[node]);
            }
            final int groupId = packed.find(rowStart, key.charAt(offset - 1));
            if (groupId < 0) {
                throw missingAction();
            }
            node = this.children[this.childStartByNode[node] + groupId];
        }
        final int early = this.earlyActions[node];
        return requireAction(early == NO_ACTION ? this.endActions[node] : early);
    }

    private static int requireAction(final int action) {
        if (action == NO_ACTION) {
            throw missingAction();
        }
        return action;
    }

    private static IllegalStateException missingAction() {
        return new IllegalStateException("Radixor v8 graph has no action for the trie key.");
    }

    /* default */ String apply(final int action, final String key) {
        return this.patches[action].apply(key, this.outputLengthCap);
    }

    /** Maps UTF-16 code units to transitions using dense or sparse storage. */
    /* default */ static final class GroupTable {

        /* default */ final int groupCount;

        private final int defaultGroup;
        private final int firstCharacter;
        private final char[] sparseCharacters;
        private final int[] lookup;

        /* default */ GroupTable(final int groupCount, final int defaultGroup, final int firstCharacter,
                final char[] sparseCharacters, final int... lookup) {
            this.groupCount = groupCount;
            this.defaultGroup = defaultGroup;
            this.firstCharacter = firstCharacter;
            this.sparseCharacters = sparseCharacters;
            this.lookup = lookup;
        }

        /* default */ int find(final char character) {
            if (this.sparseCharacters == null) {
                final int offset = character - this.firstCharacter;
                return offset >= 0 && offset < this.lookup.length ? this.lookup[offset] : this.defaultGroup;
            }
            final int offset = Arrays.binarySearch(this.sparseCharacters, character);
            return offset >= 0 ? this.lookup[offset] : this.defaultGroup;
        }

        private int characterAt(final int index) {
            return this.sparseCharacters == null ? this.firstCharacter + index : this.sparseCharacters[index];
        }
    }

    /** Maps UTF-16 units through a shared alphabet to compact rows of group identifiers. */
    /* default */ static final class PackedGroups {

        private static final int MAX_ORDINAL_SPAN = 4096;
        private static final int MAX_BYTE = 255;
        private static final int MAX_ENTRIES = 65_536;
        private static final int ARRAY_CHARGE = 32;

        private final byte[] ordinalByUnit;
        private final int[] ordinalPages;
        private final byte[] groupsByRow;
        private final int width;

        private PackedGroups(final byte[] ordinalByUnit, final int[] ordinalPages, final byte[] groupsByRow,
                final int width) {
            this.ordinalByUnit = ordinalByUnit;
            this.ordinalPages = ordinalPages;
            this.groupsByRow = groupsByRow;
            this.width = width;
        }

        /* default */ static PackedGroups tryCreate(final GroupTable[] tables, final LongPredicate reserveBytes) {
            if (tables.length == 0 || tables.length > MAX_ENTRIES) {
                return null;
            }
            int scan = 0;
            int span = 0;
            long originalBytes = 0;
            for (final GroupTable table : tables) {
                final int slots = table.lookup.length;
                if (table.groupCount > MAX_BYTE || slots > MAX_ENTRIES - scan) {
                    return null;
                }
                scan += slots;
                if (slots != 0) {
                    span = Math.max(span, table.characterAt(slots - 1) + 1);
                }
                final int slotBytes = table.sparseCharacters == null ? Integer.BYTES : Integer.BYTES + Character.BYTES;
                originalBytes += (long) slots * slotBytes;
            }
            if (span > MAX_ORDINAL_SPAN || (long) span + tables.length > originalBytes) {
                return tryCreatePaged(tables, span, originalBytes, reserveBytes);
            }
            return tryCreateDense(tables, span, originalBytes, reserveBytes);
        }

        private static PackedGroups tryCreateDense(final GroupTable[] tables, final int span, final long originalBytes,
                final LongPredicate reserveBytes) {
            if (!reserveBytes.test(ARRAY_CHARGE + span)) {
                return null;
            }
            final byte[] ordinals = new byte[span];
            for (final GroupTable table : tables) {
                for (int index = 0; index < table.lookup.length; index++) {
                    if (table.lookup[index] != table.defaultGroup) {
                        ordinals[table.characterAt(index)] = 1;
                    }
                }
            }
            int width = 1;
            for (int unit = 0; unit < span; unit++) {
                if (ordinals[unit] != 0) {
                    if (width > MAX_BYTE) {
                        return null;
                    }
                    ordinals[unit] = (byte) width++;
                }
            }
            final long entries = (long) tables.length * width;
            // Compare payload bytes alone. The discarded table objects and array headers add further savings.
            if (entries > MAX_ENTRIES || span + entries > originalBytes
                    || !reserveBytes.test(64 + ARRAY_CHARGE + entries)) {
                return null;
            }
            final PackedGroups packed = new PackedGroups(ordinals, null, new byte[(int) entries], width);
            packed.fillRows(tables);
            return packed;
        }

        private static PackedGroups tryCreatePaged(final GroupTable[] tables, final int span, final long originalBytes,
                final LongPredicate reserveBytes) {
            final int pageCount = (span + MAX_BYTE) >>> Byte.SIZE;
            final long directoryBytes = ARRAY_CHARGE + (long) pageCount * Integer.BYTES;
            if (directoryBytes + tables.length > originalBytes
                    || !reserveBytes.test(64 + ARRAY_CHARGE + (span + Long.SIZE - 1L) / Long.SIZE * Long.BYTES)) {
                return null;
            }
            final BitSet members = new BitSet(span);
            for (final GroupTable table : tables) {
                for (int index = 0; index < table.lookup.length; index++) {
                    if (table.lookup[index] != table.defaultGroup) {
                        members.set(table.characterAt(index));
                    }
                }
            }
            final int width = members.cardinality() + 1;
            final long entries = (long) tables.length * width;
            int units = 0;
            int start = members.nextSetBit(0);
            while (start >= 0) {
                final int nextPage = (start | MAX_BYTE) + 1;
                units += members.previousSetBit(nextPage - 1) - start + 1;
                start = members.nextSetBit(nextPage);
            }
            if (width > MAX_BYTE + 1 || entries > MAX_ENTRIES || directoryBytes + units + entries > originalBytes
                    || !reserveBytes.test(64 + 2 * ARRAY_CHARGE + directoryBytes + units + entries)) {
                return null;
            }
            final byte[] ordinals = new byte[units];
            final int[] pages = new int[pageCount];
            int base = 0;
            int ordinal = 1;
            start = members.nextSetBit(0);
            while (start >= 0) {
                final int nextPage = (start | MAX_BYTE) + 1;
                final int last = members.previousSetBit(nextPage - 1);
                // High bits address the compact slice. Low bytes delimit the slice within its UTF-16 page.
                pages[start >>> Byte.SIZE] = ((base + 1) << 16) | ((start & MAX_BYTE) << 8) | (last & MAX_BYTE);
                int member = start;
                do {
                    ordinals[base + member - start] = (byte) ordinal++;
                    member = members.nextSetBit(member + 1);
                } while (member >= 0 && member < nextPage);
                base += last - start + 1;
                start = member;
            }
            final PackedGroups packed = new PackedGroups(ordinals, pages, new byte[(int) entries], width);
            packed.fillRows(tables);
            return packed;
        }

        private void fillRows(final GroupTable... tables) {
            int row = 0;
            for (final GroupTable table : tables) {
                Arrays.fill(this.groupsByRow, row, row + this.width, (byte) (table.defaultGroup + 1));
                for (int index = 0; index < table.lookup.length; index++) {
                    final int group = table.lookup[index];
                    if (group != table.defaultGroup) {
                        this.groupsByRow[row + ordinal(table.characterAt(index))] = (byte) (group + 1);
                    }
                }
                row += this.width;
            }
        }

        /* default */ int rowStart(final int table) {
            return table * this.width;
        }

        /* default */ int find(final int rowStart, final char unit) {
            return Byte.toUnsignedInt(this.groupsByRow[rowStart + ordinal(unit)]) - 1;
        }

        private int ordinal(final int unit) {
            if (this.ordinalPages == null) {
                return unit < this.ordinalByUnit.length ? Byte.toUnsignedInt(this.ordinalByUnit[unit]) : 0;
            }
            final int page = unit >>> Byte.SIZE;
            if (page >= this.ordinalPages.length) {
                return 0;
            }
            final int descriptor = this.ordinalPages[page];
            final int low = unit & MAX_BYTE;
            final int first = (descriptor >>> Byte.SIZE) & MAX_BYTE;
            if (descriptor == 0 || low < first || low > (descriptor & MAX_BYTE)) {
                return 0;
            }
            final int base = (descriptor >>> 16) - 1;
            return Byte.toUnsignedInt(this.ordinalByUnit[base + low - first]);
        }
    }
}
