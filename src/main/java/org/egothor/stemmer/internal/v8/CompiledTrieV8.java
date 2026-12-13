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
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * An immutable, thread-safe stemmer loaded from a Radixor v8 trie.
 *
 * <p>Executes the encoded graph and optional rewrite filters on raw UTF-16
 * input within the bound reported by {@link #maxInputLength()}. An empty
 * result preserves the original input. The loader retains the complete graph
 * in memory and holds no file or stream open.
 *
 * @apiNote Application code loads compiled tries through
 *          {@link org.egothor.stemmer.StemmerPatchTrieLoader#loadBinaryCompiled(Path)}.
 */
public final class CompiledTrieV8 {

    private final TrieV8Metadata metadata;
    private final String fingerprint;
    private final V8Stemmer engine;

    /* default */ CompiledTrieV8(final TrieV8Metadata metadata, final String fingerprint, final V8Stemmer engine) {
        this.metadata = metadata;
        this.fingerprint = fingerprint;
        this.engine = engine;
    }

    /**
     * Loads one complete v8 trie file. The loader closes the file on success or
     * failure.
     *
     * @param path path of the trie file
     * @return the fully validated stemmer
     * @throws IOException if the file cannot be read or its format, integrity
     *                     or contents fail validation
     * @throws NullPointerException if {@code path} is null
     */
    public static CompiledTrieV8 load(final Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return load(input);
        }
    }

    /**
     * Loads one complete v8 trie through end of stream. The stream remains
     * caller-owned and is left open, including on failure. Consumption on a
     * failed load depends on where validation failed and may include read-ahead.
     *
     * @param input stream positioned at the start of the GZIP member
     * @return the fully validated stemmer
     * @throws IOException if the stream cannot be read or its format, integrity
     *                     or contents fail validation
     * @throws NullPointerException if {@code input} is null
     */
    public static CompiledTrieV8 load(final InputStream input) throws IOException {
        return V8TrieReader.read(Objects.requireNonNull(input, "input"));
    }

    /**
     * Stems one word. The caller must ensure that its UTF-16 length is at most
     * {@link #maxInputLength()}. Inputs outside that domain have no stemming
     * guarantee.
     *
     * <p>Trie traversal requires constant auxiliary space. Dense groups use
     * constant-time lookup per traversed code unit. Sparse groups use binary
     * search over their explicit members.
     *
     * @param word original string to stem
     * @return the stem, or the original input if the result would be empty
     * @throws NullPointerException if {@code word} is null
     * @throws IllegalStateException if the traversal, selected patch or filter
     *                               cannot complete within the compiled bounds
     */
    public String stem(final String word) {
        return this.engine.stem(word);
    }

    /**
     * Returns the immutable metadata embedded in the compiled file.
     *
     * @return the trie metadata
     */
    public TrieV8Metadata metadata() {
        return this.metadata;
    }

    /**
     * Returns the maximum original word length covered by compilation.
     *
     * @return the bound in UTF-16 code units
     */
    public int maxInputLength() {
        return this.metadata.maxInputLength();
    }

    /**
     * Returns the verified SHA-256 of the canonical uncompressed payload,
     * excluding the digest field itself.
     *
     * @return the lowercase hexadecimal payload fingerprint
     */
    public String fingerprint() {
        return this.fingerprint;
    }
}
