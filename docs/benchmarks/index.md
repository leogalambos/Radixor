# Benchmark results

This section contains the published Radixor benchmark reference set. It is intentionally split into
three layers:

- **benchmark reference pages**, which explain methodology, corpora, environment, candidate
  selection, multilingual generalization, and the English coverage-speed deep dive;
- **language result pages**, which contain the actual same-language accuracy and throughput tables;
- **pairwise quality pages and generated sections**, which publish over-stemming, under-stemming,
  candidate-policy, classification, and partition measurements from one checked result snapshot.

This structure keeps methodology separate from per-language result pages, while preserving all
measured data and the command-class analysis for each Radixor default model.

## Snowball grammar benchmark

The [Snowball v8 benchmark](snowball-v8-all-languages.md) compares Radixor
and official Java Snowball using the same Snowball grammar and input words.
It reports stem agreement on verified inputs and throughput for all 39
profiles in the release manifest. The dictionary-model results below
measure agreement with the model's lexical reference.

## Read this first

Start with the [question-to-evidence map](../benchmarking.md#choose-evidence-by-question) to choose between pairwise linguistic quality, exact-root agreement, held-out transfer, runtime, and same-grammar verification. The principal quality benchmark tests whether forms in the same annotated dictionary
group—a morphological family, not a semantic or synonym set—receive the same stem, while forms with
no shared group membership remain separated. It does not require the resulting stem to equal one
prescribed dictionary root; exact-root agreement is reported separately. Many competing stemmers
are intentionally light, minimal, or aggressive, and can be fast because they perform a narrower or
different linguistic transformation.

Radixor rows in the refreshed tables use contracted compiled patch tries. Contraction collapses
uniform preferred-command subtrees into accepting leaves, reducing hot lookup depth while preserving
the preferred result measured by the accuracy pass.

Radixor models were trained from the same lexical resources that define the pairwise reference relation. Pairwise results therefore measure same-resource agreement, not independent external linguistic validity. This limitation applies at the headline, language, and aggregate levels.

## Reference pages

| Page | Purpose |
| --- | --- |
| [Methodology](reference/methodology.md) | Workload design, normalization, speed metrics, quality metrics, and interpretation rules. |
| [Linguistic quality methodology](reference/linguistic-quality.md) | Gold-standard groups, output policies, pairwise formulas, ranking rules, aggregation, and limitations. |
| [Complete pairwise quality results](reference/quality-results.md) | Lossless 286-row result matrix, placement tables, aggregate detail, secondary-metric leaders, and provenance. |
| [Tested stemmers](reference/tested-stemmers.md) | Versions, upstream attribution, evaluated coverage, adapters, preprocessing, and output capability. |
| [Reproducibility and raw data](reference/reproducibility.md) | Commands, versioned CSV snapshot, checksum, generated artifacts, and unavailable provenance. |
| [Corpora](reference/corpora.md) | Dictionary row counts, complete quality tokens, already-root tokens, changed speed tokens, and timing token counts. |
| [Environment and reports](reference/environment.md) | Hardware, JVM, JMH settings, report files, and badge/report policy. |
| [Dictionary-family generalization](generalization.md) | All-language, five-split held-out-family results from 10% through 100% Java model training coverage. |
| [Complete generalization results](generalization-results.md) | Lossless 143-language × 10-level tables, including 100% rows and five-seed ranges. |
| [Generalization methodology](reference/generalization-methodology.md) | Frozen nested splits, unseen-surface leakage control, formulas, reproduction, and limitations. |
| [Edit-cost sensitivity](edit-cost-sensitivity.md) | Language-specific edit-cost recommendations, exact command-equivalence classes, trie structure, and generalization associations. |
| [Edit-cost methodology](reference/edit-cost-methodology.md) | Normalized cost grid, exact equivalence verification, frozen splits, outcomes, analysis rules, and reproduction. |
| [English dictionary coverage](reference/english-coverage.md) | Quality/speed operating curve for contracted Radixor tries built from 100% down to 10% of English dictionary rows. |
| [Candidate evaluation](reference/candidates.md) | Included benchmark families and evaluated candidates that were skipped. |

## Language results

Each language page contains:

- the dictionary corpus size,
- the Radixor patch-command distribution,
- exact-root quality metrics,
- throughput metrics,
- pairwise linguistic-quality metrics showing whether same-group forms share a stem and forms with
  no shared dictionary-group membership remain separated,
- for the historical 20-language cohort only, the separately retained edit-cost and dictionary-knowledge analysis,
- interpretation notes for the compared stemmers.

Open [Language Benchmark Pages](languages/index.md) for the complete language list.

## Key published result

The English dictionary coverage benchmark shows the current contracted-trie operating curve. With
the full English dictionary, Radixor reaches `97.668%` all-token exactness and `98.110%`
changed-token exactness at `107.1 ns/token`. Even with a deterministic 10% dictionary slice, it
keeps `93.057%` all-token exactness and `77.327%` changed-token exactness at `78.1 ns/token`.

Those figures should not be reduced to a single speed badge. The evidence supports a
quality/speed envelope: the amount and quality of dictionary knowledge affect stemming precision,
while contracted tries reduce lookup cost in uniform regions of the compiled graph.

## Quality versus performance

Each language page keeps exact-root accuracy, JMH latency, and pairwise linguistic-quality results in separate tables. No undocumented scalar combines them. The active 2026-09-11 Java corpus, exact-root, and speed reports generate the performance sections. The active 2026-09-13 pairwise-quality snapshot preserves the earlier quality rows and adds the separately validated six-language deterministic continuation. Snowball 3.1.0 rows appear only where the implementation exactly matches the model language. Readers should inspect quality and speed side by side; no cross-language Pareto ranking is inferred from workloads with different dictionaries and token counts.

### New Snowball 3.1.0 rows

| New direct stemmer | All exact | Changed exact | Root preserved | Speed | Relative to same-language Radixor |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Czech](languages/czech.md) | 19.865% | 18.186% | 27.645% | 99.2 ns/token | 1.086× |
| [Persian](languages/persian.md) | 3.660% | 0.000% | 100.000% | 311.9 ns/token | 4.282× |
| [Polish](languages/polish.md) | 22.315% | 20.225% | 34.078% | 106.3 ns/token | 0.982× |

