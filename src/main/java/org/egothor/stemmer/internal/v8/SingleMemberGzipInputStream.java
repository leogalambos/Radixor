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
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/** Validates and decodes a bounded, single-member GZIP stream without owning its source. */
final class SingleMemberGzipInputStream extends InflaterInputStream {

    private static final int BUFFER_BYTES = 8192;
    private static final long COMPRESSED_LIMIT = 64L << 20;
    private static final long PAYLOAD_LIMIT = 128L << 20;
    private static final int HEADER_CRC_FLAG = 2;
    private static final int EXTRA_FLAG = 4;
    private static final int NAME_FLAG = 8;
    private static final int COMMENT_FLAG = 16;

    private final PushbackInputStream source;
    private final CRC32 payloadCrc = new CRC32();
    private long remaining = PAYLOAD_LIMIT;
    private boolean finished;
    private boolean closed;

    private SingleMemberGzipInputStream(final PushbackInputStream source) {
        super(source, new Inflater(true), BUFFER_BYTES);
        this.source = source;
    }

    /* default */ static SingleMemberGzipInputStream open(final InputStream input) throws IOException {
        final PushbackInputStream source = new PushbackInputStream(
                new BufferedInputStream(new BoundedCompressedStream(input), BUFFER_BYTES), BUFFER_BYTES);
        readHeader(source);
        return new SingleMemberGzipInputStream(source);
    }

    private static void readHeader(final PushbackInputStream source) throws IOException {
        final CRC32 checksum = new CRC32();
        final CheckedInputStream header = new CheckedInputStream(source, checksum);
        if (readByte(header) != 0x1f || readByte(header) != 0x8b || readByte(header) != 8) {
            throw new ZipException("Radixor v8 file must contain one GZIP member using DEFLATE.");
        }
        final int flags = readByte(header);
        if ((flags & 0xe0) != 0) {
            throw new ZipException("Radixor v8 GZIP member has reserved header bits set.");
        }
        discard(header, 6);
        if ((flags & EXTRA_FLAG) != 0) {
            final int size = readByte(header) | (readByte(header) << 8);
            discard(header, size);
        }
        if ((flags & NAME_FLAG) != 0) {
            discardCString(header);
        }
        if ((flags & COMMENT_FLAG) != 0) {
            discardCString(header);
        }
        if ((flags & HEADER_CRC_FLAG) != 0) {
            final int expected = readByte(source) | (readByte(source) << 8);
            if (expected != (int) (checksum.getValue() & 0xffff)) {
                throw new ZipException("Radixor v8 GZIP header CRC mismatch.");
            }
        }
    }

    private static void discard(final InputStream input, final int count) throws IOException {
        for (int index = 0; index < count; index++) {
            readByte(input);
        }
    }

    private static void discardCString(final InputStream input) throws IOException {
        // The compressed byte budget also bounds optional header fields.
        int unit = readByte(input);
        while (unit != 0) {
            unit = readByte(input);
        }
    }

    private static int readByte(final InputStream input) throws IOException {
        final int value = input.read();
        if (value < 0) {
            throw new EOFException("Truncated Radixor v8 GZIP member.");
        }
        return value;
    }

    private static long littleEndianInt(final InputStream input) throws IOException {
        return readByte(input) | (readByte(input) << 8) | (readByte(input) << 16) | ((long) readByte(input) << 24);
    }

    @Override
    public int read(final byte[] target, final int offset, final int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, target.length);
        if (this.closed) {
            throw new IOException("Radixor v8 GZIP decoder is closed.");
        }
        if (length == 0) {
            return 0;
        }
        if (this.finished) {
            return -1;
        }
        final int request = (int) Math.min(length, Math.max(1L, this.remaining));
        final int read = super.read(target, offset, request);
        if (read < 0) {
            validateTrailer();
            this.finished = true;
        } else {
            if (read > this.remaining) {
                throw new ZipException("Radixor v8 uncompressed payload exceeds 128 MiB.");
            }
            this.remaining -= read;
            this.payloadCrc.update(target, offset, read);
        }
        return read;
    }

    private void validateTrailer() throws IOException {
        if (!this.inf.finished()) {
            throw new ZipException("Radixor v8 GZIP member ended before the DEFLATE stream finished.");
        }
        // The inflater may have read the trailer and subsequent bytes into its input buffer.
        final int unread = this.inf.getRemaining();
        this.source.unread(this.buf, this.len - unread, unread);
        final long checksum = littleEndianInt(this.source);
        final long size = littleEndianInt(this.source);
        if (checksum != this.payloadCrc.getValue() || size != PAYLOAD_LIMIT - this.remaining) {
            throw new ZipException("Radixor v8 GZIP trailer CRC or size mismatch.");
        }
        if (this.source.read() != -1) {
            throw new ZipException("Trailing data after the Radixor v8 GZIP member.");
        }
    }

    @Override
    public void close() {
        // This stream owns the inflater. The API caller owns the compressed input stream.
        if (!this.closed) {
            this.closed = true;
            this.inf.end();
        }
    }

    /** Enforces the compressed byte limit while borrowing the underlying source. */
    private static final class BoundedCompressedStream extends FilterInputStream {

        private long remaining = COMPRESSED_LIMIT;

        /* default */ BoundedCompressedStream(final InputStream input) {
            super(input);
        }

        @Override
        public int read() throws IOException {
            final int value = this.in.read();
            if (value >= 0) {
                if (this.remaining == 0) {
                    throw limitExceeded();
                }
                this.remaining--;
            }
            return value;
        }

        @Override
        public int read(final byte[] target, final int offset, final int length) throws IOException {
            if (length == 0) {
                return 0;
            }
            if (this.remaining == 0) {
                return read();
            }
            final int count = this.in.read(target, offset, (int) Math.min(length, this.remaining));
            if (count > 0) {
                this.remaining -= count;
            }
            return count;
        }

        private static ZipException limitExceeded() {
            return new ZipException("Radixor v8 compressed input exceeds 64 MiB.");
        }
    }
}
