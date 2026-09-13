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
package org.egothor.stemmer.benchmark.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.egothor.stemmer.StemmerPatchTrieLoader.Language;
import org.egothor.stemmer.benchmark.QualityStemmerMatrix;
import org.egothor.stemmer.benchmark.QualityStemmerMatrix.Candidate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Integration checks binding report coverage to the authoritative JMH candidate registry. */
@Tag("integration")
@DisplayName("JMH stemming-quality candidate matrix")
final class QualityStemmerMatrixTest {
    /** Temporary report location. */
    @TempDir Path temporaryDirectory;

    /** Verifies discovery includes the complete current benchmark enum rather than Radixor alone. */
    @Test @DisplayName("Candidate discovery is derived from every JMH quality candidate")
    void discoversEveryCandidate() {
        final List<Candidate> candidates = QualityStemmerMatrix.candidates();
        assertEquals(Language.values().length, candidates.stream()
                .filter(candidate -> candidate.name().endsWith("_RADIXOR"))
                .filter(candidate -> !candidate.resultLanguage().equals("pl-pl-polimorf"))
                .map(Candidate::language).distinct().count());
        assertTrue(candidates.stream().anyMatch(candidate -> !candidate.name().endsWith("_RADIXOR")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("DA_DK_RADIXOR")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("YI_RADIXOR")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("SNOWBALL_CZECH_DIRECT")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("SNOWBALL_PERSIAN_DIRECT")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("SNOWBALL_POLISH_DIRECT")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("ARABIC_LUCENE_ARABIC_STEM_FILTER") && candidate.language() == Language.AR));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("BULGARIAN_LUCENE_BULGARIAN_STEM_FILTER") && candidate.language() == Language.BG_BG));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("BENGALI_LUCENE_BENGALI_STEM_FILTER") && candidate.language() == Language.BN_BD));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("GREEK_LUCENE_GREEK_STEM_FILTER") && candidate.language() == Language.EL_GR));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("INDONESIAN_LUCENE_INDONESIAN_STEM_FILTER") && candidate.language() == Language.ID_ID));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name()
                .equals("LATVIAN_LUCENE_LATVIAN_STEM_FILTER") && candidate.language() == Language.LV_LV));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("POLISH_POLIMORF_RADIXOR")
                && candidate.resultLanguage().equals("pl-pl-polimorf")));
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.name().equals("POLISH_LUCENE_STEMPEL_DIRECT")
                && candidate.resultLanguage().equals("pl-pl-polimorf")));
    }

    /** Verifies the publishable complete matrix uses only registered defaults. */
    @Test @DisplayName("Complete publication selection excludes optional models")
    void completePublicationSelectionUsesOnlyDefaultModels() {
        final List<Candidate> candidates = StemmingQualityApplication.selectCandidates(
                EnumSet.allOf(Language.class), "");
        assertEquals(Language.values().length, candidates.stream()
                .filter(candidate -> candidate.name().endsWith("_RADIXOR"))
                .map(Candidate::language).distinct().count());
        assertTrue(candidates.stream().allMatch(candidate ->
                candidate.dictionaryModelId().equals(candidate.language().defaultModelId())));
        assertTrue(candidates.stream().noneMatch(candidate ->
                candidate.dictionaryModelId().equals("pl-pl-polimorf")));
    }

    /** Verifies a complete report row exists for both modes of every discovered candidate. */
    @Test @DisplayName("Report rendering includes both modes for every discovered candidate")
    void reportContainsCompleteMatrix() throws Exception {
        final List<QualityResult> rows = new ArrayList<>();
        final List<Candidate> candidates = QualityStemmerMatrix.candidates();
        for (Candidate candidate : candidates) {
            for (ProcessingMode mode : ProcessingMode.values()) {
                rows.add(new QualityResult(candidate.name(), candidate.resultLanguage(), mode,
                        OutputPolicy.PRIMARY_OUTPUT, 1, 1, 1, 0, 1, 0, 1, 1, 1, 0, 0, 0, 0,
                        new PartitionMetrics(1.0, 1.0, 1.0, 1.0, 1.0)));
            }
        }
        final Path report = this.temporaryDirectory.resolve("matrix.csv");
        QualityReportWriter.writeCsv(report, rows);
        final String text = Files.readString(report, StandardCharsets.UTF_8);
        assertEquals(1L + 2L * candidates.size(), text.lines().count());
        for (Candidate candidate : QualityStemmerMatrix.candidates()) {
            final String prefix = "\"" + candidate.name() + "\",\"" + candidate.resultLanguage()
                    + "\",\"\",\"\",\"\",";
            assertTrue(text.contains(prefix + "\"ALL_WORDS\""));
            assertTrue(text.contains(prefix + "\"LOWERCASE_GROUPS_ONLY\""));
        }
    }
}
