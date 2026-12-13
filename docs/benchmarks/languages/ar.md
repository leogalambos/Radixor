# Arabic stemmer benchmarks <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 5 of 5; 452,974 distinct usable word forms" title="Relative dictionary size 5 of 5; 452,974 distinct usable word forms">★★★★★</span>

This page reports dictionary corpus, exact-root agreement, and runtime evidence for the independently available `ar-default` Arabic model.

<!-- DICTIONARY-SIZE-RATING:START -->
Dictionary size: <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 5 of 5; 452,974 distinct usable word forms" title="Relative dictionary size 5 of 5; 452,974 distinct usable word forms">★★★★★</span>. The exact count is **452,974 distinct usable word forms** after parser-compatible filtering and exact, case-preserved deduplication. Stars rank dictionary size relative to all benchmarked dictionaries in five nearly equal groups; they do **not** measure linguistic quality or benchmark accuracy.
<!-- DICTIONARY-SIZE-RATING:END -->

The language metadata declares right-to-left writing.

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
| `ar-default` | `1.0.1` | `AR` | 12,815 | 452,974 | 460,343 | 12,815 | 447,528 | changed tokens | 447,528 |

## Radixor patch-command distribution

Radixor stores the preferred transformation for each normalized dictionary word form as a compiled patch command. This distribution shows which runtime command class is selected by the trained trie for the complete default-model dictionary. The total number of preferred patch commands analyzed for this language is **460,343**.

| Command class | Meaning | Word forms | Share |
| --- | --- | ---: | ---: |
| `AppendCharacterCommand` | Appends one character to the end of the word form. | 38 | 0.008% |
| `BackwardCompoundCommand` | Applies a multi-step backward patch made from skip, delete, insert, and replace operations. | 305,744 | 66.417% |
| `DeleteSuffixCommand` | Deletes one or more trailing characters from the word form. | 141,283 | 30.691% |
| `PreserveCommand` | Returns the word form unchanged because it already matches the preferred root. | 12,942 | 2.811% |
| `ReplaceLastCharacterCommand` | Replaces the final character of the word form. | 336 | 0.073% |

## Accuracy

Accuracy uses the complete dictionary and reports exact agreement with the dictionary root for each identified model and candidate.

| Stemmer | All exact | Changed exact | Root preserved | Note |
| --- | ---: | ---: | ---: | --- |
| Radixor | 98.399% | 98.380% | 99.087% | Exact model-ID benchmark; measured in this snapshot. |
| Official Snowball direct (Java) | 0.356% | 0.327% | 1.366% | Official Snowball 3.1.0 generated Java stemmer; measured in this snapshot. |
| Lucene SnowballFilter | 0.356% | 0.327% | 1.366% | Lucene integration of the matching Snowball algorithm; measured in this snapshot. |

## Speed

Speed uses JMH average time, 3 warmup iterations, 5 measurement iterations, 3 independent forks, and 1 thread.

The canonical timing workload uses changed tokens when available; a root-only dictionary uses its complete root-preservation corpus. Smaller populations are repeated deterministically to the timing minimum. Relative factors use the Radixor row as the baseline.

| Stemmer | Benchmark method | Score ms/op | Error ms | ns/token | Relative vs Radixor | Note |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| Radixor | `radixor[ar-default]` | 71.502 | 15.143 | 159.8 | 1.000 | Canonical model timing workload; measured in this snapshot. |
| Official Snowball direct (Java) | `snowballDirect[ARABIC]` | 198.759 | 8.366 | 444.1 | 2.780 | Official generated Java stemmer; measured in this snapshot. |
| Lucene SnowballFilter | `luceneSnowballFilter[ARABIC]` | 238.511 | 8.563 | 533.0 | 3.336 | Lucene TokenStream integration; measured in this snapshot. |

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

Model `ar-default` version `1.0.1` is evaluated over five
predeclared nested splits. Unseen metrics remove withheld occurrences whose normalized surface
also appeared in training. Parentheses show the observed split minimum–maximum.

