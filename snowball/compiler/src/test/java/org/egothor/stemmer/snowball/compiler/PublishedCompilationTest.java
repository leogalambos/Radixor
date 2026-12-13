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
