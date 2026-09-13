###############################################################################
# Copyright (C) 2026, Leo Galambos
# All rights reserved.
#
# Redistribution and use in source and binary forms, with or without
# modification, are permitted provided that the following conditions are met:
#
# 1. Redistributions of source code must retain the above copyright notice,
#    this list of conditions and the following disclaimer.
#
# 2. Redistributions in binary form must reproduce the above copyright notice,
#    this list of conditions and the following disclaimer in the documentation
#    and/or other materials provided with the distribution.
#
# 3. Neither the name of the copyright holder nor the names of its contributors
#    may be used to endorse or promote products derived from this software
#    without specific prior written permission.
#
# THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
# AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
# IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
# ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
# LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
# CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
# SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
# INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
# CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
# ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
# POSSIBILITY OF SUCH DAMAGE.
###############################################################################

"""Regression tests for the bounded Lucene continuation campaign."""

from __future__ import annotations

import csv
import hashlib
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
SPEED_SOURCE = ROOT / "src/jmh/java/org/egothor/stemmer/benchmark/MultiLanguageStemmerComparisonBenchmark.java"
QUALITY_SOURCE = ROOT / "src/jmh/java/org/egothor/stemmer/benchmark/StemmerComparisonBenchmarkQuality.java"
RUNNER = ROOT / "tools/run-targeted-lucene-continuation.sh"
PUBLISHED_SPEED = ROOT / "docs/benchmarks/data/java-lucene-continuation-speed-2026-09-13.csv"
PUBLISHED_QUALITY = ROOT / "docs/benchmarks/data/java-lucene-continuation-quality-2026-09-13.csv"
ENVIRONMENT_DOC = ROOT / "docs/benchmarks/reference/environment.md"

CASES = {
    "arabic": "ARABIC_LUCENE_ARABIC_STEM_FILTER",
    "bulgarian": "BULGARIAN_LUCENE_BULGARIAN_STEM_FILTER",
    "bengali": "BENGALI_LUCENE_BENGALI_STEM_FILTER",
    "greek": "GREEK_LUCENE_GREEK_STEM_FILTER",
    "indonesian": "INDONESIAN_LUCENE_INDONESIAN_STEM_FILTER",
    "latvian": "LATVIAN_LUCENE_LATVIAN_STEM_FILTER",
}