| Training rows | Median unseen occurrences | Unseen all exact | Unseen changed exact | Unseen root preserved |
| ---: | ---: | ---: | ---: | ---: |
| 10% | 412,269 | 11.991% (11.707–12.516) | 9.492% (9.200–10.055) | 98.800% (98.339–99.113) |
| 20% | 364,452 | 12.828% (12.761–12.975) | 10.371% (10.296–10.509) | 98.618% (98.431–98.763) |
| 30% | 318,095 | 13.313% (13.200–13.416) | 10.851% (10.738–10.967) | 98.538% (98.324–98.605) |
| 40% | 272,168 | 13.736% (13.635–13.847) | 11.282% (11.201–11.417) | 98.499% (98.223–98.516) |
| 50% | 225,546 | 14.114% (13.896–14.429) | 11.685% (11.460–12.000) | 98.274% (98.022–98.483) |
| 60% | 179,895 | 14.457% (14.354–14.575) | 12.045% (11.929–12.162) | 98.456% (97.892–98.610) |
| 70% | 134,443 | 14.652% (14.379–14.913) | 12.232% (11.959–12.480) | 98.596% (98.002–98.618) |
| 80% | 89,671 | 14.884% (14.592–15.182) | 12.439% (12.177–12.775) | 98.439% (98.031–98.806) |
| 90% | 44,486 | 14.855% (14.616–15.068) | 12.470% (12.255–12.672) | 98.164% (97.828–99.127) |

### Generalization conclusion

- Median exactness on genuinely unseen changed forms moves from **9.492%** at 10% training knowledge to **12.470%** at 90%, a measured **+2.978 percentage-point** change.
- Unseen all-form exactness moves from **11.991%** at 10% training knowledge to **14.855%** at 90%, a measured **+2.864 percentage-point** change.
- Preservation of unseen already-root forms moves from **98.800%** at 10% training knowledge to **98.164%** at 90%, a measured **-0.636 percentage-point** change.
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

Runtime performance and linguistic grouping quality are independent dimensions. This section evaluates language `AR` using the complete validated stemming-quality result matrix and the canonical [linguistic-quality methodology](../reference/linguistic-quality.md), including its overlapping-group relation, dictionary modes, output policies, metrics, and ranking rules.

Radixor's model was trained from the same lexical resource that defines this benchmark's dictionary-reference relation. The result therefore measures same-resource agreement, not independent external linguistic validity. Third-party adapters receive the same evaluated forms but were not trained by this benchmark.

The tables retain both canonical dictionary-processing modes and every applicable output policy without redefining them on each language page. [Download the complete machine-readable result snapshot](../data/stemming-quality-2026-09-13.csv).

### Evaluation scope and key findings

The default model is `ar-default`, loaded from classpath resource `org/egothor/stemmer/models/ar-default/stemmer.gz`. The following findings compare only deterministic `PRIMARY_OUTPUT` rows over identical included groups; candidate policies are reported separately as capability analyses.

- **ALL_WORDS:** `Radixor` ranks first by balanced accuracy at **0.987101** among 4 deterministic stemmers. The runner-up is `SNOWBALL ARABIC DIRECT` at 0.671832, a difference of 0.315269. This rank does not imply leadership in throughput or every secondary metric.
- **LOWERCASE_GROUPS_ONLY:** `Radixor` ranks first by balanced accuracy at **0.987101** among 4 deterministic stemmers. The runner-up is `SNOWBALL ARABIC DIRECT` at 0.671832, a difference of 0.315269. This rank does not imply leadership in throughput or every secondary metric.
### `ALL_WORDS`

This mode contains **6 result rows**, **4 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.987101|0.000000%|2.579855%|
|2|SNOWBALL ARABIC DIRECT|0.671832|0.002007%|65.631589%|
|3|SNOWBALL ARABIC LUCENE FILTER|0.671832|0.002007%|65.631589%|
|4|ARABIC LUCENE ARABIC STEM FILTER|0.671647|0.001719%|65.668828%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.974201|1.000000|0.987101|0.999997|0.000003|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|0.636428|0.343684|0.999980|0.671832|0.999913|0.000087|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|0.636428|0.343684|0.999980|0.671832|0.999913|0.000087|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|0.671262|0.343312|0.999983|0.671647|0.999916|0.000084|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.994732|0.986932|0.979254|0.974201|0.987016|0.987015|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|0.543790|0.446337|0.378505|0.287281|0.467686|0.467648|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|0.543790|0.446337|0.378505|0.287281|0.467686|0.467648|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|0.563588|0.454284|0.380490|0.293898|0.480054|0.480018|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|10218210|0|270596|102582007045|0 / 102582007045|270596 / 10488806|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|3604836|2059331|6883970|102579947714|2059331 / 102582007045|6883970 / 10488806|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|3604836|2059331|6883970|102579947714|2059331 / 102582007045|6883970 / 10488806|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|3600930|1763488|6887876|102580243557|1763488 / 102582007045|6887876 / 10488806|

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
|Radixor|0 / 102582007045|0 / 10488806|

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
|n/a|Radixor|ALL_CANDIDATES|10488806|0|0|102582007045|0 / 102582007045|0 / 10488806|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|270596|0|0|7355|1.623714%|3|460343|

