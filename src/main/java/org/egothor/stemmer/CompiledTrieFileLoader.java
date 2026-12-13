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

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

import org.egothor.stemmer.internal.v8.CompiledTrieV8;

/** Selects a compiled trie reader from the version in the compressed header. */
final class CompiledTrieFileLoader {

    private static final int HEADER_LIMIT = 64 << 20;
    private static final int GZIP_BUFFER_SIZE = 512;
    private static final int GZIP_TRAILER_SIZE = 8;
    private static final int V8_VERSION = 8;
    private static final int MAGIC = 0x45475452;

    private CompiledTrieFileLoader() {
    }

    /** Loads a file using the same open channel for version detection and parsing. */
    /* default */ static FrequencyTrie<CompiledPatchCommand> load(final Path path, final int maxExpandedIndex) throws IOException {
        try (SeekableByteChannel file = Files.newByteChannel(path);
                InputStream input = Channels.newInputStream(file)) {
            final int version = version(input);
            file.position(0);
            return read(input, version, maxExpandedIndex);
        }
    }

    /** Replays only the compressed prefix consumed during detection on a forward-only stream. */
    /* default */ static FrequencyTrie<CompiledPatchCommand> load(final InputStream input, final int maxExpandedIndex)
            throws IOException {
        try (BufferedInputStream buffered = new BufferedInputStream(input)) {
            buffered.mark(HEADER_LIMIT);
            final int version = version(buffered);
            buffered.reset();
            // The parser owns the remaining stream. Drop the mark before reading the payload.
            buffered.mark(0);
            return read(buffered, version, maxExpandedIndex);
        }
    }

    private static int version(final InputStream input) throws IOException {
        final PushbackInputStream members = new PushbackInputStream(new HeaderInput(input), GZIP_BUFFER_SIZE);
        final byte[] prefix = new byte[2 * Integer.BYTES];
        int offset = readMemberPrefix(members, prefix, 0);
        final boolean spansMembers = offset < prefix.length;
        while (offset < prefix.length) {
            offset = readMemberPrefix(members, prefix, offset);
        }
        final ByteBuffer fields = ByteBuffer.wrap(prefix).order(ByteOrder.BIG_ENDIAN);
        if (fields.getInt() != MAGIC) {
            throw new IOException("Invalid Radixor trie magic.");
        }
        final int version = fields.getInt();
        if (version == V8_VERSION && spansMembers) {
            throw new ZipException("A v8 trie header must fit in the first GZIP member.");
        }
        return version;
    }

    private static int readMemberPrefix(final PushbackInputStream members, final byte[] prefix, final int offset)
            throws IOException {
        try (HeaderDecoder decoder = new HeaderDecoder(members)) {
            return decoder.readPrefix(prefix, offset);
        }
    }

    private static FrequencyTrie<CompiledPatchCommand> read(final InputStream input, final int version,
            final int maxExpandedIndex) throws IOException {
        if (maxExpandedIndex < -1) {
            throw new IllegalArgumentException("maxExpandedIndex must be >= -1.");
        }
        if (version != V8_VERSION) {
            // The existing reader retains responsibility for all legacy versions.
            return StemmerPatchTrieBinaryIO.readCompiled(input, maxExpandedIndex, CompiledPatchCommand::compile);
        }
        return new V8FrequencyTrie(CompiledTrieV8.load(input));
    }

    /** Reads a prefix of one GZIP member without following adjacent members recursively. */
    private static final class HeaderDecoder extends GZIPInputStream {

        private final PushbackInputStream members;

        private HeaderDecoder(final PushbackInputStream members) throws IOException {
            super(new FilterInputStream(members) {
                @Override
                public void close() {
                    // The next member uses the same pushback stream.
                }
            }, GZIP_BUFFER_SIZE);
            this.members = members;
        }

        private static ZipException invalidDeflate(final DataFormatException cause) {
            final ZipException failure = new ZipException("Invalid compressed Radixor trie header.");
            failure.initCause(cause);
            return failure;
        }

        private int readPrefix(final byte[] prefix, final int start) throws IOException {
            int offset = start;
            // Decode incrementally to avoid the JDK's recursive GZIP member selection.
            while (offset < prefix.length) {
                final int count;
                try {
                    count = this.inf.inflate(prefix, offset, prefix.length - offset);
                } catch (final DataFormatException failure) {
                    throw invalidDeflate(failure);
                }
                offset += count;
                if (offset == prefix.length) {
                    break;
                }
                if (this.inf.finished()) {
                    final int unread = this.inf.getRemaining();
                    this.members.unread(this.buf, this.len - unread, unread);
                    // The actual format reader owns integrity validation.
                    this.members.skipNBytes(GZIP_TRAILER_SIZE);
                    break;
                }
                if (this.inf.needsDictionary()) {
                    throw new ZipException("A Radixor trie GZIP member requires a DEFLATE dictionary.");
                }
                if (this.inf.needsInput()) {
                    fill();
                } else if (count == 0) {
                    throw new ZipException("Invalid compressed Radixor trie header.");
                }
            }
            return offset;
        }

    }

    /** Bounds the compressed bytes consumed during version detection. */
    private static final class HeaderInput extends FilterInputStream {

        private int remaining = HEADER_LIMIT;

        private HeaderInput(final InputStream source) {
            super(source);
        }

        @Override
        public int read() throws IOException {
            requireBudget();
            final int value = this.in.read();
            if (value >= 0) {
                this.remaining--;
            }
            return value;
        }

        @Override
        public int read(final byte[] target, final int offset, final int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, target.length);
            if (length == 0) {
                return 0;
            }
            requireBudget();
            final int count = this.in.read(target, offset, Math.min(length, this.remaining));
            if (count > 0) {
                this.remaining -= count;
            }
            return count;
        }

        @Override
        public long skip(final long length) throws IOException {
            if (length <= 0) {
                return 0;
            }
            requireBudget();
            final long count = this.in.skip(Math.min(length, this.remaining));
            this.remaining -= (int) count;
            return count;
        }

        private void requireBudget() throws IOException {
            if (this.remaining == 0) {
                throw new ZipException("Radixor trie header exceeds the compressed size limit.");
            }
        }

        @Override
        public void close() {
            // The probe borrows the source stream.
        }
    }
}
