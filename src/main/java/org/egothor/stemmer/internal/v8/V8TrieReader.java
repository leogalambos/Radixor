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

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/** Validates and decodes the Radixor v8 wire representation. */
final class V8TrieReader {

    private static final int MAGIC = 0x45475452;
    private static final int VERSION = 8;
    private static final int LAYOUT = 0x52585338;
    private static final int FILTERS = 1;
    private static final int SHA256_BYTES = 32;
    private static final int CODE_UNIT_COUNT = 1 << 16;
    private static final int NODE_LIMIT = 2_000_000;
    private static final int EDGE_LIMIT = 12_000_000;
    private static final int TABLE_LIMIT = 1_000_000;
    private static final int MEMBER_LIMIT = 8_000_000;
    private static final int PATCH_LIMIT = 2_000_000;
    private static final int TEXT_LIMIT = 16_384;
    private static final int TEXT_TOTAL_LIMIT = 8_000_000;
    private static final int INPUT_LIMIT = 4096;
    private static final int EXPANDED_LENGTH_LIMIT = 65_536;
    private static final int PASS_LIMIT = 128;
    private static final int RULE_LIMIT = 65_536;
    private static final int CLASS_LIMIT = 1_000_000;
    private static final int CLASS_MEMBER_LIMIT = 8_000_000;
    private static final int REWRITE_LIMIT = 1_000_000;
    private static final long ALLOCATION_LIMIT = 512L << 20;
    private static final int MAX_REFERENCE_BYTES = Long.BYTES;

    private final DataInputStream input;
    private long allocationRemaining = ALLOCATION_LIMIT;
    private int textRemaining = TEXT_TOTAL_LIMIT;

    private V8TrieReader(final DataInputStream input) {
        this.input = input;
    }

    /* default */ static CompiledTrieV8 read(final InputStream source) throws IOException {
        final MessageDigest digest = sha256();
        try (SingleMemberGzipInputStream gzip = SingleMemberGzipInputStream.open(source);
                DigestInputStream hashing = new DigestInputStream(new BufferedInputStream(gzip), digest);
                DataInputStream data = new DataInputStream(hashing)) {
            final V8TrieReader reader = new V8TrieReader(data);
            final TrieV8Metadata metadata = reader.readMetadata();
            final V8Stemmer stemmer = reader.readStemmer(metadata);

            hashing.on(false);
            final byte[] expected = reader.readDigest();
            final byte[] actual = digest.digest();
            if (!MessageDigest.isEqual(expected, actual)) {
                throw new IOException("Radixor v8 payload fingerprint mismatch.");
            }
            if (reader.input.read() != -1) {
                throw new IOException("Trailing data in the Radixor v8 payload.");
            }
            return new CompiledTrieV8(metadata, HexFormat.of().formatHex(actual), stemmer);
        }
    }

    private TrieV8Metadata readMetadata() throws IOException {
        if (this.input.readInt() != MAGIC) {
            throw new IOException("Invalid Radixor v8 payload magic.");
        }
        final int version = this.input.readInt();
        if (version != VERSION) {
            throw new IOException("Unsupported Radixor trie version: " + version + ".");
        }
        if (this.input.readInt() != LAYOUT) {
            throw new IOException("Unsupported Radixor v8 payload layout.");
        }
        final int features = this.input.readInt();
        if ((features & ~FILTERS) != 0) {
            throw new IOException("Unsupported Radixor v8 feature flags.");
        }
        final int loopCap = boundedInt("loop cap", 0, Integer.MAX_VALUE);
        final int maxInput = boundedInt("original input length", 0, INPUT_LIMIT);
        final int keyCap = boundedInt("key length cap", maxInput, EXPANDED_LENGTH_LIMIT);
        final int outputCap = boundedInt("output length cap", maxInput, EXPANDED_LENGTH_LIMIT);
        if (this.input.readInt() != 0 || this.input.readInt() != 0) {
            throw new IOException("Unsupported Radixor v8 normalization or traversal mode.");
        }
        final int nodes = boundedInt("node count", 1, NODE_LIMIT);
        final int edges = boundedInt("edge count", 0, EDGE_LIMIT);
        final int tables = boundedInt("group table count", 0, TABLE_LIMIT);
        final int members = boundedInt("group member count", 0, MEMBER_LIMIT);
        final int patches = boundedInt("patch count", 0, PATCH_LIMIT);
        final String grammarDigest = HexFormat.of().formatHex(readDigest());
        final String sourceRevision = readText();
        final String compilerRevision = readText();
        return new TrieV8Metadata(loopCap, maxInput, keyCap, outputCap, (features & FILTERS) != 0,
                nodes, edges, tables, members, patches, grammarDigest, sourceRevision, compilerRevision);
    }

