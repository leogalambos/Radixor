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

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** Persists the deterministic compiler-owned representation described in the v8 wire specification. */
final class V8Encoder {
    static final int MAX_NODES = 2_000_000;
    static final int MAX_INPUT_LENGTH = 4_096;
    static final int MAX_OUTPUT_LENGTH = 65_536;
    private static final int MAX_CHILD_SLOTS = 12_000_000;
    private static final int MAX_GROUP_TABLES = 1_000_000;
    private static final int MAX_GROUP_MEMBERS = 8_000_000;
    private static final int MAX_PATCHES = 2_000_000;
    private static final int MAX_FIELD_LENGTH = 16_384;
    private static final int MAX_TEXT_UNITS = 8_000_000;
    private static final long MAX_PAYLOAD_BYTES = 128L * 1024 * 1024;
    private static final long MAX_COMPRESSED_BYTES = 64L * 1024 * 1024;

    private record GroupTable(int groupCount, int defaultGroup, long[] members) { }

    private final Map<TrieNode, Integer> nodeIds = new IdentityHashMap<>();
    private final List<TrieNode> nodes = new ArrayList<>();
    private final Map<String, Integer> patchIds = new LinkedHashMap<>();
    private final Map<List<CharSet>, Integer> groupTableIds = new LinkedHashMap<>();
    private final Map<TrieNode, Integer> nodeTableIds = new IdentityHashMap<>();
    private final List<GroupTable> groupTables = new ArrayList<>();
    private final CompilationLimits.Budget budget;
    private long childSlots;
    private long memberCount;

    V8Encoder(final TrieNode root, final CompilationLimits.Budget budget) {
        this.budget = budget;
        visit(root);
        for (TrieNode node : this.nodes) {
            switch (node) {
                case TrieNode.Branch branch -> {
                    internGroups(branch);
                    internPatch(branch.end());
                }
                case TrieNode.Leaf leaf -> internPatch(leaf.action());
            }
        }
    }

    private void visit(final TrieNode node) {
        if (this.nodeIds.containsKey(node)) {
            return;
        }
        this.budget.checkTime("enumerating the v8 graph");
        if (node instanceof TrieNode.Branch branch) {
            for (TrieNode.Edge edge : branch.edges()) {
                visit(edge.child());
            }
        }
        if (this.nodes.size() == MAX_NODES) {
            throw new CompilationLimitException("The generated graph exceeds the v8 node limit.");
        }
        this.nodeIds.put(node, this.nodes.size());
        this.nodes.add(node);
    }

    private void internPatch(final TerminalAction action) {
        if (action instanceof TerminalAction.Patch patch && !this.patchIds.containsKey(patch.text())) {
            if (this.patchIds.size() == MAX_PATCHES || patch.text().length() > MAX_FIELD_LENGTH) {
                throw new CompilationLimitException("The generated patches exceed a v8 encoding limit.");
            }
            this.patchIds.put(patch.text(), this.patchIds.size());
        }
    }

    private void internGroups(final TrieNode.Branch branch) {
        this.childSlots += branch.edges().size();
        if (this.childSlots > MAX_CHILD_SLOTS) {
            throw new CompilationLimitException("The generated graph exceeds the v8 child-slot limit.");
        }
        final List<CharSet> sets = new ArrayList<>(branch.edges().size());
        for (TrieNode.Edge edge : branch.edges()) {
            sets.add(edge.chars());
        }
        final int table = this.groupTableIds.computeIfAbsent(List.copyOf(sets), this::addGroupTable);
        this.nodeTableIds.put(branch, table);
    }

