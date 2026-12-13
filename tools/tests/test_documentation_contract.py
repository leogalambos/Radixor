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
"""Semantic documentation contracts that must survive editorial regeneration."""

from __future__ import annotations

import hashlib
import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs"


class DocumentationContractTest(unittest.TestCase):
    def test_readme_is_portable_github_markdown_with_workable_first_results(
        self,
    ) -> None:
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        self.assertNotRegex(readme, r"(?m)^=== ")
        self.assertNotRegex(readme, r"\]\([^\n]+\)\{[^\n]+\}")
        self.assertNotIn("GitHub Markdown does not render", readme)
        for heading in ("### Java", "### Python", "### Python-C"):
            self.assertEqual(
                1, len(re.findall(rf"(?m)^{re.escape(heading)}$", readme)), heading
            )
        self.assertIn('final String token = "running";', readme)
        self.assertIn("command.apply(token)", readme)
        self.assertIn("System.out.println(stem); // run", readme)
        legacy_fragments = (
            "java-dependencies",
            "table-of-contents",
            "why-radixor",
            "performance",
            "heritage",
            "what-radixor-adds",
            "key-features",
            "getting-started",
            "python",
            "java-programmatic-usage",
            "concepts-and-internals",
            "dictionaries-and-language-resources",
            "quality-and-operations",
            "project-philosophy",
            "historical-note",
            "radixor-4-artifact-architecture",
        )
        for fragment in legacy_fragments:
            self.assertEqual(1, readme.count(f'id="{fragment}"'), fragment)

    def test_current_counts_and_scientific_boundary_are_explicit(self) -> None:
        python_overview = (DOCS / "python/index.md").read_text(encoding="utf-8")
        self.assertRegex(python_overview, r"31 (?:default )?compiled models")

        benchmark_overview = (DOCS / "benchmarking.md").read_text(encoding="utf-8")
        for required in (
            "66 directly",
            "33 unique languages",
            "216 matrices",
            "four matrices",
            "same-resource agreement",
        ):
            self.assertIn(required, benchmark_overview)

        generalization = (DOCS / "benchmarks/generalization.md").read_text(
            encoding="utf-8"
        )
        self.assertIn("143 languages × 10 training levels", generalization)

        edit_cost = (DOCS / "benchmarks/edit-cost-sensitivity.md").read_text(
            encoding="utf-8"
        )
        self.assertIn("frozen historical 20-language standard cohort", edit_cost)
        self.assertIn("complete 31-model standard/default-package campaign", edit_cost)

    def test_language_catalog_uses_canonical_methods_without_future_claims(
        self,
    ) -> None:
        language_catalog = (DOCS / "benchmarks/languages/index.md").read_text(
            encoding="utf-8"
        )
        self.assertNotIn(
            "Equivalent sections for newly registered models remain reserved for later deterministic publication",
            language_catalog,
        )
        self.assertNotIn(
            "Pairwise quality definitions are also reproduced on every language page",
            language_catalog,
        )
        self.assertRegex(
            language_catalog,
            r"(?m)^\| \[Methodology\]\(\.\./reference/methodology\.md\) \| "
            r"Canonical workload design, normalization, speed metrics, and exact-root quality definitions\. \|$",
        )
        self.assertRegex(
            language_catalog,
            r"(?m)^\| \[Linguistic quality\]\(\.\./reference/linguistic-quality\.md\) \| "
            r"Canonical pairwise quality definitions\. Language pages link to these definitions "
            r"and retain their language-specific results and limitations\. \|$",
        )
        methodology_row = next(
            line for line in language_catalog.splitlines() if line.startswith("| [Methodology]")
        )
        self.assertNotIn("pairwise", methodology_row)

    def test_runtime_labels_use_canonical_python_pyo3_form(self) -> None:
        support = (DOCS / "trust-security-and-support.md").read_text(
            encoding="utf-8"
        )
        self.assertNotIn("Python/PyO3", support)
        self.assertGreaterEqual(support.count("Python (PyO3)"), 2)

    def test_landing_chart_keeps_rotated_labels_below_language_icons(self) -> None:
        stylesheet = (DOCS / "assets/stylesheets/landing-v2.css").read_text(
            encoding="utf-8"
        )
        label_rule = re.search(r"\.rx2-bar-label\s*\{(?P<body>[^}]+)\}", stylesheet)
        self.assertIsNotNone(label_rule)
        self.assertIn("top: calc(100% + 40px)", label_rule.group("body"))
        self.assertIn("font-size: .47rem", label_rule.group("body"))
        readability_rules = stylesheet.split(
            "/* Keep explanatory copy readable", maxsplit=1
        )[1]
        self.assertNotIn(".rx2-bar-label", readability_rules)

    def test_current_snapshot_references_follow_the_active_manifest(self) -> None:
        properties = {}
        manifest = DOCS / "benchmarks/data/active-snapshots.properties"
        for line in manifest.read_text(encoding="utf-8").splitlines():
            if line and not line.startswith("#"):
                key, value = line.split("=", maxsplit=1)
                properties[key] = value

        current_method_docs = "\n".join(
            (DOCS / relative).read_text(encoding="utf-8")
            for relative in (
                "benchmarks/index.md",
                "benchmarks/reference/methodology.md",
                "benchmarks/reference/reproducibility.md",
                "benchmarks/reference/quality-results.md",
                "benchmarks/generalization.md",
            )
        )
        for key in ("corpus", "accuracy", "speed", "quality", "generalization"):
            self.assertIn(properties[key], current_method_docs, key)

    def test_targeted_lucene_timing_remains_a_separate_six_language_campaign(
        self,
    ) -> None:
        environment = (DOCS / "benchmarks/reference/environment.md").read_text(
            encoding="utf-8"
        )
        campaign = environment.split(
            "<!-- LUCENE-CONTINUATION-SPEED:START -->", maxsplit=1
        )[1].split("<!-- LUCENE-CONTINUATION-SPEED:END -->", maxsplit=1)[0]
        expected_languages = (
            "Arabic",
            "Bulgarian",
            "Bengali",
            "Greek",
            "Indonesian",
            "Latvian",
        )
        result_rows = [
            line
            for line in campaign.splitlines()
            if re.match(r"^\| [A-Za-z]+ \| [0-9]", line)
        ]
        self.assertEqual(6, len(result_rows))
        for language in expected_languages:
            self.assertEqual(1, campaign.count(f"| {language} |"), language)
        self.assertIn("separate campaign", campaign)
        self.assertIn("must not be combined with or ranked against", campaign)
        self.assertIn("java-lucene-continuation-speed-2026-09-13.csv", campaign)
        self.assertIn("environment.txt", campaign)

        manifest = (
            DOCS / "benchmarks/data/active-snapshots.properties"
        ).read_text(encoding="utf-8")
        self.assertIn("speed=java-stemmer-speed-2026-09-11.csv", manifest)
        self.assertNotIn("java-lucene-continuation", manifest)

    def test_language_catalog_is_complete_without_global_nav_expansion(self) -> None:
        configuration = (ROOT / "mkdocs.yml").read_text(encoding="utf-8")
        self.assertEqual(1, configuration.count("benchmarks/languages/index.md"))
        self.assertIn("benchmarks/languages/*.md", configuration)
        self.assertIn("benchmarks/generalization-results.md", configuration)
        self.assertIn("benchmarks/reference/quality-results.md", configuration)
        self.assertNotRegex(
            configuration,
            r"benchmarks/languages/(?!index\.md)[a-z0-9-]+\.md",
        )

        catalog = (DOCS / "benchmarks/languages/index.md").read_text(
            encoding="utf-8"
        )
        language_pages = sorted((DOCS / "benchmarks/languages").glob("*.md"))
        language_pages.remove(DOCS / "benchmarks/languages/index.md")
        self.assertGreaterEqual(len(language_pages), 143)
        for page in language_pages:
            self.assertIn(f"]({page.name})", catalog, page.name)

        self.assertNotIn("builds.md", configuration.split("not_in_nav:", maxsplit=1)[0])
        self.assertTrue((DOCS / "builds.md").is_file())

    def test_lossless_appendices_keep_every_generated_row(self) -> None:
        quality = (DOCS / "benchmarks/reference/quality-results.md").read_text(
            encoding="utf-8"
        )
        quality_matrix = quality.split(
            "### Per-language result matrix", maxsplit=1
        )[1].split("### Direct placements", maxsplit=1)[0]
        matrix_rows = [
            line
            for line in quality_matrix.splitlines()
            if re.match(r"^\|[^|]+ \(`[^`]+`\)\|", line)
        ]
        self.assertEqual(286, len(matrix_rows))

        generalization = (DOCS / "benchmarks/generalization-results.md").read_text(
            encoding="utf-8"
        )
        curves = generalization.split("## Per-language curves", maxsplit=1)[1]
        curves = curves.split("## Provenance", maxsplit=1)[0]
        aggregate_rows = [
            line
            for line in curves.splitlines()
            if re.match(r"^\| (?:100|90|80|70|60|50|40|30|20|10)% \|", line)
        ]
        self.assertEqual(1_430, len(aggregate_rows))
        self.assertEqual(143, curves.count("| 100% |"))

    def test_frozen_legacy_fragment_inventory_is_complete_and_source_owned(
        self,
    ) -> None:
        inventory = ROOT / "tools/documentation-legacy-fragments.tsv"
        page_count = 0
        fragment_count = 0
        entries = {}
        for line in inventory.read_text(encoding="utf-8").splitlines():
            if not line or line.startswith("#"):
                continue
            public_path, source_path, joined_fragments = line.split("\t")
            fragments = joined_fragments.split(",")
            self.assertNotIn(public_path, entries)
            self.assertEqual(len(fragments), len(set(fragments)), public_path)
            source = DOCS / source_path
            self.assertTrue(source.is_file(), source_path)
            documentation = source.read_text(encoding="utf-8")
            for fragment in fragments:
                self.assertEqual(
                    1,
                    documentation.count(f'id="{fragment}"'),
                    f"{source_path} must explicitly own {public_path}#{fragment}",
                )
            entries[public_path] = fragments
            page_count += 1
            fragment_count += len(fragments)
        self.assertEqual(164, page_count)
        self.assertEqual(519, fragment_count)
        self.assertEqual(
            ["per-language-curves", "provenance"],
            entries["benchmarks/generalization/index.html"],
        )
        self.assertIn(
            "primary_output-ranking_1",
            entries["benchmarks/languages/ady/index.html"],
        )
        self.assertEqual(
            ["speed"], entries["benchmarks/languages/cy-gb/index.html"]
        )

    def test_mermaid_visuals_are_local_pinned_and_accessible(self) -> None:
        expected_diagrams = {
            "benchmarking.md": "Three independent benchmark evidence streams",
            "programmatic-querying-and-ambiguity.md": "FIRST, LAST, and ALL lookup modes",
            "python/customization.md": "FIRST, LAST, and ALL lookup modes",
            "why-radixor-is-different.md": "Radixor model preparation pipeline",
            "architecture.md": "Radixor model preparation pipeline",
            "benchmarks/reference/linguistic-quality.md":
                "Overlapping dictionary groups define the gold pair relation",
            "architecture-and-reduction.md": "Preparation and runtime lanes",
            "data-formats.md": "Version 7 compiled model interoperability",
        }
        markdown_files = sorted(DOCS.rglob("*.md"))
        rendered_fences = {}
        for markdown_file in markdown_files:
            markdown = markdown_file.read_text(encoding="utf-8")
            fences = re.findall(r"(?ms)^```mermaid\n(.*?)^```$", markdown)
            if fences:
                rendered_fences[markdown_file.relative_to(DOCS).as_posix()] = fences

        self.assertEqual(set(expected_diagrams), set(rendered_fences))
        self.assertEqual(8, sum(len(fences) for fences in rendered_fences.values()))
        for relative_path, expected_title in expected_diagrams.items():
            self.assertEqual(1, len(rendered_fences[relative_path]), relative_path)
            diagram = rendered_fences[relative_path][0]
            self.assertEqual(1, diagram.count(f"accTitle: {expected_title}"), relative_path)
            descriptions = re.findall(r"(?m)^\s*accDescr:\s*(\S.*)$", diagram)
            self.assertEqual(1, len(descriptions), relative_path)
            self.assertTrue(descriptions[0].strip(), relative_path)
            self.assertRegex(diagram, r"(?m)^flowchart (?:LR|TB)$", relative_path)
            self.assertIn("-->", diagram, relative_path)

        for relative_path in (
            "why-radixor-is-different.md",
            "architecture.md",
            "data-formats.md",
        ):
            self.assertIn("flowchart TB", rendered_fences[relative_path][0])

        for relative_path in (
            "benchmarking.md",
            "programmatic-querying-and-ambiguity.md",
            "python/customization.md",
        ):
            self.assertIn("flowchart LR", rendered_fences[relative_path][0])

        documentation = "\n".join(
            path.read_text(encoding="utf-8") for path in markdown_files
        )
        configuration = (ROOT / "mkdocs.yml").read_text(encoding="utf-8")
        self.assertNotRegex(documentation + configuration, r"https?://[^\s]*mermaid")
        self.assertNotIn("rx-diagram-scroll", documentation)
        diagram_asset_directory = DOCS / "assets/images/diagrams"
        self.assertFalse(list(diagram_asset_directory.glob("*.svg")))
        self.assertIn("- name: mermaid", configuration)
        self.assertIn("class: mermaid", configuration)
        self.assertIn(
            "format: !!python/name:pymdownx.superfences.fence_code_format",
            configuration,
        )
        self.assertIn(
            "assets/vendor/mermaid/mermaid-11.14.0.min.js", configuration
        )
        self.assertIn("assets/javascripts/mermaid.js", configuration)

        bundle = DOCS / "assets/vendor/mermaid/mermaid-11.14.0.min.js"
        expected_digest = "217b66ef4279c33c141b4afe22effad10a91c02558dc70917be2c0981e78ed87"
        self.assertEqual(
            expected_digest, hashlib.sha256(bundle.read_bytes()).hexdigest()
        )
        provenance = (DOCS / "assets/vendor/mermaid/PROVENANCE.txt").read_text(
            encoding="utf-8"
        )
        self.assertIn("Version: 11.14.0", provenance)
        self.assertIn(f"SHA-256: {expected_digest}", provenance)
        self.assertTrue((DOCS / "assets/vendor/mermaid/LICENSE").is_file())

        initializer = (DOCS / "assets/javascripts/mermaid.js").read_text(
            encoding="utf-8"
        )
        self.assertIn('querySelector: ".mermaid"', initializer)
        self.assertRegex(initializer, r"useMaxWidth:\s*false")
        stylesheet = (
            DOCS / "assets/stylesheets/radixor-docs-safety.css"
        ).read_text(encoding="utf-8")
        self.assertNotIn("rx-diagram-scroll", stylesheet)
        self.assertRegex(
            stylesheet,
            r"\.md-typeset \.mermaid\s*\{[^}]*overflow-x:\s*auto",
        )
        self.assertRegex(
            stylesheet,
            r"\.md-typeset \.mermaid svg\s*\{[^}]*max-width:\s*100%",
        )

        browser_smoke = (
            ROOT / "tools/verify-mermaid-browser.mjs"
        ).read_text(encoding="utf-8")
        self.assertIn("const PAGE_CONTRACTS = {", browser_smoke)
        self.assertIn("const PAGE_PATHS = Object.keys(PAGE_CONTRACTS)", browser_smoke)
        for relative_path in expected_diagrams:
            page_path = relative_path.removesuffix(".md") + "/index.html"
            if page_path.endswith("/index/index.html"):
                page_path = page_path.removesuffix("index.html")
            self.assertIn(f'"{page_path}"', browser_smoke)
        self.assertIn('{ name: "mobile", width: 390, height: 844 }', browser_smoke)
        self.assertIn('svg.querySelectorAll("defs marker")', browser_smoke)
        self.assertIn('path.flowchart-link', browser_smoke)
        self.assertIn("actualLabelSet", browser_smoke)
        self.assertIn("expectedLabelSet", browser_smoke)
        self.assertIn("label contract mismatch", browser_smoke)
        self.assertIn("edge contract mismatch", browser_smoke)
        self.assertIn("arrow contract mismatch", browser_smoke)
        self.assertIn("directed edge contract mismatch", browser_smoke)
        self.assertIn("container.scrollWidth > container.clientWidth", browser_smoke)

    def test_forbidden_rendered_phrases_do_not_return(self) -> None:
        rendered = "\n".join(
            path.read_text(encoding="utf-8") for path in DOCS.rglob("*.md")
        )
        for malformed in (
            "statistically tied",
            "prefers changed tokens are preferred",
            "speed speed",
            "professional interpretation",
            "optional vanity metric",
            "flagship",
            "High-quality",
            "labelled",
        ):
            self.assertNotIn(malformed, rendered)


if __name__ == "__main__":
    unittest.main()
