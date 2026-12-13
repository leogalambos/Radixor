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
