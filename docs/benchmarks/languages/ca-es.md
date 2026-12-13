# Catalan stemmer benchmarks <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 5 of 5; 130,366 distinct usable word forms" title="Relative dictionary size 5 of 5; 130,366 distinct usable word forms">★★★★★</span>

This page reports dictionary corpus, exact-root agreement, and runtime evidence for the independently available `ca-es-default` Catalan model.

<!-- DICTIONARY-SIZE-RATING:START -->
Dictionary size: <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 5 of 5; 130,366 distinct usable word forms" title="Relative dictionary size 5 of 5; 130,366 distinct usable word forms">★★★★★</span>. The exact count is **130,366 distinct usable word forms** after parser-compatible filtering and exact, case-preserved deduplication. Stars rank dictionary size relative to all benchmarked dictionaries in five nearly equal groups; they do **not** measure linguistic quality or benchmark accuracy.
<!-- DICTIONARY-SIZE-RATING:END -->

The language metadata declares left-to-right writing.

All speed values are environment-specific and were measured on the hardware and JVM listed in the [benchmark overview](../index.md). The command distribution, exact-root accuracy, and speed tables belong to the published 2026-09-11 Radixor/Java `4.4.0` snapshot. Speed benchmark operations process changed tokens. Accuracy uses the complete Radixor dictionary for the language.

