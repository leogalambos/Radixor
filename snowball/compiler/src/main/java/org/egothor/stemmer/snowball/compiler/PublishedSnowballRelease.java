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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import javax.net.ssl.HttpsURLConnection;

/**
 * Resolves the release inputs named by the checked-in provenance metadata.
 * The application authenticates bytes before parsing, compiling, or extracting.
 */
final class PublishedSnowballRelease {
    private static final String RESOURCES = "/snowball-published/";
    private static final int MAX_INPUT_BYTES = 1 << 20;
    private static final int TIMEOUT_MILLIS = 15_000;

    record Candidate(String name, String path, String digest, String q, String r) {
        boolean usesReleaseOptimizations(final int loopCap, final int inputLength) {
            // The extracted English postlude loses the grammar's Y_found guard.
            return !"english".equals(this.name) && loopCap == Integer.parseInt(this.q)
                    && inputLength == Integer.parseInt(this.r);
        }
    }

    private final Properties release;

    PublishedSnowballRelease() throws IOException {
        this.release = new Properties();
        try (InputStream input = open("snowball-v8-upstream.properties")) {
            this.release.load(input);
        }
    }

    Candidate candidate(final String name) throws IOException {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(open("snowball-v8-candidates.csv"),
                StandardCharsets.UTF_8))) {
            lines.readLine();
            String line;
            while ((line = lines.readLine()) != null) {
                final String[] fields = line.split(",", -1);
                if (fields.length < 7) {
                    throw new IOException("Malformed published Snowball grammar manifest.");
                }
                if (fields[0].equals(name)) {
                    return new Candidate(name, fields[1], fields[2], fields[3], fields[4]);
                }
            }
        }
        throw new IllegalArgumentException("Unlisted published Snowball algorithm: " + name);
    }

    String revision() {
        return this.release.getProperty("revision");
    }

    byte[] grammar(final Candidate candidate, final Path source, final Path localArchive, final Path output)
            throws IOException {
        final byte[] bytes;
        if (source != null) {
            final Path grammar;
            if (Files.isDirectory(source)) {
                final Path root = source.toRealPath();
                grammar = root.resolve(candidate.path()).toRealPath();
                if (!grammar.startsWith(root)) {
                    throw new IOException("The published grammar path escapes the supplied source directory.");
                }
            } else {
                grammar = source;
            }
            requireDifferent(grammar, output);
            try (InputStream input = Files.newInputStream(grammar)) {
                bytes = bounded(input);
            }
        } else {
            if (localArchive != null) {
                requireDifferent(localArchive, output);
            }
            final String root = "snowball-" + this.release.getProperty("version");
            final String entry = root + '/' + candidate.path();
            bytes = PinnedTar.select(archive("source", localArchive), root, entry::equals).get(entry);
            if (bytes == null) {
                throw new IOException("Published Snowball grammar is missing from its release archive.");
            }
        }
        verify(bytes, candidate.digest(), "published grammar");
        return bytes;
    }

    Map<String, byte[]> javaSources(final Path localArchive) throws IOException {
        final String root = "libstemmer_java-" + this.release.getProperty("version");
        final String prefix = root + "/java/";
        final Map<String, byte[]> entries = PinnedTar.select(archive("java", localArchive), root,
                name -> name.startsWith(prefix + "org/tartarus/snowball/") && name.endsWith(".java")
                        && !name.endsWith("/TestApp.java"));
        if (!entries.containsKey(prefix + "org/tartarus/snowball/SnowballStemmer.java")) {
            throw new IOException("The authenticated Java archive does not contain SnowballStemmer.java.");
        }
        final Map<String, byte[]> sources = new java.util.LinkedHashMap<>();
        entries.forEach((name, bytes) -> sources.put(name.substring(prefix.length()), bytes));
        return sources;
    }

    private byte[] archive(final String kind, final Path localArchive) throws IOException {
        final byte[] bytes;
        if (localArchive == null) {
            bytes = download(URI.create(this.release.getProperty(kind + "Url")));
        } else {
            try (InputStream input = Files.newInputStream(localArchive)) {
                bytes = bounded(input);
            }
        }
        verify(bytes, this.release.getProperty(kind + "Sha256"), kind + " release archive");
        return bytes;
    }

    private static byte[] download(final URI uri) throws IOException {
        final HttpsURLConnection connection = (HttpsURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        try {
            if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK) {
                throw new IOException("Snowball release server returned HTTP " + connection.getResponseCode() + '.');
            }
            try (InputStream input = connection.getInputStream()) {
                return bounded(input);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static byte[] bounded(final InputStream input) throws IOException {
        final byte[] bytes = input.readNBytes(MAX_INPUT_BYTES + 1);
        if (bytes.length > MAX_INPUT_BYTES) {
            throw new IOException("Snowball release input exceeds the 1 MiB size limit.");
        }
        return bytes;
    }

    private static void verify(final byte[] bytes, final String expected, final String description) throws IOException {
        final String actual = HexFormat.of().formatHex(V8Encoder.sha256().digest(bytes));
        if (!actual.equals(expected)) {
            throw new IOException("SHA-256 mismatch for " + description + ". Expected " + expected
                    + ", found " + actual + '.');
        }
    }

    private static void requireDifferent(final Path input, final Path output) throws IOException {
        if (Files.exists(output) && Files.isSameFile(input, output)) {
            throw new IOException("The chosen source and output artifact refer to the same file.");
        }
    }

    private static InputStream open(final String resource) throws IOException {
        final InputStream input = PublishedSnowballRelease.class.getResourceAsStream(RESOURCES + resource);
        if (input == null) {
            throw new IOException("Missing published Snowball provenance resource: " + resource);
        }
        return input;
    }
}