These rows describe exact agreement with each Radixor model dictionary and the measured direct API workload; they are not a universal linguistic ranking. All three Snowball rows have lower exact-root agreement than their same-language Radixor baseline. The Czech and Polish runtime intervals overlap their Radixor intervals and support no directional speed conclusion; the Persian intervals do not overlap and the Snowball point estimate is higher. Lucene 10.5.0 does not expose the three new algorithms through `SnowballFilter`, so no synthetic Lucene wrapper rows were added.

### New Lucene 10.5.0 same-language rows

The 2026-09-13 bounded continuation added six real Lucene language filters that had previously
been missing from the same-language matrix. Bulgarian belongs to this group: Lucene provides
`BulgarianStemFilter`, while official Snowball 3.1.0 has no Bulgarian algorithm. The exact-root
counters are deterministic for the fixed dictionaries; runtime comes from a separate Ryzen 5
7600 campaign and is compared only within each contemporaneously measured pair.

| Language and Lucene filter | All exact | Changed exact | Root preserved |
| --- | ---: | ---: | ---: |
| [Arabic — ArabicStemFilter](languages/ar.md) | 0.275% | 0.243% | 1.373% |
| [Bulgarian — BulgarianStemFilter](languages/bg-bg.md) | 8.735% | 6.818% | 43.307% |
| [Bengali — BengaliStemFilter](languages/bn-bd.md) | 3.853% | 3.243% | 18.919% |
| [Greek — GreekStemFilter](languages/el-gr.md) | 0.014% | 0.004% | 0.068% |
| [Indonesian — IndonesianStemFilter](languages/id-id.md) | 80.839% | 78.888% | 89.605% |
| [Latvian — LatvianStemFilter](languages/lv-lv.md) | 2.018% | 1.466% | 7.585% |

