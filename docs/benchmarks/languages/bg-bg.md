# Bulgarian stemmer benchmarks <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 4 of 5; 45,806 distinct usable word forms" title="Relative dictionary size 4 of 5; 45,806 distinct usable word forms">★★★★☆</span>

This page reports dictionary corpus, exact-root agreement, and runtime evidence for the independently available `bg-bg-default` Bulgarian model.

<!-- DICTIONARY-SIZE-RATING:START -->
Dictionary size: <span class="dictionary-rating" role="img" aria-label="Relative dictionary size 4 of 5; 45,806 distinct usable word forms" title="Relative dictionary size 4 of 5; 45,806 distinct usable word forms">★★★★☆</span>. The exact count is **45,806 distinct usable word forms** after parser-compatible filtering and exact, case-preserved deduplication. Stars rank dictionary size relative to all benchmarked dictionaries in five nearly equal groups; they do **not** measure linguistic quality or benchmark accuracy.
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
| `bg-bg-default` | `1.0.0` | `BG_BG` | 2,413 | 45,806 | 45,929 | 2,413 | 43,516 | changed tokens | 43,516 |

## Radixor patch-command distribution

Radixor stores the preferred transformation for each normalized dictionary word form as a compiled patch command. This distribution shows which runtime command class is selected by the trained trie for the complete default-model dictionary. The total number of preferred patch commands analyzed for this language is **45,929**.

| Command class | Meaning | Word forms | Share |
| --- | --- | ---: | ---: |
| `AppendCharacterCommand` | Appends one character to the end of the word form. | 372 | 0.810% |
| `BackwardCompoundCommand` | Applies a multi-step backward patch made from skip, delete, insert, and replace operations. | 33,359 | 72.632% |
| `DeleteSuffixCommand` | Deletes one or more trailing characters from the word form. | 5,656 | 12.315% |
| `PreserveCommand` | Returns the word form unchanged because it already matches the preferred root. | 2,423 | 5.276% |
| `ReplaceLastCharacterCommand` | Replaces the final character of the word form. | 4,119 | 8.968% |

## Accuracy

Accuracy uses the complete dictionary and reports exact agreement with the dictionary root for each identified model and candidate.

| Stemmer | All exact | Changed exact | Root preserved | Note |
| --- | ---: | ---: | ---: | --- |
| Radixor | 99.732% | 99.733% | 99.710% | Exact model-ID benchmark; measured in this snapshot. |

## Speed

Speed uses JMH average time, 3 warmup iterations, 5 measurement iterations, 3 independent forks, and 1 thread.

The canonical timing workload uses changed tokens when available; a root-only dictionary uses its complete root-preservation corpus. Smaller populations are repeated deterministically to the timing minimum. Relative factors use the Radixor row as the baseline.

| Stemmer | Benchmark method | Score ms/op | Error ms | ns/token | Relative vs Radixor | Note |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| Radixor | `radixor[bg-bg-default]` | 3.791 | 0.894 | 87.1 | 1.000 | Canonical model timing workload; measured in this snapshot. |

## Interpretation notes

- The star tier reflects only relative distinct-form count among all benchmarked dictionaries.
- Values shown above come from the identified canonical benchmark snapshot.
- Runtime and exact-root agreement describe different properties and must be interpreted together.

## Targeted Lucene continuation

The 2026-09-13 bounded continuation added Lucene 10.5.0 `BulgarianStemFilter`; it is not a
Snowball row because official Snowball 3.1.0 has no Bulgarian algorithm. Against the same fixed
dictionary reference, the filter matched **4,012 of 45,929** forms (8.735%), **2,967 of 43,516**
changed forms (6.818%), and preserved **1,045 of 2,413** already-root forms (43.307%). The raw
[exact-root counters](../data/java-lucene-continuation-quality-2026-09-13.csv) retain every
numerator and denominator.

