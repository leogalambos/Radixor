/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PublishedCompilationTest {
    @Test
    void selectsStrictEnglishAndRequiresManifestBoundsForOtherOptimization() throws IOException {
        final PublishedSnowballRelease release = new PublishedSnowballRelease();
        assertFalse(release.candidate("english").usesReleaseOptimizations(5, 12));
        final PublishedSnowballRelease.Candidate greek = release.candidate("greek");
        assertTrue(greek.usesReleaseOptimizations(5, 12));
        assertFalse(greek.usesReleaseOptimizations(6, 12));
        assertFalse(greek.usesReleaseOptimizations(5, 11));
    }

    @Test
    void recognizesThatExpansionCanChangeWhetherADisjointOutputFilterRuns() {
        final RewriteFilter output = new RewriteFilter(List.of(new RewriteFilter.Pass(false,
                List.of(RewriteFilter.Rule.literal("b", "B")), 3)));
        assertFalse(PublishedCompilation.commutes(output, Map.of('a', "aa")));
        assertTrue(PublishedCompilation.commutes(RewriteFilter.IDENTITY, Map.of('a', "aa")));
        assertFalse(PublishedCompilation.commutes(output, Map.of('a', "")));
        assertTrue(PublishedCompilation.commutes(output, Map.of('a', "z")));
        assertFalse(PublishedCompilation.commutes(output, Map.of('a', "b")));
    }
}