    private V8Stemmer readStemmer(final TrieV8Metadata metadata) throws IOException {
        final V8Patch[] patches = readPatches(metadata.patchCount());
        final V8Graph.GroupTable[] tables = new GroupTableReader(this)
                .readTables(metadata.groupTableCount(), metadata.groupMemberCount());
        final GraphNodes nodes = readNodes(metadata.nodeCount(), metadata.edgeCount(), tables, patches.length);
        if (!metadata.filtered()) {
            return new UnfilteredV8Stemmer(buildGraph(nodes, tables, patches, metadata.outputLengthCap()));
        }
        final FilterReader filters = new FilterReader(this);
        final V8RewriteFilter.Pass[] before = filters.readFilter();
        final V8RewriteFilter.Pass[] after = filters.readFilter();
        if (before.length == 0 && after.length == 0) {
            throw new IOException("Radixor v8 filter feature requires at least one pass.");
        }
        final V8Graph graph = buildGraph(nodes, tables, patches, metadata.outputLengthCap());
        final V8RewriteFilter inputFilter = new V8RewriteFilter(before, metadata.keyLengthCap(), this::tryCharge);
        final V8RewriteFilter outputFilter = new V8RewriteFilter(after, metadata.outputLengthCap(), this::tryCharge);
        return new FilteredV8Stemmer(graph, inputFilter, outputFilter);
    }

    private GraphNodes readNodes(final int nodes, final int edges, final V8Graph.GroupTable[] tables,
            final int patchCount) throws IOException {
        charge(4 * arrayCharge(nodes, Integer.BYTES) + arrayCharge(nodes, 1) + arrayCharge(edges, Integer.BYTES));
        final int[] tableByNode = new int[nodes];
        final int[] childStart = new int[nodes];
        final int[] children = new int[edges];
        final int[] end = new int[nodes];
        final int[] early = new int[nodes];
        final boolean[] parentFlags = new boolean[nodes];
        int edge = 0;
        for (int node = 0; node < nodes; node++) {
            final int table = boundedInt("node group table ID", -1, tables.length - 1);
            final int groups = table < 0 ? 0 : tables[table].groupCount;
            if (groups > edges - edge) {
                throw new IOException("Radixor v8 node slots exceed the declared edge count.");
            }
            tableByNode[node] = table;
            childStart[node] = edge;
            end[node] = readAction(patchCount);
            early[node] = readAction(patchCount);
            if (groups == 0 ? end[node] == V8Graph.NO_ACTION && early[node] == V8Graph.NO_ACTION
                    : early[node] != V8Graph.NO_ACTION) {
                throw new IOException("Invalid Radixor v8 node actions for its child slots.");
            }
            for (int index = 0; index < groups; index++) {
                final int child = boundedInt("child node ID", 0, node - 1);
                children[edge++] = child;
                parentFlags[child] = true;
            }
        }
        if (edge != edges) {
            throw new IOException("Radixor v8 edge count does not match the node slots.");
        }
        // Every parent has a greater ID, so a parent chain can terminate only at the root.
        for (int node = 0; node < nodes - 1; node++) {
            if (!parentFlags[node]) {
                throw new IOException("Radixor v8 graph contains a node unreachable from the root.");
            }
        }
        return new GraphNodes(tableByNode, childStart, children, end, early);
    }

    private V8Graph buildGraph(final GraphNodes nodes, final V8Graph.GroupTable[] tables, final V8Patch[] patches,
            final int outputLengthCap) {
        // Optional packing uses the budget remaining after the required graph and filter allocations.
        final V8Graph.PackedGroups packed = V8Graph.PackedGroups.tryCreate(tables, this::tryCharge);
        if (packed != null) {
            remapPackedRows(nodes.tableByNode, packed);
        }
        return new V8Graph(nodes.tableByNode, nodes.childStart, nodes.children, nodes.end, nodes.early, tables, packed,
                patches, outputLengthCap);
    }

    private static void remapPackedRows(final int[] tableByNode, final V8Graph.PackedGroups packed) {
        for (int node = 0; node < tableByNode.length; node++) {
            final int table = tableByNode[node];
            if (table >= 0) {
                tableByNode[node] = packed.rowStart(table);
            }
        }
    }

    private record GraphNodes(int[] tableByNode, int[] childStart, int[] children, int[] end, int[] early) {
    }

    private V8Patch[] readPatches(final int count) throws IOException {
        charge(arrayCharge(count, MAX_REFERENCE_BYTES));
        final V8Patch[] patches = new V8Patch[count];
        for (int index = 0; index < count; index++) {
            final String text = readText();
            // Includes the wrapper, compiled command, builder and worst-case opcode/operand arrays.
            charge(256 + 2 * arrayCharge(text.length() / 2, Integer.BYTES));
            patches[index] = V8Patch.compile(text);
        }
        return patches;
    }