<!-- BENCHMARK-EVIDENCE-MAP:START -->
!!! info "How to read this page"
    - **Reference agreement.** See [exact-root agreement](#accuracy) and [pairwise agreement](#stemming-quality) for the named model and candidates.
    - **Held-out transfer.** See [held-out dictionary-family transfer](#dictionary-family-generalization-conclusion) for the within-resource protocol.
    - **Runtime.** Use the [speed table](#speed) with the timing input and campaign above.
    - The [corpus](#dictionary-corpus) and [patch-command distribution](#radixor-patch-command-distribution) describe the model. Stars show dictionary size.
<!-- BENCHMARK-EVIDENCE-MAP:END -->

## Dictionary corpus

| Model ID | Model version | Language | Dictionary rows | Distinct usable forms | Complete quality tokens | Already-root tokens | Changed tokens | Timing workload | JMH timing tokens |
| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | --- | ---: |
| `ca-es-default` | `1.0.0` | `CA_ES` | 15,176 | 130,366 | 135,862 | 15,176 | 120,686 | changed tokens | 120,686 |

## Radixor patch-command distribution

Radixor stores the preferred transformation for each normalized dictionary word form as a compiled patch command. This distribution shows which runtime command class is selected by the trained trie for the complete default-model dictionary. The total number of preferred patch commands analyzed for this language is **135,862**.

| Command class | Meaning | Word forms | Share |
| --- | --- | ---: | ---: |
| `AppendCharacterCommand` | Appends one character to the end of the word form. | 2,305 | 1.697% |
| `BackwardCompoundCommand` | Applies a multi-step backward patch made from skip, delete, insert, and replace operations. | 75,207 | 55.355% |
| `DeleteSuffixCommand` | Deletes one or more trailing characters from the word form. | 39,382 | 28.987% |
| `PreserveCommand` | Returns the word form unchanged because it already matches the preferred root. | 15,648 | 11.518% |
| `ReplaceLastCharacterCommand` | Replaces the final character of the word form. | 3,320 | 2.444% |

## Accuracy

Accuracy uses the complete dictionary and reports exact agreement with the dictionary root for each identified model and candidate.

| Stemmer | All exact | Changed exact | Root preserved | Note |
| --- | ---: | ---: | ---: | --- |
| Radixor | 95.955% | 95.922% | 96.211% | Exact model-ID benchmark; measured in this snapshot. |
| Official Snowball direct (Java) | 1.920% | 1.218% | 7.499% | Official Snowball 3.1.0 generated Java stemmer; measured in this snapshot. |
| Lucene SnowballFilter | 1.920% | 1.218% | 7.499% | Lucene integration of the matching Snowball algorithm; measured in this snapshot. |

## Speed

Speed uses JMH average time, 3 warmup iterations, 5 measurement iterations, 3 independent forks, and 1 thread.

The canonical timing workload uses changed tokens when available; a root-only dictionary uses its complete root-preservation corpus. Smaller populations are repeated deterministically to the timing minimum. Relative factors use the Radixor row as the baseline.

| Stemmer | Benchmark method | Score ms/op | Error ms | ns/token | Relative vs Radixor | Note |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| Radixor | `radixor[ca-es-default]` | 10.362 | 1.522 | 85.9 | 1.000 | Canonical model timing workload; measured in this snapshot. |
| Official Snowball direct (Java) | `snowballDirect[CATALAN]` | 29.996 | 1.501 | 248.5 | 2.895 | Official generated Java stemmer; measured in this snapshot. |
| Lucene SnowballFilter | `luceneSnowballFilter[CATALAN]` | 34.727 | 2.170 | 287.7 | 3.351 | Lucene TokenStream integration; measured in this snapshot. |

## Interpretation notes

- The star tier reflects only relative distinct-form count among all benchmarked dictionaries.
- Values shown above come from the identified canonical benchmark snapshot.
- Runtime and exact-root agreement describe different properties and must be interpreted together.

<!-- DICTIONARY-GENERALIZATION:START -->

## Dictionary-family generalization conclusion

This is the language-specific conclusion from the independent `radixor-generalization-v1` baseline
experiment. It is intentionally separate from the wider edit-cost protocol below; values from
the two frozen snapshots are not substituted for one another.

### Evidence

Model `ca-es-default` version `1.0.0` is evaluated over five
predeclared nested splits. Unseen metrics remove withheld occurrences whose normalized surface
also appeared in training. Parentheses show the observed split minimum–maximum.

| Training rows | Median unseen occurrences | Unseen all exact | Unseen changed exact | Unseen root preserved |
| ---: | ---: | ---: | ---: | ---: |
| 10% | 121,030 | 73.460% (72.114–76.283) | 71.772% (70.147–74.931) | 87.789% (86.869–88.353) |
| 20% | 106,349 | 75.570% (74.288–77.080) | 73.997% (72.516–75.654) | 88.558% (88.098–88.762) |
| 30% | 92,174 | 76.912% (75.581–77.281) | 75.415% (73.827–75.819) | 89.040% (88.848–89.559) |
| 40% | 78,802 | 77.563% (76.767–78.089) | 75.963% (75.151–76.617) | 89.934% (89.512–90.348) |
| 50% | 65,160 | 78.596% (77.366–78.924) | 77.137% (75.791–77.459) | 90.746% (90.203–90.998) |
| 60% | 51,320 | 78.592% (78.180–79.596) | 77.046% (76.614–78.158) | 91.324% (90.954–91.578) |
| 70% | 38,922 | 79.078% (78.033–80.075) | 77.418% (76.351–78.715) | 91.822% (91.232–92.151) |
| 80% | 26,286 | 79.707% (78.367–81.535) | 78.102% (76.515–80.354) | 92.462% (91.957–92.760) |
| 90% | 13,444 | 80.281% (77.943–81.908) | 78.945% (76.244–80.465) | 92.780% (91.913–93.682) |

### Generalization conclusion

- Median exactness on genuinely unseen changed forms moves from **71.772%** at 10% training knowledge to **78.945%** at 90%, a measured **+7.173 percentage-point** change.
- Unseen all-form exactness moves from **73.460%** at 10% training knowledge to **80.281%** at 90%, a measured **+6.821 percentage-point** change.
- Preservation of unseen already-root forms moves from **87.789%** at 10% training knowledge to **92.780%** at 90%, a measured **+4.991 percentage-point** change.
- The evidence establishes within-resource transfer across withheld dictionary families. It
  does not estimate unrelated domains, misspellings, arbitrary compounds, or external corpora.

The complete ten-level table and split ranges remain in the
[complete generalization appendix](../generalization-results.md); raw counters and provenance are in
[active machine-readable snapshot](../data/dictionary-generalization-2026-09-11.csv). The
[frozen methodology](../reference/generalization-methodology.md) defines family-level
splitting, unseen-surface leakage control, aggregation, and the limits of the claim.

<!-- DICTIONARY-GENERALIZATION:END -->

<!-- EDIT-COST-GENERALIZATION:START -->
<!-- Reserved for deterministic edit-cost publication. -->
<!-- EDIT-COST-GENERALIZATION:END -->

<!-- STEMMING-QUALITY:START -->

## Stemming quality

Runtime performance and linguistic grouping quality are independent dimensions. This section evaluates language `CA_ES` using the complete validated stemming-quality result matrix and the canonical [linguistic-quality methodology](../reference/linguistic-quality.md), including its overlapping-group relation, dictionary modes, output policies, metrics, and ranking rules.

Radixor's model was trained from the same lexical resource that defines this benchmark's dictionary-reference relation. The result therefore measures same-resource agreement, not independent external linguistic validity. Third-party adapters receive the same evaluated forms but were not trained by this benchmark.

The tables retain both canonical dictionary-processing modes and every applicable output policy without redefining them on each language page. [Download the complete machine-readable result snapshot](../data/stemming-quality-2026-09-13.csv).

### Evaluation scope and key findings

The default model is `ca-es-default`, loaded from classpath resource `org/egothor/stemmer/models/ca-es-default/stemmer.gz`. The following findings compare only deterministic `PRIMARY_OUTPUT` rows over identical included groups; candidate policies are reported separately as capability analyses.

- **ALL_WORDS:** `Radixor` ranks first by balanced accuracy at **0.987704** among 3 deterministic stemmers. The runner-up is `SNOWBALL CATALAN DIRECT` at 0.910919, a difference of 0.076785. This rank does not imply leadership in throughput or every secondary metric.
- **LOWERCASE_GROUPS_ONLY:** `Radixor` ranks first by balanced accuracy at **0.987704** among 3 deterministic stemmers. The runner-up is `SNOWBALL CATALAN DIRECT` at 0.910919, a difference of 0.076785. This rank does not imply leadership in throughput or every secondary metric.
### `ALL_WORDS`

This mode contains **5 result rows**, **3 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.987704|0.000000%|2.459155%|
|2|SNOWBALL CATALAN DIRECT|0.910919|0.003577%|17.812531%|
|3|SNOWBALL CATALAN LUCENE FILTER|0.910919|0.003577%|17.812531%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.975408|1.000000|0.987704|0.999994|0.000006|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|0.855137|0.821875|0.999964|0.910919|0.999918|0.000082|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|0.855137|0.821875|0.999964|0.910919|0.999918|0.000082|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.994983|0.987551|0.980230|0.975408|0.987628|0.987625|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|0.848271|0.838176|0.828319|0.721431|0.838341|0.838300|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|0.848271|0.838176|0.828319|0.721431|0.838341|0.838300|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|2128985|0|53675|8495399135|0 / 8495399135|53675 / 2182660|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|1793873|303888|388787|8495095247|303888 / 8495399135|388787 / 2182660|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|1793873|303888|388787|8495095247|303888 / 8495399135|388787 / 2182660|

</details>

#### `ANY_CANDIDATE` oracle bounds

These results are measured, not missing. `ANY_CANDIDATE` answers two separate optimistic questions for each pair: a gold-related pair avoids under-stemming when the candidate sets intersect, while a gold-negative pair avoids over-stemming when some non-colliding candidate selection exists. The oracle may choose a different candidate for the same word in different pairs. Consequently, these decisions do not form one globally realizable predicted relation or one TP/FP/FN/TN confusion matrix. Balanced accuracy, F-scores, Jaccard, Fowlkes–Mallows, and MCC are therefore mathematically **not applicable**, rather than unknown.

<div class="quality-summary quality-summary--oracle" markdown="1">

| Stemmer | Optimistic over-stemming (OI) | Optimistic under-stemming (UI) |
|---|---:|---:|
|Radixor|0.000000%|0.000000%|

</div>

<details class="quality-details" markdown="1"><summary>Oracle-bound pair counts</summary>

| Stemmer | Unavoidable over errors / gold-negative pairs | Unrepairable under errors / gold-related pairs |
|---|---:|---:|
|Radixor|0 / 8495399135|0 / 2182660|

</details>

<span id="all_candidates-ranking"></span>

#### `ALL_CANDIDATES` result (no same-language comparator)

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|n/a|Radixor|1.000000|0.000000%|0.000000%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|1.000000|1.000000|1.000000|1.000000|1.000000|0.000000|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|1.000000|1.000000|1.000000|1.000000|1.000000|1.000000|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|2182660|0|0|8495399135|0 / 8495399135|0 / 2182660|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|53675|0|0|5130|3.935075%|4|135862|

### `LOWERCASE_GROUPS_ONLY`

This mode contains **5 result rows**, **3 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.987704|0.000000%|2.459155%|
|2|SNOWBALL CATALAN DIRECT|0.910919|0.003577%|17.812531%|
|3|SNOWBALL CATALAN LUCENE FILTER|0.910919|0.003577%|17.812531%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.975408|1.000000|0.987704|0.999994|0.000006|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|0.855137|0.821875|0.999964|0.910919|0.999918|0.000082|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|0.855137|0.821875|0.999964|0.910919|0.999918|0.000082|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.994983|0.987551|0.980230|0.975408|0.987628|0.987625|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|0.848271|0.838176|0.828319|0.721431|0.838341|0.838300|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|0.848271|0.838176|0.828319|0.721431|0.838341|0.838300|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|2128985|0|53675|8495399135|0 / 8495399135|53675 / 2182660|
|2|SNOWBALL CATALAN DIRECT|PRIMARY_OUTPUT|1793873|303888|388787|8495095247|303888 / 8495399135|388787 / 2182660|
|3|SNOWBALL CATALAN LUCENE FILTER|PRIMARY_OUTPUT|1793873|303888|388787|8495095247|303888 / 8495399135|388787 / 2182660|

</details>

#### `ANY_CANDIDATE` oracle bounds

These results are measured, not missing. `ANY_CANDIDATE` answers two separate optimistic questions for each pair: a gold-related pair avoids under-stemming when the candidate sets intersect, while a gold-negative pair avoids over-stemming when some non-colliding candidate selection exists. The oracle may choose a different candidate for the same word in different pairs. Consequently, these decisions do not form one globally realizable predicted relation or one TP/FP/FN/TN confusion matrix. Balanced accuracy, F-scores, Jaccard, Fowlkes–Mallows, and MCC are therefore mathematically **not applicable**, rather than unknown.

<div class="quality-summary quality-summary--oracle" markdown="1">

| Stemmer | Optimistic over-stemming (OI) | Optimistic under-stemming (UI) |
|---|---:|---:|
|Radixor|0.000000%|0.000000%|

</div>

<details class="quality-details" markdown="1"><summary>Oracle-bound pair counts</summary>

| Stemmer | Unavoidable over errors / gold-negative pairs | Unrepairable under errors / gold-related pairs |
|---|---:|---:|
|Radixor|0 / 8495399135|0 / 2182660|

</details>

<span id="all_candidates-ranking_1"></span>

#### `ALL_CANDIDATES` result (no same-language comparator)

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|n/a|Radixor|1.000000|0.000000%|0.000000%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|1.000000|1.000000|1.000000|1.000000|1.000000|0.000000|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|1.000000|1.000000|1.000000|1.000000|1.000000|1.000000|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|n/a|Radixor|ALL_CANDIDATES|2182660|0|0|8495399135|0 / 8495399135|0 / 2182660|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|53675|0|0|5130|3.935075%|4|135862|

<span id="output-policies-and-metric-definitions"></span>

### Method and interpretation boundaries

The [linguistic-quality methodology](../reference/linguistic-quality.md) defines the overlapping gold relation, both dictionary-processing modes, all three output policies, confusion counts, formulas, undefined denominators, aggregation, ranking, and inapplicable partition metrics. The [candidate-policy reference](../reference/candidates.md) explains why `ANY_CANDIDATE` is an oracle-assisted capability bound rather than deterministic runtime behavior.

This page preserves the language-specific raw counts, metrics, candidate distributions, comparison availability, and caveats. The machine-readable CSV remains authoritative for every field.

### Provenance

- Authoritative source: `docs/benchmarks/data/stemming-quality-2026-09-13.csv`
- Source SHA-256: `d41e00160cda44758e806c37d210f2d9b90b1ebad22eebe5ece89a40f4ed9ab0`
- Evaluation command: `./gradlew stemmingQuality --no-daemon`
- Dictionary language: `CA_ES`
- Processing modes: `ALL_WORDS`, `LOWERCASE_GROUPS_ONLY`
- Stemmer versions and transitive artifacts: resolved by the repository's JMH Gradle configuration and `gradle.lockfile`
- Model ID, version, and SHA-256: recorded in every CSV row
- Run date, core source state, JDK, operating system, and hardware: recorded on the [benchmark environment page](../reference/environment.md)

<!-- STEMMING-QUALITY:END -->
