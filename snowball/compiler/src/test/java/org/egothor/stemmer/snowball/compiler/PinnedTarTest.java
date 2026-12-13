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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

final class PinnedTarTest {
    @Test
    void selectsRegularEntry() throws IOException {
        assertArrayEquals(new byte[] {42},
                PinnedTar.select(archive('0', "release/grammar"), "release", path -> path.endsWith("grammar"))
                        .get("release/grammar"));
    }

    @Test
    void rejectsPathsOutsideRelease() throws IOException {
        for (String path : new String[] {"/absolute", "release/../escape", "release/a\\b", "release//empty"}) {
            assertThrows(IOException.class, () -> PinnedTar.select(archive('0', path), "release", name -> false));
        }
    }

    @Test
    void rejectsLinksEvenWhenUnselected() {
        assertThrows(IOException.class,
                () -> PinnedTar.select(archive('2', "release/link"), "release", name -> false));
    }

    @Test
    void rejectsDuplicateEntries() {
        assertThrows(IOException.class,
                () -> PinnedTar.select(archive('0', "release/a", "release/a"), "release", name -> false));
    }

    private static byte[] archive(final char type, final String... paths) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            for (String path : paths) {
                final byte[] header = new byte[512];
                put(header, 0, path);
                put(header, 124, "00000000001");
                put(header, 257, "ustar");
                header[156] = (byte) type;
                Arrays.fill(header, 148, 156, (byte) ' ');
                int sum = 0;
                for (byte value : header) {
                    sum += Byte.toUnsignedInt(value);
                }
                put(header, 148, Integer.toOctalString(sum));
                gzip.write(header);
                gzip.write(42);
                gzip.write(new byte[511]);
            }
            gzip.write(new byte[1024]);
        }
        return bytes.toByteArray();
    }

    private static void put(final byte[] destination, final int offset, final String value) {
        final byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, destination, offset, bytes.length);
    }
}