    private int addGroupTable(final List<CharSet> sets) {
        if (this.groupTables.size() == MAX_GROUP_TABLES) {
            throw new CompilationLimitException("The generated graph exceeds the v8 group-table limit.");
        }
        long memberSize = 0;
        int defaultGroup = -1;
        for (int group = 0; group < sets.size(); group++) {
            final CharSet set = sets.get(group);
            if (set.isEmpty()) {
                throw new IllegalStateException("A generated character group is empty.");
            }
            if (set.isFinite()) {
                memberSize += set.listedSize();
            } else {
                if (defaultGroup != -1) {
                    throw new IllegalStateException("Multiple default character groups were generated.");
                }
                defaultGroup = group;
            }
        }
        if (memberSize > 65_536 || this.memberCount + memberSize > MAX_GROUP_MEMBERS) {
            throw new CompilationLimitException("The generated graph exceeds the v8 group-member limit.");
        }
        final long[] members = new long[(int) memberSize];
        int offset = 0;
        for (int group = 0; group < sets.size(); group++) {
            if (group != defaultGroup) {
                for (char character : sets.get(group).listed()) {
                    members[offset++] = (long) character << 32 | group;
                }
            }
        }
        Arrays.sort(members);
        final char[] explicit = new char[members.length];
        int previous = -1;
        for (int index = 0; index < members.length; index++) {
            final int character = (int) (members[index] >>> 32);
            if (character == previous) {
                throw new IllegalStateException("Overlapping character groups were generated.");
            }
            explicit[index] = (char) character;
            previous = character;
        }
        if (defaultGroup != -1 && !Arrays.equals(explicit, sets.get(defaultGroup).listed())) {
            throw new IllegalStateException("The default group does not complement the explicit groups.");
        }
        if (defaultGroup == -1 && members.length != 65_536) {
            throw new IllegalStateException("The explicit character groups do not cover the UTF-16 alphabet.");
        }
        this.memberCount += members.length;
        final int id = this.groupTables.size();
        this.groupTables.add(new GroupTable(sets.size(), defaultGroup, members));
        return id;
    }

    String write(final Path path, final int q, final int r, final int keyCap, final int outputCap,
            final byte[] grammarDigest, final String sourceRevision, final String compilerRevision,
            final RewriteFilter input, final RewriteFilter output) throws IOException {
        final MessageDigest digest = sha256();
        final boolean filtered = !input.isIdentity() || !output.isIdentity();
        try (OutputStream file = Files.newOutputStream(path);
                BufferedOutputStream buffered = new BufferedOutputStream(file);
                GZIPOutputStream gzip = new GZIPOutputStream(buffered);
                DigestOutputStream payload = new DigestOutputStream(gzip, digest);
                DataOutputStream data = new DataOutputStream(payload)) {
            data.writeInt(0x45475452);
            data.writeInt(8);
            data.writeInt(0x52585338);
            data.writeInt(filtered ? 1 : 0);
            data.writeInt(q);
            data.writeInt(r);
            data.writeInt(keyCap);
            data.writeInt(outputCap);
            data.writeInt(0);
            data.writeInt(0);
            data.writeInt(this.nodes.size());
            data.writeInt((int) this.childSlots);
            data.writeInt(this.groupTables.size());
            data.writeInt((int) this.memberCount);
            data.writeInt(this.patchIds.size());
            data.write(grammarDigest);
            writeText(data, sourceRevision);
            writeText(data, compilerRevision);
            writeGraph(data);
            if (filtered) {
                writeFilter(data, input, keyCap);
                writeFilter(data, output, outputCap);
            }
            final byte[] fingerprint = digest.digest();
            payload.on(false);
            data.write(fingerprint);
            return HexFormat.of().formatHex(fingerprint);
        }
    }

    void validateSize(final String sourceRevision, final String compilerRevision,
            final RewriteFilter input, final RewriteFilter output) {
        if (sourceRevision.length() > MAX_FIELD_LENGTH || compilerRevision.length() > MAX_FIELD_LENGTH) {
            throw new CompilationLimitException("The source or compiler revision exceeds the v8 text limit.");
        }
        long units = (long) sourceRevision.length() + compilerRevision.length();
        for (String patch : this.patchIds.keySet()) {
            units += patch.length();
        }
        final FilterSize filters = new FilterSize();
        if (!input.isIdentity() || !output.isIdentity()) {
            filters.measure(input);
            filters.measure(output);
        }
        final long bytes = filters.bytes + 132L + 2 * units + 4L * this.patchIds.size()
                + 12L * this.groupTables.size() + 6 * this.memberCount + 14L * this.nodes.size() + 4 * this.childSlots;
        if (units + filters.textUnits > MAX_TEXT_UNITS || bytes > MAX_PAYLOAD_BYTES || filters.passes > 128
                || filters.rules > 65_536 || filters.classes > 1_000_000L || filters.members > 8_000_000L) {
            throw new CompilationLimitException("The generated graph exceeds the v8 payload limit.");
        }
    }

    static void validateCompressedSize(final Path path) throws IOException {
        if (Files.size(path) > MAX_COMPRESSED_BYTES) {
            throw new CompilationLimitException("The generated graph exceeds the v8 compressed-size limit.");
        }
    }

