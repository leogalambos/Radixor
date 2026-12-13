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
