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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.zip.GZIPInputStream;

/**
 * Selects regular entries from an already authenticated release archive.
 * The parser never creates filesystem paths from archive entries.
 */
final class PinnedTar {
    private static final int BLOCK = 512;
    private static final int MAX_PAYLOAD_BYTES = 4 << 20;
    private static final int MAX_ENTRIES = 256;

    private PinnedTar() {
    }

    static Map<String, byte[]> select(final byte[] archive, final String root,
            final Predicate<String> wanted) throws IOException {
        final byte[] payload;
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(archive))) {
            payload = gzip.readNBytes(MAX_PAYLOAD_BYTES + 1);
        }
        if (payload.length > MAX_PAYLOAD_BYTES || payload.length % BLOCK != 0) {
            throw invalid();
        }
        final Set<String> paths = new HashSet<>();
        final Map<String, byte[]> selected = new LinkedHashMap<>();
        for (int offset = 0; offset <= payload.length - BLOCK;) {
            if (zero(payload, offset, offset + BLOCK)) {
                if (payload.length - offset < 2 * BLOCK || !zero(payload, offset, payload.length)) {
                    throw invalid();
                }
                return selected;
            }
            if (paths.size() >= MAX_ENTRIES || !text(payload, offset + 257, 5).equals("ustar")) {
                throw invalid();
            }
            int checksum = 0;
            for (int index = 0; index < BLOCK; index++) {
                checksum += index >= 148 && index < 156 ? ' ' : Byte.toUnsignedInt(payload[offset + index]);
            }
            if (checksum != octal(payload, offset + 148, 8)) {
                throw invalid();
            }
            final int size = octal(payload, offset + 124, 12);
            final int type = payload[offset + 156];
            final boolean directory = type == '5';
            if ((type != 0 && type != '0' && !directory) || (directory && size != 0)) {
                throw invalid();
            }
            final String name = text(payload, offset, 100);
            final String prefix = text(payload, offset + 345, 155);
            final String fullPath = prefix.isEmpty() ? name : prefix + '/' + name;
            final String path = directory && fullPath.endsWith("/")
                    ? fullPath.substring(0, fullPath.length() - 1) : fullPath;
            validatePath(path, root, directory, paths);
            offset += BLOCK;
            final int padded = (size + BLOCK - 1) / BLOCK * BLOCK;
            if (padded > payload.length - offset) {
                throw invalid();
            }
            if (!directory && wanted.test(path)) {
                selected.put(path, Arrays.copyOfRange(payload, offset, offset + size));
            }
            offset += padded;
        }
        throw invalid();
    }

    private static void validatePath(final String path, final String root, final boolean directory,
            final Set<String> paths) throws IOException {
        if ((directory && !path.equals(root) && !path.startsWith(root + '/'))
                || (!directory && !path.startsWith(root + '/'))
                || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || !paths.add(path)) {
            throw invalid();
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                throw invalid();
            }
        }
    }

    private static String text(final byte[] data, final int offset, final int length) throws IOException {
        int end = offset;
        while (end < offset + length && data[end] != 0) {
            if (data[end] < 32 || data[end] > 126) {
                throw invalid();
            }
            end++;
        }
        return new String(data, offset, end - offset, StandardCharsets.US_ASCII);
    }

    private static int octal(final byte[] data, final int offset, final int length) throws IOException {
        int index = offset;
        while (index < offset + length && data[index] == ' ') {
            index++;
        }
        int value = 0;
        boolean digit = false;
        while (index < offset + length && data[index] >= '0' && data[index] <= '7') {
            digit = true;
            value = value * 8 + data[index++] - '0';
            if (value > MAX_PAYLOAD_BYTES) {
                throw invalid();
            }
        }
        while (index < offset + length && (data[index] == 0 || data[index] == ' ')) {
            index++;
        }
        if (!digit || index != offset + length) {
            throw invalid();
        }
        return value;
    }

    private static boolean zero(final byte[] data, final int start, final int end) {
        for (int index = start; index < end; index++) {
            if (data[index] != 0) {
                return false;
            }
        }
        return true;
    }

    private static IOException invalid() {
        return new IOException("Malformed or unsupported Snowball release archive.");
    }
}