    private void writeGraph(final DataOutputStream data) throws IOException {
        for (String patch : this.patchIds.keySet()) {
            writeText(data, patch);
        }
        for (GroupTable table : this.groupTables) {
            data.writeInt(table.groupCount());
            data.writeInt(table.defaultGroup());
            data.writeInt(table.members().length);
            for (long member : table.members()) {
                data.writeChar((int) (member >>> 32));
                data.writeInt((int) member);
            }
        }
        for (TrieNode node : this.nodes) {
            this.budget.checkTime("writing the v8 graph");
            switch (node) {
                case TrieNode.Leaf leaf -> {
                    data.writeInt(-1);
                    writeAction(data, null);
                    writeAction(data, leaf.action());
                }
                case TrieNode.Branch branch -> {
                    data.writeInt(this.nodeTableIds.get(branch));
                    writeAction(data, branch.end());
                    writeAction(data, null);
                    for (TrieNode.Edge edge : branch.edges()) {
                        data.writeInt(this.nodeIds.get(edge.child()));
                    }
                }
            }
        }
    }

    private void writeAction(final DataOutputStream data, final TerminalAction action) throws IOException {
        switch (action) {
            case null -> {
                data.writeByte(0);
                data.writeInt(-1);
            }
            case TerminalAction.Original ignored -> {
                data.writeByte(1);
                data.writeInt(-1);
            }
            case TerminalAction.Patch patch -> {
                data.writeByte(2);
                data.writeInt(this.patchIds.get(patch.text()));
            }
        }
    }

    private static void writeText(final DataOutputStream output, final String text) throws IOException {
        output.writeInt(text.length());
        for (int index = 0; index < text.length(); index++) {
            output.writeChar(text.charAt(index));
        }
    }

    private static void writeFilter(final DataOutputStream data, final RewriteFilter filter, final int lengthCap)
            throws IOException {
        data.writeInt(filter.passes().size());
        for (RewriteFilter.Pass pass : filter.passes()) {
            data.writeBoolean(pass.restart());
            data.writeInt(pass.minLength());
            data.writeInt(pass.restart() ? 8 * (lengthCap + 1) : 0);
            data.writeInt(pass.rules().size());
            for (RewriteFilter.Rule rule : pass.rules()) {
                writeContext(data, rule.left());
                data.writeInt(rule.pattern().size());
                for (RewriteFilter.CharClass group : rule.pattern()) {
                    writeClass(data, group);
                }
                writeContext(data, rule.right());
                writeText(data, rule.replacement());
            }
        }
    }

    private static void writeContext(final DataOutputStream output, final RewriteFilter.Context context)
            throws IOException {
        if (context == null) {
            output.writeByte(0);
        } else if (context.chars() == null) {
            output.writeByte(1);
        } else {
            output.writeByte(context.boundary() ? 3 : 2);
            writeClass(output, context.chars());
        }
    }

    private static void writeClass(final DataOutputStream output, final RewriteFilter.CharClass characters)
            throws IOException {
        output.writeBoolean(characters.negated());
        final char[] chars = characters.chars();
        output.writeInt(chars.length);
        for (char character : chars) {
            output.writeChar(character);
        }
    }

    private static final class FilterSize {
        private long bytes;
        private long textUnits;
        private long passes;
        private long rules;
        private long classes;
        private long members;

        private void measure(final RewriteFilter filter) {
            this.bytes += 4;
            this.passes += filter.passes().size();
            for (RewriteFilter.Pass pass : filter.passes()) {
                if (pass.rules().isEmpty()) {
                    throw new UnsupportedGrammarException("Cannot serialize an empty rewrite pass.");
                }
                this.bytes += 13;
                this.rules += pass.rules().size();
                for (RewriteFilter.Rule rule : pass.rules()) {
                    if (pass.restart() && rule.left() != null && rule.left().boundary()
                            && rule.left().chars() != null) {
                        throw new UnsupportedGrammarException("A restart left context cannot combine a class and boundary.");
                    }
                    measure(rule.left());
                    measure(rule.right());
                    final int length = rule.replacement().length();
                    if (length > MAX_FIELD_LENGTH) {
                        throw new CompilationLimitException("A filter replacement exceeds the v8 text limit.");
                    }
                    this.bytes += 8 + 2L * length;
                    this.textUnits += length;
                    for (RewriteFilter.CharClass characters : rule.pattern()) {
                        measure(characters);
                    }
                }
            }
        }

        private void measure(final RewriteFilter.Context context) {
            this.bytes++;
            if (context != null && context.chars() != null) {
                measure(context.chars());
            }
        }

        private void measure(final RewriteFilter.CharClass characters) {
            final int count = characters.chars().length;
            this.classes++;
            this.members += count;
            this.bytes += 5 + 2L * count;
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime.", exception);
        }
    }
}