    private int readAction(final int patchCount) throws IOException {
        final int tag = this.input.readUnsignedByte();
        return switch (tag) {
            case 0, 1 -> {
                boundedInt("action operand", -1, -1);
                yield tag == 0 ? V8Graph.NO_ACTION : V8Graph.RETURN_ORIGINAL;
            }
            case 2 -> boundedInt("action patch ID", 0, patchCount - 1);
            default -> throw new IOException("Unsupported Radixor v8 action tag.");
        };
    }

    /** Decodes character groups and chooses a bounded sparse or dense table for each group. */
    private static final class GroupTableReader {

        private final V8TrieReader reader;

        private GroupTableReader(final V8TrieReader reader) {
            this.reader = reader;
        }

        private V8Graph.GroupTable[] readTables(final int count, final int memberCount) throws IOException {
            this.reader.charge(arrayCharge(count, MAX_REFERENCE_BYTES));
            final V8Graph.GroupTable[] tables = new V8Graph.GroupTable[count];
            int remaining = memberCount;
            for (int index = 0; index < count; index++) {
                final int groups = this.reader.boundedInt("group count", 1, CODE_UNIT_COUNT + 1);
                final int fallback = this.reader.boundedInt("default group ID", -1, groups - 1);
                final int size = this.reader.boundedInt("table member count", 0, Math.min(remaining, CODE_UNIT_COUNT));
                if (groups > size + (fallback < 0 ? 0 : 1)) {
                    throw new IOException("Radixor v8 group table declares more groups than represented.");
                }
                remaining -= size;
                tables[index] = readTable(groups, fallback, size);
            }
            if (remaining != 0) {
                throw new IOException("Radixor v8 group member count does not match the tables.");
            }
            return tables;
        }

        private V8Graph.GroupTable readTable(final int groups, final int fallback, final int size) throws IOException {
            this.reader.charge(96 + arrayCharge(groups, 1) + arrayCharge(size, Character.BYTES) + arrayCharge(size, Integer.BYTES));
            final boolean[] represented = new boolean[groups];
            final char[] chars = new char[size];
            final int[] ids = new int[size];
            if (fallback >= 0) {
                represented[fallback] = true;
            }
            for (int index = 0; index < size; index++) {
                final char character = this.reader.input.readChar();
                if (index > 0 && character <= chars[index - 1]) {
                    throw new IOException("Radixor v8 group members are not strictly increasing.");
                }
                final int id = this.reader.boundedInt("group ID", 0, groups - 1);
                chars[index] = character;
                ids[index] = id;
                represented[id] = true;
            }
            for (final boolean present : represented) {
                if (!present) {
                    throw new IOException("Radixor v8 group table contains an unrepresented group.");
                }
            }
            if (size == 0) {
                return new V8Graph.GroupTable(groups, fallback, 0, null, ids);
            }
            final int first = chars[0];
            final int span = chars[size - 1] - first + 1;
            // A dense table wins only when its retained storage costs no more than both sparse arrays.
            if (arrayCharge(span, Integer.BYTES) <= arrayCharge(size, Character.BYTES) + arrayCharge(size, Integer.BYTES)) {
                this.reader.charge(arrayCharge(span, Integer.BYTES));
                final int[] dense = new int[span];
                Arrays.fill(dense, fallback);
                for (int index = 0; index < size; index++) {
                    dense[chars[index] - first] = ids[index];
                }
                return new V8Graph.GroupTable(groups, fallback, first, null, dense);
            }
            return new V8Graph.GroupTable(groups, fallback, 0, chars, ids);
        }
    }

    /** Decodes both filter pipelines using one shared set of rewrite and allocation budgets. */
    private static final class FilterReader {

        private final V8TrieReader reader;
        private int passesRemaining = PASS_LIMIT;
        private int rulesRemaining = RULE_LIMIT;
        private int classesRemaining = CLASS_LIMIT;
        private int classMembersRemaining = CLASS_MEMBER_LIMIT;

        private FilterReader(final V8TrieReader reader) {
            this.reader = reader;
        }

        private V8RewriteFilter.Pass[] readFilter() throws IOException {
            final int count = this.reader.boundedInt("filter pass count", 0, this.passesRemaining);
            this.passesRemaining -= count;
            this.reader.charge(64 + arrayCharge(count, MAX_REFERENCE_BYTES));
            final V8RewriteFilter.Pass[] passes = new V8RewriteFilter.Pass[count];
            for (int index = 0; index < count; index++) {
                passes[index] = readPass();
            }
            return passes;
        }

