/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArtifactPublisherTest {
    @TempDir
    Path directory;

    @Test
    void failedStagingPreservesDestinationAndCleansTemporaryFile() throws IOException {
        final Path target = this.directory.resolve("output");
        Files.writeString(target, "previous");
        assertThrows(IOException.class, () -> ArtifactPublisher.publish(target, true, temporary -> {
            Files.writeString(temporary, "partial");
            throw new IOException("synthetic write failure");
        }));
        assertEquals("previous", Files.readString(target));
        try (Stream<Path> entries = Files.list(this.directory)) {
            assertEquals(1, entries.count());
        }
    }

    @Test
    void publishesOnlyAnExplicitOverwrite() throws IOException {
        final Path target = this.directory.resolve("output");
        Files.writeString(target, "previous");
        assertThrows(FileAlreadyExistsException.class,
                () -> ArtifactPublisher.publish(target, false, ArtifactPublisherTest::write));
        assertEquals("previous", Files.readString(target));
        assertEquals("fingerprint", ArtifactPublisher.publish(target, true, ArtifactPublisherTest::write));
        assertEquals("validated", Files.readString(target));
    }

    private static String write(final Path path) throws IOException {
        Files.writeString(path, "validated");
        return "fingerprint";
    }
}
