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
package org.egothor.stemmer;

import java.io.IOException;
import java.io.OutputStream;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import org.egothor.stemmer.internal.v8.CompiledTrieV8;
import org.egothor.stemmer.trie.CompiledNode;

/**
 * Read-only frequency-trie view of a deterministic v8 graph. Each word in the
 * compiled domain has one command with count one, including unchanged words.
 */
final class V8FrequencyTrie extends FrequencyTrie<CompiledPatchCommand> {

    private static final WordTraversalDirection DIRECTION = WordTraversalDirection.BACKWARD;
    private static final TrieMetadata METADATA = new TrieMetadata(8, DIRECTION,
            ReductionSettings.withDefaults(ReductionMode.MERGE_SUBTREES_WITH_EQUIVALENT_RANKED_GET_ALL_RESULTS),
            DiacriticProcessingMode.AS_IS, CaseProcessingMode.AS_IS);
    private static final CompiledPatchCommand NO_CHANGE =
            CompiledPatchCommand.compile(PatchCommandEncoder.NOOP_PATCH, DIRECTION);

    private final CompiledTrieV8 model;

    /** Constructs a view of one verified v8 model. */
    /* default */ V8FrequencyTrie(final CompiledTrieV8 model) {
        super(CompiledPatchCommand[]::new, METADATA);
        this.model = model;
    }

    private V8FrequencyTrie(final V8FrequencyTrie source, final LookupMode mode) {
        super(source, mode);
        this.model = source.model;
    }

    @Override
    public FrequencyTrie<CompiledPatchCommand> withLookupMode(final LookupMode mode) {
        Objects.requireNonNull(mode, "mode");
        return mode == lookupMode() ? this : new V8FrequencyTrie(this, mode);
    }

    @Override
    public int maxInputLength() {
        return this.model.maxInputLength();
    }

    @Override
    public CompiledPatchCommand get(final String key) {
        return getNormalizedString(key);
    }

    @Override
    public CompiledPatchCommand getNormalized(final CharSequence key) {
        requireSupportedLength(key.length());
        return getNormalizedString(key.toString());
    }

    @Override
    public CompiledPatchCommand getNormalizedString(final String key) {
        requireSupportedLength(key.length());
        return command(key, this.model.stem(key));
    }

    @Override
    public CompiledPatchCommand[] getAll(final String key) {
        return new CompiledPatchCommand[] { get(key) };
    }

    @Override
    public List<ValueCount<CompiledPatchCommand>> getEntries(final String key) {
        return List.of(new ValueCount<>(get(key), 1));
    }

    @Override
    public int getAllNormalized(final char[] key, final int offset, final int length,
            final EntrySink<? super CompiledPatchCommand> sink, final int maxResults) {
        Objects.requireNonNull(sink, "sink");
        Objects.checkFromIndexSize(offset, length, key.length);
        validateMaxResults(maxResults);
        if (maxResults == 0) {
            return 0;
        }
        requireSupportedLength(length);
        sink.accept(getNormalizedString(new String(key, offset, length)), 1, 0);
        return 1;
    }

    @Override
    public int getAllNormalized(final CharSequence key, final EntrySink<? super CompiledPatchCommand> sink,
            final int maxResults) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(sink, "sink");
        validateMaxResults(maxResults);
        if (maxResults == 0) {
            return 0;
        }
        sink.accept(getNormalized(key), 1, 0);
        return 1;
    }

    @Override
    public int getAll(final CharSequence key, final EntrySink<? super CompiledPatchCommand> sink,
            final int maxResults) {
        return getAllNormalized(key, sink, maxResults);
    }

    @Override
    public int size() {
        return this.model.metadata().nodeCount();
    }

    @Override
    public String getFingerprint() {
        return this.model.fingerprint();
    }

    @Override
    public byte[] copyFingerprintBytes() {
        return HexFormat.of().parseHex(getFingerprint());
    }

    @Override
    /* default */ CompiledNode<CompiledPatchCommand> root() {
        throw new UnsupportedOperationException("A v8 trie has no dictionary node graph.");
    }

    @Override
    public void writeTo(final OutputStream outputStream, final ValueStreamCodec<CompiledPatchCommand> valueCodec)
            throws IOException {
        Objects.requireNonNull(outputStream, "outputStream");
        Objects.requireNonNull(valueCodec, "valueCodec");
        throw new IOException("The dictionary trie writer cannot serialize a Radixor v8 graph.");
    }

    private void requireSupportedLength(final int length) {
        if (length > maxInputLength()) {
            throw new IllegalArgumentException("Radixor v8 input exceeds the compiled UTF-16 length bound.");
        }
    }

    /**
     * Encodes the net effect of the input filter, trie action and output filter as
     * an ordinary backward patch on the original word. Keep the unchanged ends
     * and replace the middle using a linear scan instead of edit distance.
     */
    private static CompiledPatchCommand command(final String word, final String stem) {
        final int prefix = sharedPrefixLength(word, stem);
        if (prefix == word.length() && prefix == stem.length()) {
            return NO_CHANGE;
        }
        int sourceEnd = word.length();
        int targetEnd = stem.length();
        while (sourceEnd > prefix && targetEnd > prefix
                && word.charAt(sourceEnd - 1) == stem.charAt(targetEnd - 1)) {
            sourceEnd--;
            targetEnd--;
        }

        final StringBuilder patch = new StringBuilder();
        final int suffix = word.length() - sourceEnd;
        if (suffix > 0) {
            patch.append('-').append(countArgument(suffix));
        }
        while (sourceEnd > prefix && targetEnd > prefix) {
            patch.append('R').append(stem.charAt(--targetEnd));
            sourceEnd--;
        }
        if (sourceEnd > prefix) {
            patch.append('D').append(countArgument(sourceEnd - prefix));
        }
        while (targetEnd > prefix) {
            patch.append('I').append(stem.charAt(--targetEnd));
        }
        return CompiledPatchCommand.compile(patch.toString(), DIRECTION);
    }

    private static int sharedPrefixLength(final String word, final String stem) {
        final int shorterLength = Math.min(word.length(), stem.length());
        int prefix = 0;
        while (prefix < shorterLength && word.charAt(prefix) == stem.charAt(prefix)) {
            prefix++;
        }
        return prefix;
    }

    // v8 bounds the source word to 4096 UTF-16 code units.
    private static char countArgument(final int count) {
        return (char) ('a' + count - 1);
    }
}
