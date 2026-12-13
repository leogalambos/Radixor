/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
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
