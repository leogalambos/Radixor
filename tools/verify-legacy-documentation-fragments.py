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
"""Verify that frozen public documentation fragments resolve in rendered HTML."""

from __future__ import annotations

import argparse
from collections import Counter
from html.parser import HTMLParser
from pathlib import Path, PurePosixPath


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_INVENTORY = ROOT / "tools/documentation-legacy-fragments.tsv"
DEFAULT_SITE = ROOT / "build/mkdocs-site"


class FragmentParser(HTMLParser):
    """Collect rendered HTML element identifiers."""

    def __init__(self) -> None:
        super().__init__()
        self.identifiers: Counter[str] = Counter()

    def handle_starttag(
        self, tag: str, attrs: list[tuple[str, str | None]]
    ) -> None:
        del tag
        for name, value in attrs:
            if name == "id" and value:
                self.identifiers[value] += 1


def parse_inventory(path: Path) -> dict[str, tuple[str, ...]]:
    """Read and validate the frozen public-path-to-fragment inventory."""
    entries: dict[str, tuple[str, ...]] = {}
    for line_number, line in enumerate(
        path.read_text(encoding="utf-8").splitlines(), start=1
    ):
        if not line or line.startswith("#"):
            continue
        columns = line.split("\t")
        if len(columns) != 3:
            raise ValueError(f"{path}:{line_number}: expected three TSV columns")
        public_path, source_path, joined_fragments = columns
        for label, value in (("public path", public_path), ("source path", source_path)):
            candidate = PurePosixPath(value)
            if candidate.is_absolute() or ".." in candidate.parts:
                raise ValueError(f"{path}:{line_number}: unsafe {label}: {value}")
        if public_path in entries:
            raise ValueError(f"{path}:{line_number}: duplicate public path: {public_path}")
        fragments = tuple(joined_fragments.split(","))
        if not fragments or any(not fragment for fragment in fragments):
            raise ValueError(f"{path}:{line_number}: empty fragment identifier")
        if len(set(fragments)) != len(fragments):
            raise ValueError(f"{path}:{line_number}: duplicate fragment identifier")
        entries[public_path] = fragments
    return entries


def verify(site: Path, inventory: Path) -> int:
    """Return the number of verified public fragment targets or raise."""
    entries = parse_inventory(inventory)
    failures: list[str] = []
    verified = 0
    for public_path, fragments in entries.items():
        html_path = site / PurePosixPath(public_path)
        if not html_path.is_file():
            failures.append(f"missing rendered page: {public_path}")
            continue
        parser = FragmentParser()
        parser.feed(html_path.read_text(encoding="utf-8"))
        for fragment in fragments:
            count = parser.identifiers[fragment]
            if count == 0:
                failures.append(f"missing target: {public_path}#{fragment}")
            elif count > 1:
                failures.append(
                    f"duplicate target ({count} occurrences): {public_path}#{fragment}"
                )
            else:
                verified += 1
    if failures:
        raise ValueError("Legacy documentation fragment verification failed:\n" + "\n".join(failures))
    return verified


def main() -> int:
    """Run the command-line verifier."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--site", type=Path, default=DEFAULT_SITE)
    parser.add_argument("--inventory", type=Path, default=DEFAULT_INVENTORY)
    arguments = parser.parse_args()
    try:
        verified = verify(arguments.site, arguments.inventory)
    except (OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")
    entries = parse_inventory(arguments.inventory)
    print(f"Verified {verified} legacy fragments across {len(entries)} public pages.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
