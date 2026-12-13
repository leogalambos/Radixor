# Radixor v8 and Snowball on the same grammar

This Java benchmark compares Radixor v8 with the official Snowball 3.2.1
implementation across all 39 grammar profiles in the
[pinned manifest](data/snowball-v8-candidates.csv), including algorithm
variants. The Radixor tries were built locally. The Lovins reference was
generated from the same upstream release.

## Workload and correctness

Both engines execute the same grammar in Java. The 39 profiles include
algorithm variants. The speed measurements time direct stemming after
loading and use the same timed workload for both engines within a profile.
Use the [dictionary evidence](../benchmarking.md#choose-evidence-by-question)
for grouping and exact-root questions, and the Python campaign for Python timings.

The tries use `Q=5` and `R=12` UTF-16 code units. The
[differential results](data/snowball-v8-differential.tsv) show matching
stem output for all 11,335,935 in-range vocabulary entries and 78,039
generated cases. Both engines
return the original word for a completely deleted result under the
comparison policy. The 371,074 entries above the declared length bound
are outside this comparison.

Both timing arms use the same word array for each profile. Arabic uses
262,144 entries sampled evenly from its 9,163,489 in-range vocabulary
entries. For consecutive sample index `j`, take the zero-based entry at
`floor((2j + 1) * 9163489 / (2 * 262144))`. The sample is encoded as UTF-8
with LF line endings and a final LF. Its SHA-256 is
`09c4aef10b3314c565299744ea24fe309d01c771b27dbab384a8100bbb19d549`.
The full Arabic vocabulary is used for correctness verification.

The measurements cover stemming latency and allocation within the
[documented profile limits](../snowball-tries.md#build-a-trie).
Retrieval precision and recall depend on the target collection and search
pipeline.

## Results

Radixor had lower latency for all 39 profiles. The measured throughput
ranged from 1.33 to 8.56 times Java Snowball's throughput.

| Profile | Radixor ns/word | Snowball ns/word | Radixor speedup | Nominal 99% speedup interval |
| --- | ---: | ---: | ---: | ---: |
| Arabic | 160.97 | 472.33 | 2.93× | 2.55–3.34× |
| Armenian | 54.84 | 142.32 | 2.60× | 2.50–2.72× |
| Basque | 58.13 | 203.00 | 3.49× | 3.31–3.71× |
| Catalan | 60.61 | 251.60 | 4.15× | 3.82–4.89× |
| Czech | 45.04 | 83.36 | 1.85× | 1.57–2.17× |
| Danish | 37.36 | 102.10 | 2.73× | 2.60–2.82× |
| Dutch | 81.87 | 224.59 | 2.74× | 2.34–3.10× |
| Dutch Porter | 95.55 | 306.34 | 3.21× | 3.05–3.36× |
| Early Modern English | 139.69 | 325.15 | 2.33× | 2.22–2.43× |
| English | 65.77 | 210.85 | 3.21× | 2.98–3.38× |
| Esperanto | 100.44 | 269.65 | 2.68× | 2.23–2.98× |
| Estonian | 41.07 | 201.35 | 4.90× | 4.82–5.02× |
| Finnish | 50.08 | 161.47 | 3.22× | 3.16–3.30× |
| French | 177.23 | 345.10 | 1.95× | 1.86–2.05× |
| German | 175.58 | 397.08 | 2.26× | 2.04–2.44× |
| Greek | 86.68 | 741.81 | 8.56× | 8.22–8.94× |
| Hindi | 38.79 | 51.48 | 1.33× | 1.31–1.34× |
| Hungarian | 41.19 | 159.22 | 3.87× | 3.84–3.89× |
| Indonesian | 49.34 | 72.36 | 1.47× | 1.43–1.51× |
| Irish | 51.34 | 136.94 | 2.67× | 2.60–2.75× |
| Italian | 162.27 | 350.76 | 2.16× | 2.12–2.21× |
| Lithuanian | 51.78 | 145.54 | 2.81× | 2.78–2.86× |
| Lovins | 44.30 | 141.47 | 3.19× | 3.03–3.27× |
| Nepali | 53.79 | 100.20 | 1.86× | 1.66–2.06× |
| Norwegian | 33.77 | 95.54 | 2.83× | 2.81–2.85× |
| Persian | 78.20 | 283.53 | 3.63× | 3.57–3.71× |
| Polish | 40.58 | 87.91 | 2.17× | 2.12–2.20× |
| Porter | 75.88 | 144.08 | 1.90× | 1.87–1.94× |
| Portuguese | 112.09 | 257.85 | 2.30× | 2.27–2.33× |
| Romanian | 166.60 | 326.69 | 1.96× | 1.83–2.09× |
| Russian | 58.21 | 139.29 | 2.39× | 2.28–2.46× |
| Serbian | 188.75 | 261.40 | 1.38× | 1.33–1.43× |
| Sesotho | 48.18 | 75.72 | 1.57× | 1.55–1.59× |
| Spanish | 58.06 | 199.31 | 3.43× | 3.33–3.52× |
| Swedish | 38.26 | 90.86 | 2.37× | 2.35–2.40× |
| Tamil | 89.54 | 284.50 | 3.18× | 3.11–3.27× |
| Turkish | 73.56 | 536.72 | 7.30× | 7.14–7.48× |
| Ukrainian | 64.13 | 440.94 | 6.88× | 6.51–7.31× |
| Yiddish | 183.20 | 333.29 | 1.82× | 1.74–1.91× |

The [complete results table](data/snowball-v8-speed.tsv) contains per-profile
latency, allocation, and confidence intervals.

## Timing method

JMH 1.37 on OpenJDK 25.0.5.1+2 measured average time and allocation per
word on an AMD Ryzen 5 7600. Each arm used one benchmark thread, five JVM
forks, four 500 ms warmup iterations and five 500 ms measurement
iterations per fork. The JVM used a 512 MiB initial heap, a 4 GiB
maximum heap, and two active processors. Trie loading and differential
checks ran outside the measured iterations. The Radixor arm timed direct v8
stemming, through the v8 engine. Concurrent profiles were
pinned to distinct physical cores, with both hardware threads available
to each JVM. Both arms of a profile used the same core.

The Radixor runtime JAR used for the suite has SHA-256
`2a106ab9fa07fd282b8993655e3216e4e249b8a11118963e4e89af4de1685138`.

Speedup is Snowball's time per word divided by Radixor's. For example,
`4×` means Radixor stems four times as many words per second. The
nominal two-sided 99% bootstrap interval uses the independent five-fork
resamples of the two arms. An interval entirely above `1×` supports a
speedup for that profile on the tested workload. The downloadable table
records the underlying latency ratios and their intervals.

## Benchmark inputs

The source and Java reference archives come from Snowball 3.2.1.
The vocabulary is pinned to
[`019921c3a41c2b70063ee3feb215a00c8e594597`](https://github.com/snowballstem/snowball-data/tree/019921c3a41c2b70063ee3feb215a00c8e594597).
See the [input manifest](data/snowball-v8-upstream.properties) and the
[vocabulary checksums](data/snowball-v8-vocabulary.sha256) for all digests.
Use the [Java comparison command](../snowball-tries.md#compare-with-official-java-snowball)
for profiles included in the Java archive. For Lovins, the benchmark
harness used the Java comparator generated locally from
`algorithms/lovins.sbl` by the release's Snowball generator.

| Archive | SHA-256 |
| --- | --- |
| [Snowball 3.2.1 source](https://snowballstem.org/dist/snowball-3.2.1.tar.gz) | `5b5b72c845d3af4a2b7ed3c7f14dcb7a9dbe597bbfec60d819205994cad1299e` |
| [Snowball 3.2.1 Java](https://snowballstem.org/dist/libstemmer_java-3.2.1.tar.gz) | `a90f63d8de862fc366b3a1e8f3db211f72b635299b469be750061cc3c0bdbd23` |