        private V8RewriteFilter.Pass readPass() throws IOException {
            final boolean restart = this.reader.readBoolean("filter mode");
            final int minimumLength = this.reader.boundedInt("minimum filter input length", 0, Integer.MAX_VALUE);
            final int rewriteLimit = this.reader.boundedInt("filter rewrite limit", restart ? 1 : 0,
                    restart ? REWRITE_LIMIT : 0);
            final int ruleCount = this.reader.boundedInt("filter rule count", 1, this.rulesRemaining);
            this.rulesRemaining -= ruleCount;
            this.reader.charge(64 + arrayCharge(ruleCount, MAX_REFERENCE_BYTES));
            final V8RewriteFilter.Rule[] rules = new V8RewriteFilter.Rule[ruleCount];
            for (int rule = 0; rule < ruleCount; rule++) {
                rules[rule] = readRule(restart);
            }
            return new V8RewriteFilter.Pass(minimumLength, rewriteLimit, rules);
        }

        private V8RewriteFilter.Rule readRule(final boolean restart) throws IOException {
            this.reader.charge(64);
            final V8RewriteFilter.Context left = readContext(restart);
            final int patternLength = this.reader.boundedInt("rule pattern length", 1, this.classesRemaining);
            this.reader.charge(arrayCharge(patternLength, MAX_REFERENCE_BYTES));
            final V8RewriteFilter.CharacterClass[] pattern = new V8RewriteFilter.CharacterClass[patternLength];
            for (int index = 0; index < patternLength; index++) {
                pattern[index] = readClass();
            }
            final V8RewriteFilter.Context right = readContext(false);
            return new V8RewriteFilter.Rule(left, pattern, right, this.reader.readText());
        }

        private V8RewriteFilter.Context readContext(final boolean restartLeft) throws IOException {
            final int tag = this.reader.input.readUnsignedByte();
            if (tag > (restartLeft ? 2 : 3)) {
                throw new IOException("Unsupported Radixor v8 filter context tag.");
            }
            this.reader.charge(64);
            return new V8RewriteFilter.Context(tag, tag >= 2 ? readClass() : null);
        }

        private V8RewriteFilter.CharacterClass readClass() throws IOException {
            if (this.classesRemaining == 0) {
                throw new IOException("Radixor v8 filter class budget exceeded.");
            }
            this.classesRemaining--;
            final boolean negated = this.reader.readBoolean("filter class negation");
            final int size = this.reader.boundedInt("filter class member count", 0,
                    Math.min(this.classMembersRemaining, CODE_UNIT_COUNT));
            this.classMembersRemaining -= size;
            this.reader.charge(64 + arrayCharge(size, Character.BYTES));
            final char[] chars = new char[size];
            for (int index = 0; index < size; index++) {
                final char unit = this.reader.input.readChar();
                if (index > 0 && unit <= chars[index - 1]) {
                    throw new IOException("Radixor v8 filter class members are not strictly increasing.");
                }
                chars[index] = unit;
            }
            return new V8RewriteFilter.CharacterClass(negated, chars);
        }
    }

    private String readText() throws IOException {
        final int size = boundedInt("text length", 0, Math.min(TEXT_LIMIT, this.textRemaining));
        this.textRemaining -= size;
        // A char array and the String's converted backing store may coexist during construction.
        charge(64 + 2 * arrayCharge(size, Character.BYTES));
        final char[] chars = new char[size];
        for (int index = 0; index < size; index++) {
            chars[index] = this.input.readChar();
        }
        return new String(chars);
    }

    private boolean readBoolean(final String field) throws IOException {
        return switch (this.input.readUnsignedByte()) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IOException("Invalid Radixor v8 " + field + ".");
        };
    }

    private int boundedInt(final String field, final int minimum, final int maximum) throws IOException {
        final int value = this.input.readInt();
        if (value < minimum || value > maximum) {
            throw new IOException("Radixor v8 " + field + " is outside the permitted range.");
        }
        return value;
    }

    private byte[] readDigest() throws IOException {
        final byte[] bytes = new byte[SHA256_BYTES];
        this.input.readFully(bytes);
        return bytes;
    }

    private void charge(final long bytes) throws IOException {
        if (!tryCharge(bytes)) {
            throw new IOException("Radixor v8 decoded allocation budget exceeded.");
        }
    }

    private boolean tryCharge(final long bytes) {
        if (bytes > this.allocationRemaining) {
            return false;
        }
        this.allocationRemaining -= bytes;
        return true;
    }

    private static long arrayCharge(final int length, final int elementBytes) {
        return 32 + (long) length * elementBytes;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (final NoSuchAlgorithmException impossible) {
            throw new AssertionError("This Java runtime does not support SHA-256.", impossible);
        }
    }
}
