/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/** Publishes a complete validated artifact from a uniquely created sibling file. */
final class ArtifactPublisher {
    @FunctionalInterface
    interface Writer {
        String write(Path temporary) throws IOException;
    }

    private ArtifactPublisher() {
    }

    static void checkDestination(final Path destination, final boolean overwrite) throws IOException {
        final Path target = absoluteDestination(destination);
        final Path backup = backup(target);
        if (Files.exists(backup, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(backup.toString(), null, "Recover the reserved backup first");
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!overwrite) {
                throw new FileAlreadyExistsException(target.toString(), null, "Use --overwrite to replace this file");
            }
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The overwrite destination must be a regular file.");
            }
        }
    }

    static String publish(final Path destination, final boolean overwrite, final Writer writer) throws IOException {
        final Path target = absoluteDestination(destination);
        final Path directory = target.getParent();
        checkDestination(target, overwrite);
        Files.createDirectories(directory);
        final Path temporary = Files.createTempFile(directory, ".radixor-snowball-", ".tmp");
        try {
            syncDirectory(directory);
            final String result = writer.write(temporary);
            syncFile(temporary);
            checkDestination(target, overwrite);
            if (Thread.currentThread().isInterrupted()) {
                throw new CompilationLimits.InterruptedCompilationException();
            }
            if (overwrite) {
                replace(temporary, target);
            } else {
                linkNew(temporary, target);
            }
            syncDirectory(directory);
            return result;
        } finally {
            if (Files.deleteIfExists(temporary)) {
                syncDirectory(directory);
            }
        }
    }

    private static Path absoluteDestination(final Path destination) throws IOException {
        final Path target = destination.toAbsolutePath().normalize();
        if (target.getParent() == null) {
            throw new IOException("The output must name a file below a directory.");
        }
        return target;
    }

    private static Path backup(final Path target) {
        return target.resolveSibling('.' + target.getFileName().toString() + ".radixor-backup");
    }

    private static void replace(final Path temporary, final Path target) throws IOException {
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException exception) {
            replaceWithBackup(temporary, target);
        }
    }

    private static void replaceWithBackup(final Path temporary, final Path target) throws IOException {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            linkNew(temporary, target);
            return;
        }
        final Path backup = backup(target);
        final Path directory = target.getParent();
        linkNew(target, backup);
        syncDirectory(directory);
        boolean removedTarget = false;
        try {
            Files.delete(target);
            removedTarget = true;
            syncDirectory(directory);
            linkNew(temporary, target);
            syncDirectory(directory);
        } catch (IOException failure) {
            if (removedTarget && !Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    linkNew(backup, target);
                    syncDirectory(directory);
                    Files.delete(backup);
                    syncDirectory(directory);
                } catch (IOException restoration) {
                    failure.addSuppressed(restoration);
                }
            }
            throw failure;
        }
        Files.delete(backup);
        syncDirectory(directory);
    }

    private static void linkNew(final Path source, final Path target) throws IOException {
        // An atomic move may replace the target even when REPLACE_EXISTING is absent.
        try {
            Files.createLink(target, source);
        } catch (UnsupportedOperationException exception) {
            throw new IOException("This filesystem cannot publish using a no-replacement hard link.", exception);
        }
    }

    private static void syncFile(final Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static void syncDirectory(final Path directory) throws IOException {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (UnsupportedOperationException ignored) {
            // Some Java providers expose no directory channel.
        } catch (AccessDeniedException exception) {
            if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                throw exception;
            }
            // Windows commonly refuses Java directory channels even on writable filesystems.
        }
    }
}
