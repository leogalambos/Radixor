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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.CRC32;
import java.util.zip.GZIPOutputStream;
import org.egothor.stemmer.CompiledPatchCommand;
import org.egothor.stemmer.FrequencyTrie;
import org.egothor.stemmer.LookupMode;
import org.egothor.stemmer.StemmerPatchTrieLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CompiledTrieV8Test {

    private static final String FINGERPRINT = "7bad7772b2a648bccbd121d51adb5849a05841c84e5780b3edd91f9ee77e4a98";
    private static final byte[] GOLDEN = HexFormat.of().parseHex("""
            45475452 00000008 52585338 00000000 00000005 0000000c 0000000c 0000000c
            00000000 00000000 00000001 00000000 00000000 00000000 00000000
            0000000000000000000000000000000000000000000000000000000000000000
            00000000 00000000
            ffffffff 01ffffffff 01ffffffff
            """.replaceAll("\\s", "") + FINGERPRINT);

    @Test
    void loadsFrozenGoldenPayloadAndExposesMetadata(@TempDir final Path directory) throws IOException {
        final Path path = directory.resolve("golden.radixor-v8.gz");
        Files.write(path, gzip(GOLDEN));
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(path);
        assertEquals(12, stemmer.maxInputLength());
        assertEquals(FINGERPRINT, stemmer.fingerprint());
        assertEquals(new TrieV8Metadata(5, 12, 12, 12, false,
                1, 0, 0, 0, 0, "0".repeat(64), "", ""), stemmer.metadata());
        final String boundary = "\u0000Å中😂\ud800abcdef";
        assertEquals(12, boundary.length());
        assertSame(boundary, stemmer.stem(boundary));
        assertEquals("", stemmer.stem(""));
    }

    @Test
    void leavesCallerOwnedStreamOpenOnSuccessAndFailure() throws IOException {
        final OwnershipStream valid = new OwnershipStream(gzip(GOLDEN));
        assertEquals("raw", CompiledTrieV8.load(valid).stem("raw"));
        assertEquals(-1, valid.read());
        assertFalse(valid.closed);

        final OwnershipStream invalid = new OwnershipStream(new byte[] {1, 2, 3});
        assertThrows(IOException.class, () -> CompiledTrieV8.load(invalid));
        assertFalse(invalid.closed);
    }

    @Test
    void diagnosesMissingPathsNullInputsAndUnsupportedLayouts(@TempDir final Path directory) throws IOException {
        assertThrows(IOException.class, () -> CompiledTrieV8.load(directory.resolve("missing")));
        assertThrows(NullPointerException.class, () -> CompiledTrieV8.load((Path) null));
        assertThrows(NullPointerException.class, () -> CompiledTrieV8.load((ByteArrayInputStream) null));
        assertThrows(NullPointerException.class, () -> read(gzip(GOLDEN)).stem(null));
        assertDiagnostic("magic", withInt(0, 0));
        assertDiagnostic("version", withInt(4, 7));
        assertDiagnostic("layout", withInt(8, 1));
        assertDiagnostic("feature", withInt(12, 2));
        assertDiagnostic("normalization", withInt(32, 1));
        assertDiagnostic("traversal", withInt(36, 1));
    }

    @Test
    void rejectsBudgetsAndInvalidFingerprints() throws IOException {
        assertDiagnostic("node count", withInt(40, 2_000_001));
        assertDiagnostic("edge count", withInt(44, -1));
        assertDiagnostic("group table count", withInt(48, 1_000_001));
        assertDiagnostic("group member count", withInt(52, 8_000_001));
        assertDiagnostic("patch count", withInt(56, 2_000_001));
        assertDiagnostic("original input length", withInt(20, 4097));
        assertDiagnostic("key length cap", withInt(24, 11));
        assertDiagnostic("output length cap", withInt(28, 65_537));
        assertDiagnostic("text length", withInt(92, 16385));
        final byte[] modified = GOLDEN.clone();
        modified[modified.length - 1] ^= 1;
        assertDiagnostic("fingerprint", gzip(modified));
    }

    @Test
    void rejectsTruncationTrailingPayloadTrailingMemberAndBadTrailer() throws IOException {
        final byte[] file = gzip(GOLDEN);
        assertThrows(IOException.class, () -> read(Arrays.copyOf(file, file.length - 1)));
        assertDiagnostic("Trailing data in", gzip(Arrays.copyOf(GOLDEN, GOLDEN.length + 1)));
        assertDiagnostic("Trailing data after", Arrays.copyOf(file, file.length + 1));
        final byte[] doubled = Arrays.copyOf(file, 2 * file.length);
        System.arraycopy(file, 0, doubled, file.length, file.length);
        assertDiagnostic("Trailing data after", doubled);
        file[file.length - 8] ^= 1;
        assertDiagnostic("trailer", file);
    }

    @Test
    void validatesOptionalGzipHeaderFieldsAndCrc() throws IOException {
        final byte[] file = gzip(GOLDEN);
        final ByteArrayOutputStream expanded = new ByteArrayOutputStream();
        file[3] = 30;
        expanded.write(file, 0, 10);
        expanded.write(new byte[] {1, 0, 42, 'n', 0, 'c', 0});
        final CRC32 crc = new CRC32();
        crc.update(expanded.toByteArray());
        expanded.write((int) crc.getValue() & 0xff);
        expanded.write((int) (crc.getValue() >>> 8) & 0xff);
        expanded.write(file, 10, file.length - 10);
        final byte[] complete = expanded.toByteArray();
        assertEquals(FINGERPRINT, read(complete).fingerprint());
        complete[17] ^= 1;
        assertDiagnostic("header CRC", complete);
    }

    @Test
    void loadsSparseDenseAndDefaultGroupTransitions() throws IOException {
        for (final char upperMember : new char[] {'c', '\uffff'}) {
            final CompiledTrieV8 stemmer = read(grouped(upperMember));
            assertEquals("raw", stemmer.stem("raw"));
            assertEquals("ab", stemmer.stem("aba"));
            assertEquals("a", stemmer.stem("a"));
            assertEquals("ab!", stemmer.stem("ab" + upperMember));
            assertEquals("", stemmer.stem(""));
        }
    }

    @Test
    void packedMappingAgreesWithAllUtf16UnitsForDenseSparseAndDefaultOnlyTables() {
        final int[] dense = new int[256];
        for (int unit = 0; unit < dense.length; unit += 2) {
            dense[unit] = 1;
        }
        final V8Graph.GroupTable[] tables = {
            new V8Graph.GroupTable(2, 0, 0, null, dense),
            new V8Graph.GroupTable(2, -1, 0, new char[] {'a', 'é', 'ž'}, new int[] {0, 1, 1}),
            new V8Graph.GroupTable(1, 0, 0, null, new int[0])
        };
        final V8Graph.PackedGroups packed = V8Graph.PackedGroups.tryCreate(tables, bytes -> true);
        assertNotNull(packed);
        for (int table = 0; table < tables.length; table++) {
            final int row = packed.rowStart(table);
            for (int unit = 0; unit <= Character.MAX_VALUE; unit++) {
                assertEquals(tables[table].find((char) unit), packed.find(row, (char) unit));
            }
        }
    }

    @Test
    void pagedPackedMappingAgreesWithAllUtf16Units() {
        final char[] chars = {'A', 'Z', '\u0601', '\u062c', '\u064a', '\ue000', '\ue001', '\uffff'};
        final int[] ids = {0, 1, 0, 1, 1, 2, 0, 2};
        final V8Graph.GroupTable withDefault = new V8Graph.GroupTable(3, 0, 0, chars, ids);
        final V8Graph.GroupTable withoutDefault = new V8Graph.GroupTable(3, -1, 0, chars, ids);
        final V8Graph.GroupTable[] tables = new V8Graph.GroupTable[48];
        Arrays.fill(tables, withDefault);
        tables[tables.length - 1] = withoutDefault;
        final V8Graph.PackedGroups packed = V8Graph.PackedGroups.tryCreate(tables, bytes -> true);
        assertNotNull(packed);
        for (int unit = 0; unit <= Character.MAX_VALUE; unit++) {
            assertEquals(withDefault.find((char) unit), packed.find(0, (char) unit));
            assertEquals(withoutDefault.find((char) unit), packed.find(packed.rowStart(tables.length - 1), (char) unit));
        }
    }

    @Test
    void packedMappingUsesUnsignedOrdinalsAndGroupIds() {
        final int[] mapping = new int[255];
        for (int id = 0; id < mapping.length; id++) {
            mapping[id] = id;
        }
        final V8Graph.GroupTable[] tables = {new V8Graph.GroupTable(255, -1, 0, null, mapping)};
        final V8Graph.PackedGroups packed = V8Graph.PackedGroups.tryCreate(tables, bytes -> true);
        assertNotNull(packed);
        assertEquals(127, packed.find(0, (char) 127));
        assertEquals(254, packed.find(0, (char) 254));
        assertEquals(-1, packed.find(0, (char) 255));
    }

    @Test
    void skipsPackingWhenSpanStorageWorkOrAllocationWouldExceedAGate() {
        final V8Graph.GroupTable wide = new V8Graph.GroupTable(1, -1, 4096, null, new int[] {0});
        final V8Graph.GroupTable expensive = new V8Graph.GroupTable(1, -1, 1024, null, new int[] {0});
        assertNull(V8Graph.PackedGroups.tryCreate(new V8Graph.GroupTable[] {wide}, bytes -> true));
        assertNull(V8Graph.PackedGroups.tryCreate(new V8Graph.GroupTable[] {expensive}, bytes -> true));

        final V8Graph.GroupTable range = new V8Graph.GroupTable(1, -1, 0, null, new int[255]);
        final V8Graph.GroupTable[] oversizedMatrix = new V8Graph.GroupTable[257];
        Arrays.fill(oversizedMatrix, range);
        assertNull(V8Graph.PackedGroups.tryCreate(oversizedMatrix, bytes -> true));
        final V8Graph.GroupTable[] small = {range};
        assertNull(V8Graph.PackedGroups.tryCreate(small, bytes -> false));
        assertNull(V8Graph.PackedGroups.tryCreate(small, bytes -> bytes <= 287));

        final V8Graph.GroupTable manyUnits = new V8Graph.GroupTable(1, -1, 0, null, new int[256]);
        assertNull(V8Graph.PackedGroups.tryCreate(new V8Graph.GroupTable[] {manyUnits}, bytes -> true));
    }

    @Test
    void stemsPackedArtifactWithPatchesAndOriginalActions() throws IOException {
        final byte[] file = artifact(0, 12, 12, new Counts(3, 2, 1, 140, 1), out -> {
            writeText(out, "R!");
            out.writeInt(2);
            out.writeInt(0);
            out.writeInt(140);
            for (int unit = 0; unit < 140; unit++) {
                out.writeChar(unit);
                out.writeInt(1);
            }
            leaf(out, 1, -1);
            leaf(out, 2, 0);
            node(out, 0, 1, -1, 0, -1, 0, 1);
        });
        final CompiledTrieV8 stemmer = read(file);
        assertEquals("a!", stemmer.stem("a\u008b"));
        assertEquals("až", stemmer.stem("až"));
        assertEquals("", stemmer.stem(""));
    }

    @Test
    void readsAndAppliesPatchOpcodesInBackwardOrder() throws IOException {
        assertEquals("abQd!", read(patchFile("I!-aRQ", 12)).stem("abcd"));
        assertEquals("ab", read(patchFile("Db", 12)).stem("abcd"));
        assertEquals("🙂", read(patchFile("I\ude42I\ud83d", 12)).stem(""));
        assertEquals("x", read(patchFile("Da", 12)).stem("x"));
        assertEquals("cd", read(patchFile("-bDb", 12)).stem("abcd"));
        assertThrows(IllegalStateException.class, () -> read(patchFile("Db", 12)).stem("x"));
        assertThrows(IllegalStateException.class, () -> read(patchFile("I!", 12)).stem("abcdefghijkl"));
    }

    @Test
    void rejectsMalformedPatchSyntax() throws IOException {
        for (final String patch : List.of("", "D", "DaNa", "D\\", "Xx", "Nb")) {
            assertDiagnostic("patch", patchFile(patch, 12));
        }
    }

    @Test
    void rejectsInvalidGraphAndActions() throws IOException {
        assertDiagnostic("unreachable", artifact(0, 12, 12, new Counts(2, 0, 0, 0, 0), out -> {
            leaf(out, 1, -1);
            leaf(out, 1, -1);
        }));
        assertDiagnostic("child node ID", artifact(0, 12, 12, new Counts(1, 1, 1, 0, 0), out -> {
            out.writeInt(1);
            out.writeInt(0);
            out.writeInt(0);
            node(out, 0, 1, -1, 0, -1, 0);
        }));
        assertDiagnostic("tag", artifact(0, 12, 12, new Counts(1, 0, 0, 0, 0), out -> leaf(out, 7, -1)));
        assertDiagnostic("patch ID", artifact(0, 12, 12, new Counts(1, 0, 0, 0, 0), out -> leaf(out, 2, 0)));
        assertDiagnostic("operand", artifact(0, 12, 12, new Counts(1, 0, 0, 0, 0), out -> leaf(out, 1, 0)));
        assertDiagnostic("node actions", artifact(0, 12, 12, new Counts(1, 0, 0, 0, 0), out -> leaf(out, 0, -1)));
        assertDiagnostic("strictly increasing", artifact(0, 12, 12, new Counts(1, 0, 1, 2, 0), out -> {
            out.writeInt(1);
            out.writeInt(-1);
            out.writeInt(2);
            out.writeChar('a');
            out.writeInt(0);
            out.writeChar('a');
            out.writeInt(0);
        }));
    }

    @Test
    void keepsExactRawInputForOriginalActionAndEmptyOutputFilter() throws IOException {
        final byte[] file = artifact(1, 12, 12, new Counts(3, 2, 1, 1, 1), out -> {
            writeText(out, "Na");
            out.writeInt(2);
            out.writeInt(1);
            out.writeInt(1);
            out.writeChar('ε');
            out.writeInt(0);
            leaf(out, 1, -1);
            leaf(out, 2, 0);
            node(out, 0, 2, 0, 0, -1, 0, 1);
            startPass(out, false, 0, 0, 1);
            literalRule(out, 'Έ', "ε");
            startPass(out, false, 0, 0, 2);
            literalRule(out, 'ε', "z");
            literalRule(out, 'X', "");
        });
        final CompiledTrieV8 stemmer = read(file);
        assertTrue(stemmer.metadata().filtered());
        assertEquals("Έ", stemmer.stem("Έ"));
        assertEquals("X", stemmer.stem("X"));
        assertEquals("XX", stemmer.stem("XX"));
        assertEquals("z!", stemmer.stem("ε!"));
    }

    @Test
    void exposesAllFilterStagesAsOnePatchOnTheOriginalWord() throws IOException {
        final byte[] file = artifact(1, 12, 12, new Counts(2, 1, 1, 0, 1), out -> {
            writeText(out, "Da");
            out.writeInt(1);
            out.writeInt(0);
            out.writeInt(0);
            leaf(out, 2, 0);
            node(out, 0, 1, -1, 0, -1, 0);
            startPass(out, false, 0, 0, 1);
            literalRule(out, 'X', "pq");
            startPass(out, false, 0, 0, 1);
            literalRule(out, 'q', "rs");
        });
        final FrequencyTrie<CompiledPatchCommand> trie =
                StemmerPatchTrieLoader.loadBinaryCompiled(new ByteArrayInputStream(file));
        final String word = "aXby";
        final String expected = "aprsb";
        assertEquals(expected, read(file).stem(word));
        assertEquals(expected, trie.get(word).apply(word));
        assertEquals(expected, trie.getNormalizedString(word).apply(word));
        assertEquals("p", trie.get("X").apply("X"));
        assertEquals("", trie.get("").apply(""));
        assertEquals(1, trie.getEntries(word).getFirst().count());
        for (LookupMode mode : LookupMode.values()) {
            final FrequencyTrie<CompiledPatchCommand> view = trie.withLookupMode(mode);
            assertEquals(mode, view.lookupMode());
            final CompiledPatchCommand[] commands = view.getAll(word);
            assertEquals(1, commands.length);
            assertEquals(expected, commands[0].apply(word));
            assertEquals(1, view.getAll(new StringBuilder(word), (value, count, rank) -> {
                assertEquals(expected, value.apply(word));
                assertEquals(1, count);
                assertEquals(0, rank);
                return false;
            }, 4));
            final char[] slice = ("-" + word + "-").toCharArray();
            assertTrue(view.getFirstNormalized(slice, 1, word.length(), (value, count, rank) -> {
                assertEquals(expected, value.apply(word));
                return true;
            }));
            assertEquals(0, view.getAll(word, (value, count, rank) -> {
                throw new AssertionError("A zero limit must not visit any results.");
            }, 0));
        }
    }

    @Test
    void enforcesFilterLengthsAndRestartBudget() throws IOException {
        final byte[] overLength = artifact(1, 12, 12, new Counts(1, 0, 0, 0, 0), out -> {
            leaf(out, 1, -1);
            startPass(out, false, 0, 0, 1);
            literalRule(out, 'a', "aa");
            out.writeInt(0);
        });
        assertThrows(IllegalStateException.class, () -> read(overLength).stem("aaaaaaa"));
        final byte[] overRewrites = artifact(1, 12, 12, new Counts(1, 0, 0, 0, 0), out -> {
            leaf(out, 1, -1);
            startPass(out, true, 0, 1, 1);
            literalRule(out, 'a', "a");
            out.writeInt(0);
        });
        assertThrows(IllegalStateException.class, () -> read(overRewrites).stem("a"));
    }

    @Test
    void streamingLeftContextUsesSentinelAfterADeletion() throws IOException {
        final byte[] file = artifact(1, 12, 12, new Counts(1, 0, 0, 0, 1), out -> {
            writeText(out, "Na");
            leaf(out, 2, 0);
            startPass(out, false, 0, 0, 2);
            literalRule(out, 'a', "");

            out.writeByte(2);
            writeClass(out, '\0');
            out.writeInt(1);
            writeClass(out, 'b');
            out.writeByte(1);
            writeText(out, "z");
            out.writeInt(0);
        });
        final CompiledTrieV8 stemmer = read(file);
        assertEquals("z", stemmer.stem("ab"));
        assertEquals("b", stemmer.stem("b"));
        assertEquals("bc", stemmer.stem("abc"));
    }

    @Test
    void restartLeftContextPreservesMatchedUnitAndTestsFollowingBoundary() throws IOException {
        final byte[] file = artifact(1, 12, 12, new Counts(1, 0, 0, 0, 1), out -> {
            writeText(out, "Na");
            leaf(out, 2, 0);
            startPass(out, true, 2, 1, 2);
            out.writeByte(2);
            writeClass(out, 'x');
            out.writeInt(1);
            writeClass(out, 'a');
            out.writeByte(1);
            writeText(out, "b");
            literalRule(out, 'a', "c");
            out.writeInt(0);
        });
        final CompiledTrieV8 stemmer = read(file);
        assertEquals("xb", stemmer.stem("xa"));
        assertEquals("a", stemmer.stem("a"));
        assertEquals("xcz", stemmer.stem("xaz"));
        assertEquals("zc", stemmer.stem("za"));
    }

    @Test
    void indexedStreamingRulesPreservePriorityAndNegatedClassesOutsideIndex() {
        final V8RewriteFilter.Context any = new V8RewriteFilter.Context(0, null);
        final V8RewriteFilter.CharacterClass excludeX = new V8RewriteFilter.CharacterClass(true, new char[] {'x'});
        final V8RewriteFilter.CharacterClass onlyB = new V8RewriteFilter.CharacterClass(false, new char[] {'b'});
        final V8RewriteFilter.CharacterClass onlyX = new V8RewriteFilter.CharacterClass(false, new char[] {'x'});
        final V8RewriteFilter.Rule[] rules = {
            new V8RewriteFilter.Rule(any, new V8RewriteFilter.CharacterClass[] {onlyB}, any, "B"),
            new V8RewriteFilter.Rule(any, new V8RewriteFilter.CharacterClass[] {excludeX}, any, "!"),
            new V8RewriteFilter.Rule(any, new V8RewriteFilter.CharacterClass[] {onlyX}, any, "X")
        };
        final V8RewriteFilter.Pass pass = new V8RewriteFilter.Pass(0, 0, rules);
        final V8RewriteFilter indexed = new V8RewriteFilter(new V8RewriteFilter.Pass[] {pass}, 12, bytes -> true);
        final V8RewriteFilter scanned = new V8RewriteFilter(new V8RewriteFilter.Pass[] {pass}, 12, bytes -> false);
        assertEquals("BX!!", indexed.apply("bx\u0400a"));
        assertEquals(scanned.apply("bx\u0400a"), indexed.apply("bx\u0400a"));
    }

    @Test
    void prefixOnlyPassRewritesOnceAndChecksLengthAfterCopyingTail() {
        final V8RewriteFilter.Context boundary = new V8RewriteFilter.Context(1, null);
        final V8RewriteFilter.Context any = new V8RewriteFilter.Context(0, null);
        final V8RewriteFilter.Rule[] rules = {
            new V8RewriteFilter.Rule(boundary, filterPattern('a'), any, ""),
            new V8RewriteFilter.Rule(boundary, filterPattern('b'), any, "bb"),
            new V8RewriteFilter.Rule(boundary, filterPattern('c'), any, "c")
        };
        final V8RewriteFilter filter = new V8RewriteFilter(
                new V8RewriteFilter.Pass[] {new V8RewriteFilter.Pass(0, 0, rules)}, 3, bytes -> true);
        final String identity = "cab";
        assertSame(identity, filter.apply(identity));
        assertEquals("aa", filter.apply("aaa"));
        assertEquals("bba", filter.apply("ba"));
        assertThrows(IllegalStateException.class, () -> filter.apply("baa"));
    }

    private static V8RewriteFilter.CharacterClass[] filterPattern(final char unit) {
        return new V8RewriteFilter.CharacterClass[] {new V8RewriteFilter.CharacterClass(false, new char[] {unit})};
    }

    @Test
    void reusesOneStemmerConcurrently() throws Exception {
        final CompiledTrieV8 stemmer = read(grouped('\uffff'));
        final List<Callable<String>> actions = new ArrayList<>();
        for (int repeat = 0; repeat < 32; repeat++) {
            actions.add(() -> stemmer.stem("alpha"));
            actions.add(() -> stemmer.stem("raw"));
        }
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            final List<Future<String>> results = executor.invokeAll(actions);
            for (int index = 0; index < results.size(); index++) {
                assertEquals(index % 2 == 0 ? "alph" : "raw", results.get(index).get());
            }
        }
    }

    private static byte[] grouped(final char upperMember) throws IOException {
        return artifact(0, 12, 12, new Counts(4, 3, 1, 2, 2), out -> {
            writeText(out, "Da");
            writeText(out, "R!");
            out.writeInt(3);
            out.writeInt(2);
            out.writeInt(2);
            out.writeChar('a');
            out.writeInt(0);
            out.writeChar(upperMember);
            out.writeInt(1);
            leaf(out, 2, 0);
            leaf(out, 2, 1);
            leaf(out, 1, -1);
            node(out, 0, 1, -1, 0, -1, 0, 1, 2);
        });
    }

    private static byte[] patchFile(final String patch, final int outputCap) throws IOException {
        return artifact(0, 12, outputCap, new Counts(1, 0, 0, 0, 1), out -> {
            writeText(out, patch);
            leaf(out, 2, 0);
        });
    }

    private static void startPass(final DataOutputStream out, final boolean restart, final int minimumLength,
            final int rewriteLimit, final int rules) throws IOException {
        out.writeInt(1);
        out.writeBoolean(restart);
        out.writeInt(minimumLength);
        out.writeInt(rewriteLimit);
        out.writeInt(rules);
    }

    private static void literalRule(final DataOutputStream out, final char member, final String replacement)
            throws IOException {
        out.writeByte(0);
        out.writeInt(1);
        writeClass(out, member);
        out.writeByte(0);
        writeText(out, replacement);
    }

    private static void writeClass(final DataOutputStream out, final char member) throws IOException {
        out.writeBoolean(false);
        out.writeInt(1);
        out.writeChar(member);
    }

    private static void assertDiagnostic(final String expected, final byte[] input) {
        final IOException exception = assertThrows(IOException.class, () -> read(input));
        assertTrue(exception.getMessage().contains(expected), exception::getMessage);
    }

    private static byte[] withInt(final int position, final int value) throws IOException {
        final byte[] changed = GOLDEN.clone();
        ByteBuffer.wrap(changed).putInt(position, value);
        return gzip(changed);
    }

    private static CompiledTrieV8 read(final byte[] input) throws IOException {
        return CompiledTrieV8.load(new ByteArrayInputStream(input));
    }

    private static void leaf(final DataOutputStream out, final int actionTag, final int operand) throws IOException {
        node(out, -1, actionTag, operand, actionTag, operand);
    }

    private static void node(final DataOutputStream out, final int table, final int end, final int endArgument,
            final int early, final int earlyArgument, final int... children) throws IOException {
        out.writeInt(table);
        out.writeByte(end);
        out.writeInt(endArgument);
        out.writeByte(early);
        out.writeInt(earlyArgument);
        for (final int child : children) {
            out.writeInt(child);
        }
    }

    private static void writeText(final DataOutputStream out, final String text) throws IOException {
        out.writeInt(text.length());
        out.writeChars(text);
    }

    private static byte[] artifact(final int flags, final int keyCap, final int outCap, final Counts counts,
            final BodyWriter bodyWriter) throws IOException {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(buffer)) {
            for (final int value : new int[] {0x45475452, 8, 0x52585338, flags, 5, 12, keyCap, outCap, 0, 0,
                    counts.nodes, counts.edges, counts.tables, counts.members, counts.patches}) {
                out.writeInt(value);
            }
            out.write(new byte[32]);
            writeText(out, "grammar-revision");
            writeText(out, "compiler-revision");
            bodyWriter.write(out);
            out.write(sha256(buffer.toByteArray()));
        }
        return gzip(buffer.toByteArray());
    }

    private static byte[] sha256(final byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (final NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static byte[] gzip(final byte[] payload) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(payload);
        }
        return out.toByteArray();
    }

    private record Counts(int nodes, int edges, int tables, int members, int patches) {
    }

    @FunctionalInterface
    private interface BodyWriter {
        void write(DataOutputStream out) throws IOException;
    }

    private static final class OwnershipStream extends ByteArrayInputStream {

        boolean closed;

        OwnershipStream(final byte[] input) {
            super(input);
        }

        @Override
        public void close() {
            this.closed = true;
        }
    }
}
