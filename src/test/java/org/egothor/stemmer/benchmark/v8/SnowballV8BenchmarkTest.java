/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.benchmark.v8;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Integration checks using the opt-in official reference and pinned corpus. */
final class SnowballV8BenchmarkTest {
    @Test
    void timesBothImplementationsOverTheSameCorpusOrder() throws IOException {
        final SnowballV8Benchmark.Corpus corpus = corpus();
        corpus.setUp();
        final SnowballV8Benchmark.Worker radixor = new SnowballV8Benchmark.Worker();
        final SnowballV8Benchmark.Worker snowball = new SnowballV8Benchmark.Worker();
        radixor.setUp(corpus);
        snowball.setUp(corpus);
        final SnowballV8Benchmark benchmark = new SnowballV8Benchmark();
        for (int index = 0; index < 60_000; index++) {
            assertEquals(benchmark.snowballJava(corpus, snowball), benchmark.radixorV8(corpus, radixor));
        }
    }

    @Test
    void refusesTrieFromDifferentGrammarBeforeTiming() {
        final SnowballV8Benchmark.Corpus corpus = corpus();
        corpus.grammarSha256 = "0".repeat(64);
        assertTrue(assertThrows(IOException.class, corpus::setUp).getMessage().contains("grammar digest"));
    }

    @Test
    void refusesVocabularyDifferentFromPinnedBytes() {
        final SnowballV8Benchmark.Corpus corpus = corpus();
        corpus.vocabularySha256 = "0".repeat(64);
        assertTrue(assertThrows(IOException.class, corpus::setUp).getMessage().contains("Vocabulary"));
    }

    private static SnowballV8Benchmark.Corpus corpus() {
        final SnowballV8Benchmark.Corpus corpus = new SnowballV8Benchmark.Corpus();
        corpus.language = System.getProperty("snowballTestLanguage");
        corpus.triePath = System.getProperty("snowballTestTrie");
        corpus.vocabularyPath = System.getProperty("snowballTestVocabulary");
        corpus.vocabularySha256 = System.getProperty("snowballTestVocabularySha");
        corpus.grammarSha256 = System.getProperty("snowballTestGrammarSha");
        corpus.sourceRevision = System.getProperty("snowballTestRevision");
        return corpus;
    }
}