| Language | Radixor ms/op | Lucene ms/op | Lucene / Radixor |
| --- | ---: | ---: | ---: |
| Arabic | 54.644 ± 1.813 | 55.670 ± 0.852 | 1.019× |
| Bulgarian | 3.040 ± 0.124 | 2.923 ± 0.098 | 0.962× |
| Bengali | 0.210 ± 0.003 | 1.566 ± 0.029 | 7.443× |
| Greek | 6.004 ± 0.179 | 15.250 ± 0.344 | 2.540× |
| Indonesian | 1.209 ± 0.018 | 1.636 ± 0.050 | 1.353× |
| Latvian | 5.087 ± 0.089 | 9.632 ± 0.172 | 1.894× |

The ratio is `Lucene / Radixor`; below 1 means the Lucene point estimate is lower. JMH errors are
99.9% intervals, and interval overlap is not a formal significance test. Download the
[exact-root counters](data/java-lucene-continuation-quality-2026-09-13.csv) and
[paired speed measurements](data/java-lucene-continuation-speed-2026-09-13.csv), or inspect the
[campaign environment and provenance](reference/environment.md#targeted-lucene-continuation-environment).

<!-- STEMMING-QUALITY-OVERVIEW:START -->

<span id="per-language-winner-matrix"></span>
<span id="radixor-full-coverage-aggregates"></span>
<span id="reproducible-data"></span>
<span id="secondary-metric-trade-offs"></span>
<span id="win-tie-and-placement-summary"></span>

## Pairwise quality findings

The active snapshot covers all 143 default-model languages. Radixor's models were trained from the same lexical resources that define the benchmark's dictionary-reference relations. These results therefore measure same-resource agreement, not independent external linguistic validity. Third-party adapters receive the same evaluated forms but were not trained by this benchmark.

Direct comparison is available in **66 language-mode matrices across 33 unique languages** (33 in `ALL_WORDS`; 33 in `LOWERCASE_GROUPS_ONLY`). The mode counts remain explicit because coverage is evaluated per mode and need not be identical.

!!! success "Evidence-based primary-output result"
    Across the directly comparable cohort, Radixor achieved the highest balanced accuracy among the evaluated deterministic stemmers for all 33 languages across **66 directly compared matrices**, with no exact first-place ties. 216 additional matrices contain only Radixor and establish no comparative rank; 4 matrices have undefined balanced accuracy. The claim is limited to the evaluated implementations, versions, dictionaries, adapters, and balanced-accuracy metric.

### Full-coverage Radixor macro result

Macro balanced accuracy gives each language equal weight. It is a Radixor-only full-coverage aggregate, not a cross-stemmer common-language ranking.

| Dictionary mode | Defined languages | Macro balanced accuracy |
|---|---:|---:|
|ALL_WORDS|141 / 143|0.984680|
|LOWERCASE_GROUPS_ONLY|141 / 143|0.985130|

Balanced-accuracy leadership does not imply leadership on every error trade-off. The lossless appendix preserves every non-Radixor secondary-metric leader, all **286 language-mode matrix rows**, placement tables, micro aggregates, and candidate-cohort caveats.

- [Complete pairwise quality results](reference/quality-results.md)
- [Machine-readable quality snapshot](data/stemming-quality-2026-09-13.csv)
- SHA-256: `d41e00160cda44758e806c37d210f2d9b90b1ebad22eebe5ece89a40f4ed9ab0`
- [Linguistic quality methodology](reference/linguistic-quality.md)

<!-- STEMMING-QUALITY-OVERVIEW:END -->

## Java Radixor and Snowball runtime comparison

<!-- JAVA-SNOWBALL-COMPARISON:START -->
<div class="rx2-chart-title"><strong>Java Radixor and official direct Snowball</strong> <span>(exact-language cases)</span></div>
<div class="rx2-throughput"><b>2.104×</b> <span>Snowball / Radixor geometric-mean runtime ratio</span></div>
<div class="rx2-ratio-chart" aria-label="Log-scaled Snowball divided by Radixor nanoseconds per token for 29 exact-language cases">
<div class="rx2-ratio-axis"><span>Radixor slower</span><b>1×</b><span>Snowball slower</span></div>
<div class="rx2-ratio-row"><span>Arabic</span><span class="rx2-ratio-track" role="img" aria-label="Arabic: Snowball to Radixor runtime ratio 2.780; 99.9 percent intervals do not overlap — not a formal significance test" title="Arabic: 2.780×"><i style="--left:50.00%;--width:28.22%"></i></span><b>2.780×</b></div>
<div class="rx2-ratio-row"><span>Armenian</span><span class="rx2-ratio-track" role="img" aria-label="Armenian: Snowball to Radixor runtime ratio 1.644; 99.9 percent intervals do not overlap — not a formal significance test" title="Armenian: 1.644×"><i style="--left:50.00%;--width:13.72%"></i></span><b>1.644×</b></div>
<div class="rx2-ratio-row"><span>Catalan</span><span class="rx2-ratio-track" role="img" aria-label="Catalan: Snowball to Radixor runtime ratio 2.895; 99.9 percent intervals do not overlap — not a formal significance test" title="Catalan: 2.895×"><i style="--left:50.00%;--width:29.34%"></i></span><b>2.895×</b></div>
<div class="rx2-ratio-row"><span>Czech</span><span class="rx2-ratio-track" role="img" aria-label="Czech: Snowball to Radixor runtime ratio 1.086; 99.9 percent intervals overlap — no directional conclusion" title="Czech: 1.086×"><i style="--left:50.00%;--width:2.27%"></i></span><b>1.086×</b></div>
<div class="rx2-ratio-row"><span>Danish</span><span class="rx2-ratio-track" role="img" aria-label="Danish: Snowball to Radixor runtime ratio 2.035; 99.9 percent intervals do not overlap — not a formal significance test" title="Danish: 2.035×"><i style="--left:50.00%;--width:19.61%"></i></span><b>2.035×</b></div>
<div class="rx2-ratio-row"><span>Dutch</span><span class="rx2-ratio-track" role="img" aria-label="Dutch: Snowball to Radixor runtime ratio 2.592; 99.9 percent intervals do not overlap — not a formal significance test" title="Dutch: 2.592×"><i style="--left:50.00%;--width:26.29%"></i></span><b>2.592×</b></div>
<div class="rx2-ratio-row"><span>Estonian</span><span class="rx2-ratio-track" role="img" aria-label="Estonian: Snowball to Radixor runtime ratio 3.185; 99.9 percent intervals do not overlap — not a formal significance test" title="Estonian: 3.185×"><i style="--left:50.00%;--width:31.98%"></i></span><b>3.185×</b></div>
<div class="rx2-ratio-row"><span>English</span><span class="rx2-ratio-track" role="img" aria-label="English: Snowball to Radixor runtime ratio 1.745; 99.9 percent intervals do not overlap — not a formal significance test" title="English: 1.745×"><i style="--left:50.00%;--width:15.37%"></i></span><b>1.745×</b></div>
<div class="rx2-ratio-row"><span>Finnish</span><span class="rx2-ratio-track" role="img" aria-label="Finnish: Snowball to Radixor runtime ratio 0.950; 99.9 percent intervals overlap — no directional conclusion" title="Finnish: 0.950×"><i style="--left:48.59%;--width:1.41%"></i></span><b>0.950×</b></div>
<div class="rx2-ratio-row"><span>French</span><span class="rx2-ratio-track" role="img" aria-label="French: Snowball to Radixor runtime ratio 1.980; 99.9 percent intervals do not overlap — not a formal significance test" title="French: 1.980×"><i style="--left:50.00%;--width:18.86%"></i></span><b>1.980×</b></div>
<div class="rx2-ratio-row"><span>German</span><span class="rx2-ratio-track" role="img" aria-label="German: Snowball to Radixor runtime ratio 2.167; 99.9 percent intervals do not overlap — not a formal significance test" title="German: 2.167×"><i style="--left:50.00%;--width:21.35%"></i></span><b>2.167×</b></div>
<div class="rx2-ratio-row"><span>Greek</span><span class="rx2-ratio-track" role="img" aria-label="Greek: Snowball to Radixor runtime ratio 6.119; 99.9 percent intervals do not overlap — not a formal significance test" title="Greek: 6.119×"><i style="--left:50.00%;--width:50.00%"></i></span><b>6.119×</b></div>
<div class="rx2-ratio-row"><span>Hungarian</span><span class="rx2-ratio-track" role="img" aria-label="Hungarian: Snowball to Radixor runtime ratio 2.634; 99.9 percent intervals do not overlap — not a formal significance test" title="Hungarian: 2.634×"><i style="--left:50.00%;--width:26.74%"></i></span><b>2.634×</b></div>
<div class="rx2-ratio-row"><span>Indonesian</span><span class="rx2-ratio-track" role="img" aria-label="Indonesian: Snowball to Radixor runtime ratio 1.178; 99.9 percent intervals overlap — no directional conclusion" title="Indonesian: 1.178×"><i style="--left:50.00%;--width:4.53%"></i></span><b>1.178×</b></div>
<div class="rx2-ratio-row"><span>Irish</span><span class="rx2-ratio-track" role="img" aria-label="Irish: Snowball to Radixor runtime ratio 1.340; 99.9 percent intervals do not overlap — not a formal significance test" title="Irish: 1.340×"><i style="--left:50.00%;--width:8.08%"></i></span><b>1.340×</b></div>
<div class="rx2-ratio-row"><span>Italian</span><span class="rx2-ratio-track" role="img" aria-label="Italian: Snowball to Radixor runtime ratio 3.788; 99.9 percent intervals do not overlap — not a formal significance test" title="Italian: 3.788×"><i style="--left:50.00%;--width:36.76%"></i></span><b>3.788×</b></div>
<div class="rx2-ratio-row"><span>Lithuanian</span><span class="rx2-ratio-track" role="img" aria-label="Lithuanian: Snowball to Radixor runtime ratio 1.194; 99.9 percent intervals overlap — no directional conclusion" title="Lithuanian: 1.194×"><i style="--left:50.00%;--width:4.90%"></i></span><b>1.194×</b></div>
<div class="rx2-ratio-row"><span>Norwegian Bokmal</span><span class="rx2-ratio-track" role="img" aria-label="Norwegian Bokmal: Snowball to Radixor runtime ratio 1.383; 99.9 percent intervals do not overlap — not a formal significance test" title="Norwegian Bokmal: 1.383×"><i style="--left:50.00%;--width:8.95%"></i></span><b>1.383×</b></div>
<div class="rx2-ratio-row"><span>Norwegian Nynorsk</span><span class="rx2-ratio-track" role="img" aria-label="Norwegian Nynorsk: Snowball to Radixor runtime ratio 1.785; 99.9 percent intervals do not overlap — not a formal significance test" title="Norwegian Nynorsk: 1.785×"><i style="--left:50.00%;--width:16.00%"></i></span><b>1.785×</b></div>
<div class="rx2-ratio-row"><span>Persian</span><span class="rx2-ratio-track" role="img" aria-label="Persian: Snowball to Radixor runtime ratio 4.282; 99.9 percent intervals do not overlap — not a formal significance test" title="Persian: 4.282×"><i style="--left:50.00%;--width:40.15%"></i></span><b>4.282×</b></div>
<div class="rx2-ratio-row"><span>Polish</span><span class="rx2-ratio-track" role="img" aria-label="Polish: Snowball to Radixor runtime ratio 0.982; 99.9 percent intervals overlap — no directional conclusion" title="Polish: 0.982×"><i style="--left:49.50%;--width:0.50%"></i></span><b>0.982×</b></div>
<div class="rx2-ratio-row"><span>Portuguese</span><span class="rx2-ratio-track" role="img" aria-label="Portuguese: Snowball to Radixor runtime ratio 3.888; 99.9 percent intervals do not overlap — not a formal significance test" title="Portuguese: 3.888×"><i style="--left:50.00%;--width:37.48%"></i></span><b>3.888×</b></div>
<div class="rx2-ratio-row"><span>Russian</span><span class="rx2-ratio-track" role="img" aria-label="Russian: Snowball to Radixor runtime ratio 1.228; 99.9 percent intervals overlap — no directional conclusion" title="Russian: 1.228×"><i style="--left:50.00%;--width:5.68%"></i></span><b>1.228×</b></div>
<div class="rx2-ratio-row"><span>Romanian</span><span class="rx2-ratio-track" role="img" aria-label="Romanian: Snowball to Radixor runtime ratio 3.517; 99.9 percent intervals do not overlap — not a formal significance test" title="Romanian: 3.517×"><i style="--left:50.00%;--width:34.71%"></i></span><b>3.517×</b></div>
<div class="rx2-ratio-row"><span>Southern Sotho</span><span class="rx2-ratio-track" role="img" aria-label="Southern Sotho: Snowball to Radixor runtime ratio 1.061; 99.9 percent intervals overlap — no directional conclusion" title="Southern Sotho: 1.061×"><i style="--left:50.00%;--width:1.64%"></i></span><b>1.061×</b></div>
<div class="rx2-ratio-row"><span>Spanish</span><span class="rx2-ratio-track" role="img" aria-label="Spanish: Snowball to Radixor runtime ratio 2.164; 99.9 percent intervals do not overlap — not a formal significance test" title="Spanish: 2.164×"><i style="--left:50.00%;--width:21.30%"></i></span><b>2.164×</b></div>
<div class="rx2-ratio-row"><span>Swedish</span><span class="rx2-ratio-track" role="img" aria-label="Swedish: Snowball to Radixor runtime ratio 1.340; 99.9 percent intervals do not overlap — not a formal significance test" title="Swedish: 1.340×"><i style="--left:50.00%;--width:8.07%"></i></span><b>1.340×</b></div>
<div class="rx2-ratio-row"><span>Turkish</span><span class="rx2-ratio-track" role="img" aria-label="Turkish: Snowball to Radixor runtime ratio 3.765; 99.9 percent intervals do not overlap — not a formal significance test" title="Turkish: 3.765×"><i style="--left:50.00%;--width:36.60%"></i></span><b>3.765×</b></div>
<div class="rx2-ratio-row"><span>Yiddish</span><span class="rx2-ratio-track" role="img" aria-label="Yiddish: Snowball to Radixor runtime ratio 5.829; 99.9 percent intervals do not overlap — not a formal significance test" title="Yiddish: 5.829×"><i style="--left:50.00%;--width:48.66%"></i></span><b>5.829×</b></div>
</div>
<p class="rx2-note">The 2026-09-11 Java JMH snapshot charts all <b>29</b> supported official direct Snowball exact-language cases against the exact generic Radixor model row. The geometric mean is <b>2.104× over all 29 comparable changed-token cases</b>. A ratio above 1 means Snowball used more time per token; ratios are point estimates, not categorical winners. The reported 99.9% JMH intervals overlap in <b>7</b> cases, so this summary does not support a directional conclusion for those cases. Non-overlap is not presented as a formal significance test. All rows use 3 warmup iterations, 5 measurement iterations, 3 forks, one thread, and the same per-language timing population.</p>
<details class="quality-details"><summary>Accessible raw Java comparison table</summary>
<table><thead><tr><th>Language</th><th>Model</th><th>Timing corpus</th><th>Radixor ns/token</th><th>Radixor JMH error</th><th>Snowball ns/token</th><th>Snowball JMH error</th><th>Snowball / Radixor</th><th>99.9% intervals</th><th>Aggregate</th></tr></thead><tbody><tr><td>Arabic</td><td><code>ar-default</code></td><td>changed tokens</td><td>159.8</td><td>±33.8</td><td>444.1</td><td>±18.7</td><td>2.780×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Armenian</td><td><code>hy-am-default</code></td><td>changed tokens</td><td>88.9</td><td>±19.6</td><td>146.2</td><td>±19.2</td><td>1.644×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Catalan</td><td><code>ca-es-default</code></td><td>changed tokens</td><td>85.9</td><td>±12.6</td><td>248.5</td><td>±12.4</td><td>2.895×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Czech</td><td><code>cs-cz-default</code></td><td>changed tokens</td><td>91.4</td><td>±16.5</td><td>99.2</td><td>±15.8</td><td>1.086×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Danish</td><td><code>da-dk-default</code></td><td>changed tokens</td><td>59.3</td><td>±9.0</td><td>120.7</td><td>±13.1</td><td>2.035×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Dutch</td><td><code>nl-nl-default</code></td><td>changed tokens</td><td>78.4</td><td>±14.1</td><td>203.2</td><td>±15.1</td><td>2.592×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Estonian</td><td><code>et-ee-default</code></td><td>changed tokens</td><td>61.5</td><td>±12.6</td><td>195.9</td><td>±13.3</td><td>3.185×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>English</td><td><code>us-uk-default</code></td><td>changed tokens</td><td>131.3</td><td>±9.3</td><td>229.0</td><td>±4.7</td><td>1.745×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Finnish</td><td><code>fi-fi-default</code></td><td>changed tokens</td><td>181.9</td><td>±21.2</td><td>172.8</td><td>±8.7</td><td>0.950×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>French</td><td><code>fr-fr-default</code></td><td>changed tokens</td><td>162.1</td><td>±4.9</td><td>320.9</td><td>±17.5</td><td>1.980×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>German</td><td><code>de-de-default</code></td><td>changed tokens</td><td>189.2</td><td>±16.4</td><td>410.1</td><td>±15.8</td><td>2.167×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Greek</td><td><code>el-gr-default</code></td><td>changed tokens</td><td>121.0</td><td>±24.2</td><td>740.5</td><td>±28.7</td><td>6.119×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Hungarian</td><td><code>hu-hu-default</code></td><td>changed tokens</td><td>73.5</td><td>±10.2</td><td>193.5</td><td>±17.2</td><td>2.634×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Indonesian</td><td><code>id-id-default</code></td><td>changed tokens</td><td>92.0</td><td>±12.1</td><td>108.4</td><td>±12.1</td><td>1.178×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Irish</td><td><code>ga-ie-default</code></td><td>changed tokens</td><td>103.7</td><td>±12.8</td><td>139.0</td><td>±13.4</td><td>1.340×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Italian</td><td><code>it-it-default</code></td><td>changed tokens</td><td>97.6</td><td>±19.4</td><td>369.7</td><td>±16.6</td><td>3.788×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Lithuanian</td><td><code>lt-lt-default</code></td><td>changed tokens</td><td>128.7</td><td>±16.7</td><td>153.7</td><td>±12.5</td><td>1.194×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Norwegian Bokmal</td><td><code>nb-no-default</code></td><td>changed tokens</td><td>71.2</td><td>±10.5</td><td>98.5</td><td>±12.6</td><td>1.383×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Norwegian Nynorsk</td><td><code>nn-no-default</code></td><td>changed tokens</td><td>54.2</td><td>±10.0</td><td>96.7</td><td>±12.9</td><td>1.785×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Persian</td><td><code>fa-ir-default</code></td><td>changed tokens</td><td>72.8</td><td>±22.8</td><td>311.9</td><td>±20.3</td><td>4.282×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Polish</td><td><code>pl-pl-unimorph</code></td><td>changed tokens</td><td>108.3</td><td>±19.6</td><td>106.3</td><td>±17.1</td><td>0.982×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Portuguese</td><td><code>pt-pt-default</code></td><td>changed tokens</td><td>68.5</td><td>±16.3</td><td>266.2</td><td>±13.1</td><td>3.888×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Russian</td><td><code>ru-ru-default</code></td><td>changed tokens</td><td>142.2</td><td>±28.0</td><td>174.7</td><td>±16.1</td><td>1.228×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Romanian</td><td><code>ro-ro-default</code></td><td>changed tokens</td><td>93.6</td><td>±13.3</td><td>329.2</td><td>±16.3</td><td>3.517×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Southern Sotho</td><td><code>st-za-default</code></td><td>changed tokens</td><td>50.1</td><td>±12.9</td><td>53.1</td><td>±12.3</td><td>1.061×</td><td>overlap — no directional conclusion</td><td>yes</td></tr><tr><td>Spanish</td><td><code>es-es-default</code></td><td>changed tokens</td><td>106.3</td><td>±18.8</td><td>229.9</td><td>±16.7</td><td>2.164×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Swedish</td><td><code>sv-se-default</code></td><td>changed tokens</td><td>77.4</td><td>±10.1</td><td>103.7</td><td>±12.8</td><td>1.340×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Turkish</td><td><code>tr-tr-default</code></td><td>changed tokens</td><td>117.4</td><td>±13.1</td><td>442.0</td><td>±19.3</td><td>3.765×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr><tr><td>Yiddish</td><td><code>yi-default</code></td><td>changed tokens</td><td>55.0</td><td>±17.0</td><td>320.4</td><td>±21.0</td><td>5.829×</td><td>do not overlap — not a formal significance test</td><td>yes</td></tr></tbody></table>
</details>
<!-- JAVA-SNOWBALL-COMPARISON:END -->
