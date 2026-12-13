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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.egothor.stemmer.CompiledPatchCommand;
import org.egothor.stemmer.FrequencyTrie;
import org.egothor.stemmer.ReductionMode;
import org.egothor.stemmer.StemmerPatchTrieBinaryIO;
import org.egothor.stemmer.StemmerPatchTrieLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class UnifiedTrieLoaderTest {

    private static final byte[] GOLDEN = HexFormat.of().parseHex("""
            45475452 00000008 52585338 00000000 00000005 0000000c 0000000c 0000000c
            00000000 00000000 00000001 00000000 00000000 00000000 00000000
            0000000000000000000000000000000000000000000000000000000000000000
            00000000 00000000
            ffffffff 01ffffffff 01ffffffff
            7bad7772b2a648bccbd121d51adb5849a05841c84e5780b3edd91f9ee77e4a98
            """.replaceAll("\\s", ""));

    @SuppressWarnings("deprecation") // The v7 writer accepts the serialized command values for this fixture.
    @Test
    void loadsBothFormatsUsingTheSamePathApi(@TempDir final Path directory) throws IOException {
        final Path dictionary = Files.writeString(directory.resolve("dictionary.tsv"), "run\trunning\n");
        final Path v7 = directory.resolve("dictionary.bin");
        StemmerPatchTrieBinaryIO.write(StemmerPatchTrieLoader.load(dictionary, true,
                ReductionMode.MERGE_SUBTREES_WITH_EQUIVALENT_RANKED_GET_ALL_RESULTS), v7);
        final Path v8 = directory.resolve("grammar.bin");
        gzip(v8, GOLDEN);

        final FrequencyTrie<CompiledPatchCommand> learned = StemmerPatchTrieLoader.loadBinaryCompiled(v7);
        assertEquals(7, learned.metadata().formatVersion());
        assertEquals(Integer.MAX_VALUE, learned.maxInputLength());
        assertEquals("run", learned.get("running").apply("running"));
        assertNull(learned.get("different"));
        assertEquals("run", StemmerPatchTrieLoader.loadBinaryCompiled(v7.toString(), 0)
                .get("running").apply("running"));

        final FrequencyTrie<CompiledPatchCommand> snowball = StemmerPatchTrieLoader.loadBinaryCompiled(v8);
        assertEquals(8, snowball.metadata().formatVersion());
        assertEquals(1, snowball.size());
        assertEquals(12, snowball.maxInputLength());
        final String boundary = "\uD83D\uDE02".repeat(6);
        assertEquals(boundary, snowball.get(boundary).apply(boundary));
        assertEquals(1, snowball.getAll(boundary).length);
        assertThrows(IllegalArgumentException.class, () -> snowball.get(boundary + "x"));
        assertEquals(snowball.getFingerprint(), StemmerPatchTrieLoader.loadBinaryCompiled(v8, 0).getFingerprint());
        assertEquals(snowball.getFingerprint(), StemmerPatchTrieLoader.loadBinaryCompiled(v8.toString())
                .getFingerprint());
        assertEquals(snowball.getFingerprint(), StemmerPatchTrieLoader.loadBinaryCompiled(v8.toString(), 0)
                .getFingerprint());
        try (InputStream source = Files.newInputStream(v8)) {
            assertEquals(snowball.getFingerprint(), StemmerPatchTrieLoader.loadBinaryCompiled(source).getFingerprint());
        }
    }

    @SuppressWarnings("deprecation") // The v7 writer accepts the serialized command values for this fixture.
    @Test
    void acceptsLegacyHeaderSplitAcrossGzipMembers(@TempDir final Path directory) throws IOException {
        final Path dictionary = Files.writeString(directory.resolve("dictionary.tsv"), "run\trunning\n");
        final Path compiled = directory.resolve("original");
        StemmerPatchTrieBinaryIO.write(StemmerPatchTrieLoader.load(dictionary, true,
                ReductionMode.MERGE_SUBTREES_WITH_EQUIVALENT_RANKED_GET_ALL_RESULTS), compiled);
        final byte[] payload;
        try (InputStream input = new GZIPInputStream(Files.newInputStream(compiled))) {
            payload = input.readAllBytes();
        }

        final Path split = directory.resolve("split");
        final Path remainder = directory.resolve("remainder");
        gzip(split, Arrays.copyOf(payload, Integer.BYTES));
        gzip(remainder, Arrays.copyOfRange(payload, Integer.BYTES, payload.length));
        Files.write(split, Files.readAllBytes(remainder), StandardOpenOption.APPEND);
        final String word = "running";
        assertEquals("run", StemmerPatchTrieLoader.loadBinaryCompiled(split).get(word).apply(word));
        try (InputStream source = Files.newInputStream(split)) {
            assertEquals("run", StemmerPatchTrieLoader.loadBinaryCompiled(source).get(word).apply(word));
        }
    }

    @Test
    void rejectsUnknownVersionAndInvalidV8Fingerprint(@TempDir final Path directory) throws IOException {
        final Path artifact = directory.resolve("model.rxc");
        gzip(artifact, HexFormat.of().parseHex("4547545200000063"));
        assertThrows(IOException.class, () -> StemmerPatchTrieLoader.loadBinaryCompiled(artifact));

        final byte[] corrupted = GOLDEN.clone();
        corrupted[corrupted.length - 1] ^= 1;
        gzip(artifact, corrupted);
        assertThrows(IOException.class, () -> StemmerPatchTrieLoader.loadBinaryCompiled(artifact));
    }

    @Test
    void rejectsACompiledHeaderAfterAnEmptyMember(@TempDir final Path directory) throws IOException {
        final Path artifact = directory.resolve("concatenated.rxc");
        final Path trie = directory.resolve("trie.rxc");
        gzip(artifact, new byte[0]);
        gzip(trie, GOLDEN);
        Files.write(artifact, Files.readAllBytes(trie), StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> StemmerPatchTrieLoader.loadBinaryCompiled(artifact));
    }

    private static void gzip(final Path path, final byte[] payload) throws IOException {
        try (OutputStream output = new GZIPOutputStream(Files.newOutputStream(path))) {
            output.write(payload);
        }
    }
}
