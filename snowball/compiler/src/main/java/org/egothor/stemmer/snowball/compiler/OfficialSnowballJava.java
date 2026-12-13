/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

/** Compiles the authenticated official Java comparator into a local build directory. */
final class OfficialSnowballJava {
    private OfficialSnowballJava() {
    }

    static void prepare(final Path directory, final Path archive, final PrintStream log) throws IOException {
        final Map<String, byte[]> sources = new PublishedSnowballRelease().javaSources(archive);
        final JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) {
            throw new IOException("A JDK is required to prepare the official Java Snowball reference.");
        }
        final List<JavaFileObject> inputs = new ArrayList<>(sources.size());
        sources.forEach((name, bytes) -> inputs.add(new Source(name, bytes)));
        Files.createDirectories(directory);
        try (StandardJavaFileManager files = javac.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            files.setLocationFromPaths(StandardLocation.CLASS_PATH, List.of());
            files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(directory));
            final boolean compiled = javac.getTask(new PrintWriter(log, true), files, null,
                    List.of("-proc:none", "--release", "21"), null, inputs).call();
            if (!compiled) {
                throw new IOException("Failed to compile the authenticated Java Snowball reference.");
            }
        }
    }

    private static final class Source extends SimpleJavaFileObject {
        private final String content;

        private Source(final String name, final byte[] bytes) {
            super(URI.create("snowball:///" + name), Kind.SOURCE);
            this.content = new String(bytes, StandardCharsets.UTF_8);
        }

        @Override
        public CharSequence getCharContent(final boolean ignoreEncodingErrors) {
            return this.content;
        }
    }
}
