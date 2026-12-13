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
"""Tests for targeted stemming-quality continuation merging."""

from __future__ import annotations

import importlib.util
import sys
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "merge-stemming-quality-continuation.py"
SPEC = importlib.util.spec_from_file_location("merge_stemming_quality_continuation", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
MODULE = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = MODULE
SPEC.loader.exec_module(MODULE)


def row(stemmer: str, language: str, mode: str) -> dict[str, str]:
    return {
        "Stemmer": stemmer,
        "Language": language,
        "Dictionary mode": mode,
        "Output policy": "PRIMARY_OUTPUT",
    }


def continuation_rows() -> list[dict[str, str]]:
    result = archived_target_rows()
    for language, candidate in MODULE.TARGET_CANDIDATES.items():
        for mode in MODULE.MODES:
            result.append(row(candidate, language, mode))
    return result


def archived_target_rows() -> list[dict[str, str]]:
    result: list[dict[str, str]] = []
    for language in MODULE.TARGET_CANDIDATES:
        for mode in MODULE.MODES:
            result.extend((row(f"{language}_RADIXOR", language, mode),
                           row(f"EXISTING_{language}", language, mode)))
    return result


class StemmingQualityContinuationMergeTest(unittest.TestCase):
    def test_complete_target_blocks_replace_archive_rows(self) -> None:
        archive = [row("AF_ZA_RADIXOR", "AF_ZA", "ALL_WORDS")]
        archive.extend(archived_target_rows())

        merged = MODULE.merge_rows(archive, continuation_rows())

        self.assertIn(archive[0], merged)
        for archived in archived_target_rows():
            self.assertIn(archived, merged)
        self.assertEqual(36, sum(item["Language"] in MODULE.TARGET_CANDIDATES for item in merged))

    def test_incomplete_language_set_is_rejected(self) -> None:
        incomplete = [item for item in continuation_rows() if item["Language"] != "LV_LV"]
        with self.assertRaisesRegex(ValueError, "languages differ"):
            MODULE.validate_continuation(incomplete)

    def test_missing_paired_radixor_mode_is_rejected(self) -> None:
        incomplete = [
            item for item in continuation_rows()
            if not (item["Stemmer"] == "AR_RADIXOR"
                    and item["Dictionary mode"] == "LOWERCASE_GROUPS_ONLY")
        ]
        with self.assertRaisesRegex(ValueError, "paired primary-output"):
            MODULE.validate_continuation(incomplete)

    def test_missing_archived_scenario_is_rejected(self) -> None:
        archive = archived_target_rows()
        continuation = [
            item for item in continuation_rows()
            if not (item["Stemmer"] == "EXISTING_AR"
                    and item["Dictionary mode"] == "ALL_WORDS")
        ]

        with self.assertRaisesRegex(ValueError, "exactly preserve archived target scenarios"):
            MODULE.merge_rows(archive, continuation)

    def test_unexpected_target_scenario_is_rejected(self) -> None:
        archive = archived_target_rows()
        continuation = continuation_rows() + [row("UNEXPECTED", "AR", "ALL_WORDS")]

        with self.assertRaisesRegex(ValueError, "unexpected="):
            MODULE.merge_rows(archive, continuation)

    def test_changed_archived_scenario_value_is_rejected(self) -> None:
        archive = archived_target_rows()
        continuation = continuation_rows()
        archived = next(
            item for item in archive
            if item["Stemmer"] == "EXISTING_AR"
            and item["Dictionary mode"] == "ALL_WORDS"
        )
        continued = next(
            item for item in continuation
            if item["Stemmer"] == "EXISTING_AR"
            and item["Dictionary mode"] == "ALL_WORDS"
        )
        archived["Weighted F1"] = "0.900000"
        continued["Weighted F1"] = "0.899999"

        with self.assertRaisesRegex(ValueError, "changes archived target scenario values"):
            MODULE.merge_rows(archive, continuation)


if __name__ == "__main__":
    unittest.main()