class TargetedLuceneContinuationTest(unittest.TestCase):
    """Keeps every new comparator paired with a same-hardware Radixor baseline."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.speed_source = SPEED_SOURCE.read_text(encoding="utf-8")
        cls.quality_source = QUALITY_SOURCE.read_text(encoding="utf-8")
        cls.runner = RUNNER.read_text(encoding="utf-8")

    def test_all_six_quality_candidates_are_registered_and_selected(self) -> None:
        for candidate in CASES.values():
            with self.subTest(candidate=candidate):
                self.assertIn(candidate, self.quality_source)
                self.assertIn(candidate, self.runner)

    def test_every_speed_comparator_has_a_co_measured_radixor_baseline(self) -> None:
        for language in CASES:
            comparator = {
                "arabic": "arabicLuceneArabicStemFilter",
                "bulgarian": "bulgarianLuceneBulgarianStemFilter",
                "bengali": "bengaliLuceneBengaliStemFilter",
                "greek": "greekLuceneGreekStemFilter",
                "indonesian": "indonesianLuceneIndonesianStemFilter",
                "latvian": "latvianLuceneLatvianStemFilter",
            }[language]
            with self.subTest(language=language):
                self.assertIn(f"void {language}Radixor(", self.speed_source)
                self.assertIn(f"void {comparator}(", self.speed_source)
                self.assertIn(f"{language}Radixor", self.runner)
                self.assertIn(comparator, self.runner)

    def test_campaign_captures_machine_and_source_provenance(self) -> None:
        for required in (
                "CPU governors:", "lscpu", "java -version", "uname -a", "free -h",
                "git diff --binary HEAD", "Core base commit:", "Source identity:",
                "Measured source patch SHA-256:", "JMH executable JAR SHA-256:",
                "write-classpath-content-manifest.sh", "writeJmhRuntimeClasspath",
                "speed.csv", "quality.csv"):
            with self.subTest(required=required):
                self.assertIn(required, self.runner)

    def test_campaign_is_published_only_after_success(self) -> None:
        self.assertIn("refusing to overwrite", self.runner)
        self.assertIn("mktemp -d", self.runner)
        self.assertIn('mv -T -- "${report_dir}" "${final_report_dir}"', self.runner)

    def test_published_speed_snapshot_is_the_exact_paired_campaign(self) -> None:
        with PUBLISHED_SPEED.open(encoding="utf-8", newline="") as source:
            rows = list(csv.DictReader(source))
        expected = {
            f"org.egothor.stemmer.benchmark.MultiLanguageStemmerComparisonBenchmark.{method}"
            for language in CASES
            for method in (
                f"{language}Radixor",
                {
                    "arabic": "arabicLuceneArabicStemFilter",
                    "bulgarian": "bulgarianLuceneBulgarianStemFilter",
                    "bengali": "bengaliLuceneBengaliStemFilter",
                    "greek": "greekLuceneGreekStemFilter",
                    "indonesian": "indonesianLuceneIndonesianStemFilter",
                    "latvian": "latvianLuceneLatvianStemFilter",
                }[language],
            )
        }
        self.assertEqual(expected, {row["Benchmark"] for row in rows})
        self.assertTrue(all(row["Mode"] == "avgt" and row["Threads"] == "1"
                            and row["Samples"] == "15" and row["Unit"] == "ns/op"
                            for row in rows))
        checksum_path = PUBLISHED_SPEED.with_suffix(".sha256")
        expected_checksum, expected_name = checksum_path.read_text(encoding="utf-8").split()
        self.assertEqual(PUBLISHED_SPEED.name, expected_name)
        self.assertEqual(expected_checksum, hashlib.sha256(PUBLISHED_SPEED.read_bytes()).hexdigest())

    def test_published_quality_snapshot_retains_all_exact_root_counters(self) -> None:
        with PUBLISHED_QUALITY.open(encoding="utf-8", newline="") as source:
            rows = list(csv.DictReader(source))
        self.assertEqual(set(CASES.values()), {row["Param: candidateName"] for row in rows})
        self.assertEqual(7 * len(CASES), len(rows))
        for candidate in CASES.values():
            candidate_rows = [
                row for row in rows if row["Param: candidateName"] == candidate
            ]
            self.assertEqual(7, len(candidate_rows), candidate)
            counter_names = {
                row["Benchmark"].partition(":")[2]
                for row in candidate_rows
                if ":" in row["Benchmark"]
            }
            self.assertEqual(
                {
                    "changedCorrectMatches",
                    "changedEvaluatedTokens",
                    "correctMatches",
                    "evaluatedTokens",
                    "rootEvaluatedTokens",
                    "rootPreservedMatches",
                },
                counter_names,
                candidate,
            )
        checksum_path = PUBLISHED_QUALITY.with_suffix(".sha256")
        expected_checksum, expected_name = checksum_path.read_text(encoding="utf-8").split()
        self.assertEqual(PUBLISHED_QUALITY.name, expected_name)
        self.assertEqual(
            expected_checksum,
            hashlib.sha256(PUBLISHED_QUALITY.read_bytes()).hexdigest(),
        )

    def test_documentation_keeps_the_new_hardware_campaign_separate(self) -> None:
        documentation = ENVIRONMENT_DOC.read_text(encoding="utf-8")
        self.assertIn("AMD Ryzen 5 7600", documentation)
        self.assertIn(PUBLISHED_SPEED.name, documentation)
        self.assertIn(PUBLISHED_QUALITY.name, documentation)
        self.assertIn("Lucene / Radixor", documentation)
        self.assertIn("must not be combined with or ranked against", documentation)

    def test_overview_exposes_new_snowball_and_lucene_results(self) -> None:
        overview = (ROOT / "docs/benchmarks/index.md").read_text(encoding="utf-8")
        for language_page in ("czech.md", "persian.md", "polish.md", "bg-bg.md"):
            self.assertIn(f"languages/{language_page}", overview)
        for expected in (
                "99.2 ns/token | 1.086×",
                "311.9 ns/token | 4.282×",
                "106.3 ns/token | 0.982×",
                "Bulgarian — BulgarianStemFilter",
                PUBLISHED_QUALITY.name,
                PUBLISHED_SPEED.name):
            self.assertIn(expected, overview)
        bulgarian = (ROOT / "docs/benchmarks/languages/bg-bg.md").read_text(
            encoding="utf-8"
        )
        self.assertIn("## Targeted Lucene continuation", bulgarian)
        self.assertIn("4,012 of 45,929", bulgarian)
        self.assertIn("0.962×", bulgarian)


class BenchmarkDocumentationClaimsTest(unittest.TestCase):
    """Prevents stale benchmark counts and singleton rankings from returning."""

    def test_summary_distinguishes_direct_and_unopposed_quality_results(self) -> None:
        summary = (ROOT / "docs/benchmarking.md").read_text(encoding="utf-8")
        self.assertIn("66 directly\n  compared", summary)
        self.assertIn("216 matrices contain only", summary)
        self.assertIn("18 of the 30 languages", summary)
        self.assertNotIn("all 40 published deterministic", summary)
        self.assertNotIn("9 of the 19 languages", summary)

    def test_generated_language_pages_never_rank_a_single_stemmer(self) -> None:
        language_pages = ROOT / "docs/benchmarks/languages"
        for page in language_pages.glob("*.md"):
            with self.subTest(page=page.name):
                self.assertNotIn("among 1 deterministic stemmers", page.read_text(encoding="utf-8"))

    def test_candidate_page_lists_only_actual_unmatched_lucene_languages(self) -> None:
        candidates = (ROOT / "docs/benchmarks/reference/candidates.md").read_text(encoding="utf-8")
        self.assertIn("Lucene Sorani, Galician, Hindi, and Telugu filters", candidates)
        self.assertNotIn("Lucene Arabic, Bulgarian, Bengali, Sorani", candidates)


if __name__ == "__main__":
    unittest.main()