### `LOWERCASE_GROUPS_ONLY`

This mode contains **6 result rows**, **4 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.987101|0.000000%|2.579855%|
|2|SNOWBALL ARABIC DIRECT|0.671832|0.002007%|65.631589%|
|3|SNOWBALL ARABIC LUCENE FILTER|0.671832|0.002007%|65.631589%|
|4|ARABIC LUCENE ARABIC STEM FILTER|0.671647|0.001719%|65.668828%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.974201|1.000000|0.987101|0.999997|0.000003|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|0.636428|0.343684|0.999980|0.671832|0.999913|0.000087|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|0.636428|0.343684|0.999980|0.671832|0.999913|0.000087|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|0.671262|0.343312|0.999983|0.671647|0.999916|0.000084|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.994732|0.986932|0.979254|0.974201|0.987016|0.987015|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|0.543790|0.446337|0.378505|0.287281|0.467686|0.467648|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|0.543790|0.446337|0.378505|0.287281|0.467686|0.467648|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|0.563588|0.454284|0.380490|0.293898|0.480054|0.480018|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|10218210|0|270596|102582007045|0 / 102582007045|270596 / 10488806|
|2|SNOWBALL ARABIC DIRECT|PRIMARY_OUTPUT|3604836|2059331|6883970|102579947714|2059331 / 102582007045|6883970 / 10488806|
|3|SNOWBALL ARABIC LUCENE FILTER|PRIMARY_OUTPUT|3604836|2059331|6883970|102579947714|2059331 / 102582007045|6883970 / 10488806|
|4|ARABIC LUCENE ARABIC STEM FILTER|PRIMARY_OUTPUT|3600930|1763488|6887876|102580243557|1763488 / 102582007045|6887876 / 10488806|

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
|Radixor|0 / 102582007045|0 / 10488806|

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
|n/a|Radixor|ALL_CANDIDATES|10488806|0|0|102582007045|0 / 102582007045|0 / 10488806|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|270596|0|0|7355|1.623714%|3|460343|

<span id="output-policies-and-metric-definitions"></span>

### Method and interpretation boundaries

The [linguistic-quality methodology](../reference/linguistic-quality.md) defines the overlapping gold relation, both dictionary-processing modes, all three output policies, confusion counts, formulas, undefined denominators, aggregation, ranking, and inapplicable partition metrics. The [candidate-policy reference](../reference/candidates.md) explains why `ANY_CANDIDATE` is an oracle-assisted capability bound rather than deterministic runtime behavior.

This page preserves the language-specific raw counts, metrics, candidate distributions, comparison availability, and caveats. The machine-readable CSV remains authoritative for every field.

### Provenance

- Authoritative source: `docs/benchmarks/data/stemming-quality-2026-09-13.csv`
- Source SHA-256: `d41e00160cda44758e806c37d210f2d9b90b1ebad22eebe5ece89a40f4ed9ab0`
- Evaluation command: `./gradlew stemmingQuality --no-daemon`
- Dictionary language: `AR`
- Processing modes: `ALL_WORDS`, `LOWERCASE_GROUPS_ONLY`
- Stemmer versions and transitive artifacts: resolved by the repository's JMH Gradle configuration and `gradle.lockfile`
- Model ID, version, and SHA-256: recorded in every CSV row
- Run date, core source state, JDK, operating system, and hardware: recorded on the [benchmark environment page](../reference/environment.md)

<!-- STEMMING-QUALITY:END -->
