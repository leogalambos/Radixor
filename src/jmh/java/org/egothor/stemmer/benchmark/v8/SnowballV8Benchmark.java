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
package org.egothor.stemmer.benchmark.v8;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import org.egothor.stemmer.internal.v8.CompiledTrieV8;
import org.egothor.stemmer.internal.v8.TrieV8Metadata;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.tartarus.snowball.SnowballStemmer;

/** Compares v8 with the official Snowball 3.2.1 Java implementation after exact differential verification. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class SnowballV8Benchmark {
    private static final int MAX_VOCABULARY_BYTES = 32 << 20;
    private static final int GENERATED_INPUTS = 2_000;

    /**
     * Executes the same differential and provenance checks used by each JMH trial.
     *
     * @param arguments language, trie path, vocabulary path, vocabulary digest, grammar digest and revision
     * @throws IOException if a file cannot be authenticated, loaded, or compared
     */
    public static void main(final String[] arguments) throws IOException {
        if (arguments.length != 6) {
            throw new IllegalArgumentException("Expected language, trie, vocabulary, vocabulary SHA-256, "
                    + "grammar SHA-256, and source revision.");
        }
        load(arguments[0], arguments[1], arguments[2], arguments[3], arguments[4], arguments[5]);
    }

    /** Shares one validated trie and corpus across readers in a trial. */
    @State(Scope.Benchmark)
    public static class Corpus {
        /** Exact upstream algorithm ID. */
        @Param({"czech"})
        public String language;
        /** Path to the v8 artifact. */
        @Param({""})
        public String triePath;
        /** Path to the unmodified upstream vocabulary, in plain text or GZIP framing. */
        @Param({""})
        public String vocabularyPath;
        /** SHA-256 of the original vocabulary file. */
        @Param({""})
        public String vocabularySha256;
        /** SHA-256 of the corresponding published grammar. */
        @Param({""})
        public String grammarSha256;
        /** Upstream revision corresponding to the official Java release. */
        @Param({""})
        public String sourceRevision;

        private Prepared prepared;

        /**
         * Loads once and fails the trial if any in-domain result disagrees.
         *
         * @throws IOException if verification fails
         */
        @Setup(Level.Trial)
        public void setUp() throws IOException {
            this.prepared = load(this.language, this.triePath, this.vocabularyPath, this.vocabularySha256,
                    this.grammarSha256, this.sourceRevision);
        }
    }

    /** Holds one reusable official stemmer and one corpus index per benchmark thread. */
    @State(Scope.Thread)
    public static class Worker {
        private int index;
        private SnowballStemmer reference;

        /**
         * Instantiates the official algorithm once for the benchmark thread.
         *
         * @param corpus verified benchmark input
         * @throws IOException if the official algorithm is unavailable
         */
        @Setup(Level.Trial)
        public void setUp(final Corpus corpus) throws IOException {
            this.reference = newReference(corpus.language);
        }

        private String next(final String[] words) {
            final String word = words[this.index++];
            if (this.index == words.length) {
                this.index = 0;
            }
            return word;
        }
    }

    /**
     * Stems one word with the loaded v8 trie.
     *
     * @param corpus verified corpus and trie
     * @param worker thread-local corpus cursor
     * @return the resulting stem
     */
    @Benchmark
    public String radixorV8(final Corpus corpus, final Worker worker) {
        return corpus.prepared.trie().stem(worker.next(corpus.prepared.words()));
    }

    /**
     * Stems one word using the official Java Snowball implementation and the empty-result policy.
     *
     * @param corpus verified corpus
     * @param worker thread-local official stemmer and corpus cursor
     * @return the resulting stem
     */
    @Benchmark
    public String snowballJava(final Corpus corpus, final Worker worker) {
        return stem(worker.reference, worker.next(corpus.prepared.words()));
    }

    private static Prepared load(final String language, final String triePath, final String vocabularyPath,
            final String vocabularySha256, final String grammarSha256, final String sourceRevision)
            throws IOException {
        final Path path = Path.of(triePath);
        final long started = System.nanoTime();
        final CompiledTrieV8 candidate = CompiledTrieV8.load(path);
        final long loadTime = System.nanoTime() - started;
        final TrieV8Metadata metadata = candidate.metadata();
        if (!metadata.grammarSha256().equals(grammarSha256) || !metadata.sourceRevision().equals(sourceRevision)) {
            throw new IOException("Trie grammar digest or source revision does not match the published reference.");
        }
        final byte[] original;
        try (InputStream input = Files.newInputStream(Path.of(vocabularyPath))) {
            original = input.readNBytes(MAX_VOCABULARY_BYTES + 1);
        }
        if (original.length > MAX_VOCABULARY_BYTES || !digest(original).equals(vocabularySha256)) {
            throw new IOException("Vocabulary size or SHA-256 does not match the published manifest.");
        }
        final SnowballStemmer reference = newReference(language);
        final List<String> words = new ArrayList<>();
        final ByteArrayInputStream bytes = new ByteArrayInputStream(original);
        long line = 0;
        int skipped = 0;
        int emptyStems = 0;
        try (InputStream input = vocabularyPath.endsWith(".gz") ? new GZIPInputStream(bytes) : bytes;
                BufferedReader lines = new BufferedReader(new InputStreamReader(input,
                        StandardCharsets.UTF_8.newDecoder()))) {
            String word;
            while ((word = lines.readLine()) != null) {
                line++;
                if (word.length() > metadata.maxInputLength()) {
                    skipped++;
                    continue;
                }
                if (verify(candidate, reference, word, "vocabulary line " + line)) {
                    emptyStems++;
                }
                words.add(word);
            }
        }
        if (words.isEmpty()) {
            throw new IOException("No vocabulary words lie within the compiled input domain.");
        }
        verifyGenerated(candidate, reference);
        final long uncompressedBytes;
        try (GZIPInputStream input = new GZIPInputStream(Files.newInputStream(path))) {
            uncompressedBytes = input.transferTo(OutputStream.nullOutputStream());
        }
        System.out.printf("Differential %s: %d words, %d outside R, %d empty reference results, %d generated cases.%n",
                language, words.size(), skipped, emptyStems, GENERATED_INPUTS + 1);
        System.out.printf("revision=%s grammarSha256=%s vocabularySha256=%s fingerprint=%s filtered=%b%n",
                sourceRevision, grammarSha256, vocabularySha256, candidate.fingerprint(), metadata.filtered());
        System.out.printf("loadNs=%d compressedBytes=%d uncompressedBytes=%d nodes=%d edges=%d groupMembers=%d%n",
                loadTime, Files.size(path), uncompressedBytes, metadata.nodeCount(), metadata.edgeCount(),
                metadata.groupMemberCount());
        return new Prepared(candidate, words.toArray(String[]::new));
    }

    private static void verifyGenerated(final CompiledTrieV8 candidate, final SnowballStemmer reference)
            throws IOException {
        verify(candidate, reference, "", "empty input");
        final SplittableRandom random = new SplittableRandom(20260414L);
        final String alphabet = "abcdefghijklmnopqrstuvwxyz-'0123456789ąáčéåαωıßσ";
        for (int index = 0; index < GENERATED_INPUTS; index++) {
            final int length = random.nextInt(candidate.maxInputLength() + 1);
            final StringBuilder word = new StringBuilder(length);
            for (int cursor = 0; cursor < length; cursor++) {
                word.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            verify(candidate, reference, word.toString(), "generated case " + index);
        }
    }

    private static boolean verify(final CompiledTrieV8 candidate, final SnowballStemmer reference,
            final String word, final String location) throws IOException {
        reference.setCurrent(word);
        reference.stem();
        final String result = reference.getCurrent();
        if (!candidate.stem(word).equals(result.isEmpty() ? word : result)) {
            throw new IOException("Snowball v8 differential mismatch at " + location + '.');
        }
        return result.isEmpty();
    }

    private static String stem(final SnowballStemmer reference, final String word) {
        reference.setCurrent(word);
        reference.stem();
        final String result = reference.getCurrent();
        return result.isEmpty() ? word : result;
    }

    private static SnowballStemmer newReference(final String language) throws IOException {
        if (!language.matches("[a-z][a-z_]*")) {
            throw new IOException("Invalid official Snowball algorithm ID.");
        }
        try {
            return Class.forName("org.tartarus.snowball.ext." + language + "Stemmer")
                    .asSubclass(SnowballStemmer.class).getConstructor().newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new IOException("No official Java Snowball comparator exists for " + language + '.', exception);
        }
    }

    private static String digest(final byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable.", exception);
        }
    }

    private record Prepared(CompiledTrieV8 trie, String[] words) {
    }
}