The paired Ryzen 5 7600 timing campaign measured Radixor at **3.040 ± 0.124 ms/op** and
`BulgarianStemFilter` at **2.923 ± 0.098 ms/op**, a Lucene/Radixor point-estimate ratio of
**0.962×**. These 99.9% JMH intervals overlap, so the result does not support a directional speed
conclusion. It must not be combined with the canonical 2026-09-11 Ryzen 5 8600G timing table
above. See the [campaign environment and all six paired results](../reference/environment.md#targeted-lucene-continuation-environment).

<!-- DICTIONARY-GENERALIZATION:START -->

## Dictionary-family generalization conclusion

This is the language-specific conclusion from the independent `radixor-generalization-v1` baseline
experiment. It is intentionally separate from the wider edit-cost protocol below; values from
the two frozen snapshots are not substituted for one another.

### Evidence

Model `bg-bg-default` version `1.0.0` is evaluated over five
predeclared nested splits. Unseen metrics remove withheld occurrences whose normalized surface
also appeared in training. Parentheses show the observed split minimum–maximum.

| Training rows | Median unseen occurrences | Unseen all exact | Unseen changed exact | Unseen root preserved |
| ---: | ---: | ---: | ---: | ---: |
| 10% | 41,101 | 52.580% (50.622–54.376) | 50.586% (48.563–52.412) | 89.590% (87.471–90.355) |
| 20% | 36,589 | 57.780% (54.358–58.649) | 55.927% (52.405–56.854) | 90.177% (89.195–91.178) |
| 30% | 31,900 | 59.890% (57.711–60.748) | 58.132% (55.892–59.057) | 90.309% (89.667–91.400) |
| 40% | 27,478 | 60.884% (59.487–61.497) | 59.175% (57.747–59.793) | 91.023% (90.235–92.169) |
| 50% | 22,788 | 60.919% (58.660–62.113) | 59.080% (56.877–60.518) | 91.319% (90.341–93.917) |
| 60% | 18,284 | 60.960% (60.091–63.742) | 59.094% (58.404–62.132) | 91.946% (90.084–93.965) |
| 70% | 13,589 | 62.033% (59.657–64.736) | 60.374% (57.731–63.175) | 92.190% (90.972–93.084) |
| 80% | 9,005 | 61.838% (60.104–62.754) | 60.148% (58.375–61.028) | 92.034% (91.476–93.347) |
| 90% | 4,485 | 62.842% (55.624–66.042) | 61.341% (53.532–64.641) | 91.489% (90.833–94.142) |

### Generalization conclusion

- Median exactness on genuinely unseen changed forms moves from **50.586%** at 10% training knowledge to **61.341%** at 90%, a measured **+10.754 percentage-point** change.
- Unseen all-form exactness moves from **52.580%** at 10% training knowledge to **62.842%** at 90%, a measured **+10.262 percentage-point** change.
- Preservation of unseen already-root forms moves from **89.590%** at 10% training knowledge to **91.489%** at 90%, a measured **+1.899 percentage-point** change.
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

Runtime performance and linguistic grouping quality are independent dimensions. This section evaluates language `BG_BG` using the complete validated stemming-quality result matrix and the canonical [linguistic-quality methodology](../reference/linguistic-quality.md), including its overlapping-group relation, dictionary modes, output policies, metrics, and ranking rules.

Radixor's model was trained from the same lexical resource that defines this benchmark's dictionary-reference relation. The result therefore measures same-resource agreement, not independent external linguistic validity. Third-party adapters receive the same evaluated forms but were not trained by this benchmark.

The tables retain both canonical dictionary-processing modes and every applicable output policy without redefining them on each language page. [Download the complete machine-readable result snapshot](../data/stemming-quality-2026-09-13.csv).

### Evaluation scope and key findings

The default model is `bg-bg-default`, loaded from classpath resource `org/egothor/stemmer/models/bg-bg-default/stemmer.gz`. The following findings compare only deterministic `PRIMARY_OUTPUT` rows over identical included groups; candidate policies are reported separately as capability analyses.

- **ALL_WORDS:** `Radixor` ranks first by balanced accuracy at **0.998003** among 2 deterministic stemmers. The runner-up is `BULGARIAN LUCENE BULGARIAN STEM FILTER` at 0.581570, a difference of 0.416433. This rank does not imply leadership in throughput or every secondary metric.
- **LOWERCASE_GROUPS_ONLY:** `Radixor` ranks first by balanced accuracy at **0.998003** among 2 deterministic stemmers. The runner-up is `BULGARIAN LUCENE BULGARIAN STEM FILTER` at 0.581570, a difference of 0.416433. This rank does not imply leadership in throughput or every secondary metric.
### `ALL_WORDS`

This mode contains **4 result rows**, **2 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.998003|0.000000%|0.399309%|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|0.581570|0.000079%|83.685904%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.996007|1.000000|0.998003|0.999997|0.000003|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|0.993074|0.163141|0.999999|0.581570|0.999421|0.000579|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.999199|0.997999|0.996803|0.996007|0.998001|0.998000|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|0.492244|0.280244|0.195881|0.162956|0.402506|0.402388|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|721359|0|2892|1048347664|0 / 1048347664|2892 / 724251|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|118155|824|606096|1048346840|824 / 1048347664|606096 / 724251|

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
|Radixor|0 / 1048347664|0 / 724251|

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
|n/a|Radixor|ALL_CANDIDATES|724251|0|0|1048347664|0 / 1048347664|0 / 724251|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|2892|0|0|122|0.266341%|3|45929|

### `LOWERCASE_GROUPS_ONLY`

This mode contains **4 result rows**, **2 evaluated stemmers**, and **3 output policies**. Applied-row and form counts are shown per row because adapters share the language corpus but policy rows remain independently auditable. Where at least two deterministic rows are available, `PRIMARY_OUTPUT` and `ALL_CANDIDATES` rankings are ordered by unrounded balanced accuracy, followed by MCC, F1, over-stemming rate, over-stemming count, under-stemming rate, and stemmer. `ANY_CANDIDATE` has no single rank metric and is listed alphabetically. Balanced accuracy is a navigation metric, not a universally authoritative quality score.

#### `PRIMARY_OUTPUT` ranking

<div class="quality-summary" markdown="1">

| Rank | Stemmer | Balanced accuracy | Over-stemming (OI) | Under-stemming (UI) |
|---:|---|---:|---:|---:|
|1|Radixor|0.998003|0.000000%|0.399309%|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|0.581570|0.000079%|83.685904%|

</div>

<details class="quality-details" markdown="1"><summary>Classification metrics</summary>

| Rank | Stemmer | Output policy | Precision | Recall | Specificity | Balanced accuracy | Pairwise accuracy | Error rate |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|1.000000|0.996007|1.000000|0.998003|0.999997|0.000003|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|0.993074|0.163141|0.999999|0.581570|0.999421|0.000579|

</details>

<details class="quality-details" markdown="1"><summary>Pair-relation metrics</summary>

| Rank | Stemmer | Output policy | F0.5 | F1 | F2 | Jaccard | Fowlkes–Mallows | MCC |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|0.999199|0.997999|0.996803|0.996007|0.998001|0.998000|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|0.492244|0.280244|0.195881|0.162956|0.402506|0.402388|

</details>

<details class="quality-details" markdown="1"><summary>Raw pair counts</summary>

| Rank | Stemmer | Output policy | TP | FP | FN | TN | Over error / possible | Under error / possible |
|---:|---|---|---:|---:|---:|---:|---:|---:|
|1|Radixor|PRIMARY_OUTPUT|721359|0|2892|1048347664|0 / 1048347664|2892 / 724251|
|2|BULGARIAN LUCENE BULGARIAN STEM FILTER|PRIMARY_OUTPUT|118155|824|606096|1048346840|824 / 1048347664|606096 / 724251|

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
|Radixor|0 / 1048347664|0 / 724251|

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
|n/a|Radixor|ALL_CANDIDATES|724251|0|0|1048347664|0 / 1048347664|0 / 724251|

</details>

#### Multi-output analysis

Alternative candidates are capability analyses, not replacements for the deterministic comparison.

| Stemmer | Under pairs repaired | Best-case over pairs avoided | All-candidate collisions added | Multi-candidate forms | Multi-candidate share | Maximum candidates | Total candidate assignments |
|---|---:|---:|---:|---:|---:|---:|---:|
|Radixor|2892|0|0|122|0.266341%|3|45929|

<span id="output-policies-and-metric-definitions"></span>

### Method and interpretation boundaries

The [linguistic-quality methodology](../reference/linguistic-quality.md) defines the overlapping gold relation, both dictionary-processing modes, all three output policies, confusion counts, formulas, undefined denominators, aggregation, ranking, and inapplicable partition metrics. The [candidate-policy reference](../reference/candidates.md) explains why `ANY_CANDIDATE` is an oracle-assisted capability bound rather than deterministic runtime behavior.

This page preserves the language-specific raw counts, metrics, candidate distributions, comparison availability, and caveats. The machine-readable CSV remains authoritative for every field.

### Provenance

- Authoritative source: `docs/benchmarks/data/stemming-quality-2026-09-13.csv`
- Source SHA-256: `d41e00160cda44758e806c37d210f2d9b90b1ebad22eebe5ece89a40f4ed9ab0`
- Evaluation command: `./gradlew stemmingQuality --no-daemon`
- Dictionary language: `BG_BG`
- Processing modes: `ALL_WORDS`, `LOWERCASE_GROUPS_ONLY`
- Stemmer versions and transitive artifacts: resolved by the repository's JMH Gradle configuration and `gradle.lockfile`
- Model ID, version, and SHA-256: recorded in every CSV row
- Run date, core source state, JDK, operating system, and hardware: recorded on the [benchmark environment page](../reference/environment.md)

<!-- STEMMING-QUALITY:END -->
