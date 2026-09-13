#!/usr/bin/env python3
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
"""Replace complete language blocks in a stemming-quality snapshot."""

from __future__ import annotations

import argparse
import csv
from pathlib import Path


TARGET_CANDIDATES = {
    "AR": "ARABIC_LUCENE_ARABIC_STEM_FILTER",
    "BG_BG": "BULGARIAN_LUCENE_BULGARIAN_STEM_FILTER",
    "BN_BD": "BENGALI_LUCENE_BENGALI_STEM_FILTER",
    "EL_GR": "GREEK_LUCENE_GREEK_STEM_FILTER",
    "ID_ID": "INDONESIAN_LUCENE_INDONESIAN_STEM_FILTER",
    "LV_LV": "LATVIAN_LUCENE_LATVIAN_STEM_FILTER",
}
MODES = {"ALL_WORDS", "LOWERCASE_GROUPS_ONLY"}
KEY_FIELDS = ("Stemmer", "Language", "Dictionary mode", "Output policy")


def read_rows(path: Path) -> tuple[list[str], list[dict[str, str]]]:
    """Read one strict CSV and reject duplicate scenario identities."""

    with path.open(encoding="utf-8", newline="") as source:
        reader = csv.DictReader(source)
        if reader.fieldnames is None or any(field not in reader.fieldnames for field in KEY_FIELDS):
            raise ValueError(f"Stemming-quality CSV has an incompatible schema: {path}")
        rows = list(reader)
        fieldnames = list(reader.fieldnames)
    keys = [tuple(row[field] for field in KEY_FIELDS) for row in rows]
    if len(keys) != len(set(keys)):
        raise ValueError(f"Stemming-quality CSV contains duplicate scenarios: {path}")
    return fieldnames, rows


def validate_continuation(rows: list[dict[str, str]]) -> None:
    """Require the exact six-language continuation and its paired candidates."""

    languages = {row["Language"] for row in rows}
    if languages != set(TARGET_CANDIDATES):
        raise ValueError(f"Continuation languages differ from the targeted set: {sorted(languages)}")
    for language, candidate in TARGET_CANDIDATES.items():
        language_rows = [row for row in rows if row["Language"] == language]
        modes = {row["Dictionary mode"] for row in language_rows}
        if modes != MODES:
            raise ValueError(f"Continuation modes are incomplete for {language}: {sorted(modes)}")
        for stemmer in (candidate, f"{language}_RADIXOR"):
            stemmer_modes = {
                row["Dictionary mode"] for row in language_rows
                if row["Stemmer"] == stemmer and row["Output policy"] == "PRIMARY_OUTPUT"
            }
            if stemmer_modes != MODES:
                raise ValueError(f"Missing paired primary-output rows for {stemmer}")


def scenario_keys(rows: list[dict[str, str]]) -> set[tuple[str, ...]]:
    """Return the complete primary key set for a list of report rows."""

    return {tuple(row[field] for field in KEY_FIELDS) for row in rows}


def merge_rows(
        archive: list[dict[str, str]], continuation: list[dict[str, str]]) -> list[dict[str, str]]:
    """Replace every target-language archive row with continuation rows."""

    validate_continuation(continuation)
    archive_languages = {row["Language"] for row in archive}
    missing = set(TARGET_CANDIDATES) - archive_languages
    if missing:
        raise ValueError(f"Archive is missing targeted languages: {sorted(missing)}")

    archived_target_rows = [row for row in archive if row["Language"] in TARGET_CANDIDATES]
    archived_target_keys = scenario_keys(archived_target_rows)
    addition_keys = {
        (candidate, language, mode, "PRIMARY_OUTPUT")
        for language, candidate in TARGET_CANDIDATES.items()
        for mode in MODES
    }
    overlap = archived_target_keys & addition_keys
    if overlap:
        raise ValueError(f"Archive already contains continuation additions: {sorted(overlap)}")
    expected_keys = archived_target_keys | addition_keys
    actual_keys = scenario_keys(continuation)
    if actual_keys != expected_keys:
        missing_keys = sorted(expected_keys - actual_keys)
        unexpected_keys = sorted(actual_keys - expected_keys)
        raise ValueError(
            "Continuation does not exactly preserve archived target scenarios and add the "
            f"12 requested comparisons; missing={missing_keys}, unexpected={unexpected_keys}"
        )

    archived_by_key = {
        tuple(row[field] for field in KEY_FIELDS): row for row in archived_target_rows
    }
    continuation_by_key = {
        tuple(row[field] for field in KEY_FIELDS): row for row in continuation
    }
    changed_keys = sorted(
        key for key, archived_row in archived_by_key.items()
        if continuation_by_key[key] != archived_row
    )
    if changed_keys:
        raise ValueError(
            "Continuation changes archived target scenario values; "
            f"changed={changed_keys}"
        )

    retained = [row for row in archive if row["Language"] not in TARGET_CANDIDATES]
    result = retained + continuation
    keys = [tuple(row[field] for field in KEY_FIELDS) for row in result]
    if len(keys) != len(set(keys)):
        raise ValueError("Merged stemming-quality snapshot contains duplicate scenarios")
    return result


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--archive", type=Path, required=True)
    parser.add_argument("--continuation", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    arguments = parser.parse_args()
    archive_fields, archive_rows = read_rows(arguments.archive)
    continuation_fields, continuation_rows = read_rows(arguments.continuation)
    if archive_fields != continuation_fields:
        raise ValueError("Archive and continuation CSV schemas differ")
    merged = merge_rows(archive_rows, continuation_rows)
    arguments.output.parent.mkdir(parents=True, exist_ok=True)
    with arguments.output.open("w", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=archive_fields, lineterminator="\n")
        writer.writeheader()
        writer.writerows(merged)
    print(f"Merged {len(continuation_rows)} continuation rows into {len(merged)} total rows.")


if __name__ == "__main__":
    main()
