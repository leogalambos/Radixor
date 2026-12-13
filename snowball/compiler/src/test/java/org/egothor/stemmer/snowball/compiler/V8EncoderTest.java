/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.egothor.stemmer.internal.v8.CompiledTrieV8;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class V8EncoderTest {
    @TempDir
    Path directory;

    @Test
    void roundTripsExpandingInputAndRestartOutputFilters() throws IOException {
        final RewriteFilter input = new RewriteFilter(List.of(new RewriteFilter.Pass(false,
                List.of(RewriteFilter.Rule.literal("ß", "ss")))));
        final RewriteFilter output = new RewriteFilter(List.of(new RewriteFilter.Pass(true,
                List.of(RewriteFilter.Rule.literal("s", "x")))));
        final V8Encoder encoder = new V8Encoder(new TrieNode.Leaf(new TerminalAction.Patch("Na")),
                new CompilationLimits.Budget(0));
        encoder.validateSize("", "test", input, output);
        final Path path = this.directory.resolve("filtered.gz");
        final String digest = encoder.write(path, 5, 2, 4, 4, new byte[32], "", "test", input, output);
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(path);
        assertEquals(digest, stemmer.fingerprint());
        assertTrue(stemmer.metadata().filtered());
        assertEquals(4, stemmer.metadata().keyLengthCap());
        assertEquals("xxxx", stemmer.stem("ßß"));
    }

    @Test
    void returnsOriginalInsteadOfApplyingOutputFilterAfterAFullDeletion() throws IOException {
        final RewriteFilter input = new RewriteFilter(List.of(new RewriteFilter.Pass(false,
                List.of(RewriteFilter.Rule.literal("A", "a")))));
        final RewriteFilter output = new RewriteFilter(List.of(new RewriteFilter.Pass(false,
                List.of(RewriteFilter.Rule.literal("A", "x")))));
        final V8Encoder encoder = new V8Encoder(new TrieNode.Leaf(TerminalAction.Original.RETURN_ORIGINAL),
                new CompilationLimits.Budget(0));
        encoder.validateSize("", "test", input, output);
        final Path path = this.directory.resolve("deletion.gz");
        encoder.write(path, 5, 1, 1, 1, new byte[32], "", "test", input, output);
        final CompiledTrieV8 stemmer = CompiledTrieV8.load(path);
        final String uppercase = new String(new char[] {'A'});
        assertSame(uppercase, stemmer.stem(uppercase));
    }
}
