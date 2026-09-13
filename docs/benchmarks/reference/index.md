# Methods and provenance

Use this section to verify what each benchmark measures, which inputs it uses,
and where its machine-readable evidence is stored. The three evidence streams
answer different questions and must not be collapsed into one score.

| Evidence stream | Question answered | Start here | Audit trail |
| --- | --- | --- | --- |
| Dictionary-reference agreement | How closely do outputs reproduce the relations or roots encoded by the evaluated lexical resource? | [Comparison methodology](methodology.md) and [linguistic quality](linguistic-quality.md) | [Complete quality appendix](quality-results.md), [corpora](corpora.md), [tested stemmers](tested-stemmers.md), and [raw data](reproducibility.md) |
| Held-out-family generalization | How do learned transformations behave on lexical families excluded from model construction? | [Generalization protocol](generalization-methodology.md) | [Generalization summary](../generalization.md), [complete 143×10 appendix](../generalization-results.md), and their linked CSV and source manifests |
| Runtime timing | How long do tested implementations take on one recorded workload and environment? | [Environment and reports](environment.md) | JMH CSV/TXT artifacts and checksums linked from the environment and reproducibility pages |

The [evidence overview](../../benchmarking.md) explains how to combine these
streams without turning speed, reference agreement, and transfer into a single
unsupported ranking. The [language explorer](../languages/index.md) links the
complete per-language evidence, including benchmark-only models that are not
distributed.

## Specialized protocols

- [Edit-cost protocol](edit-cost-methodology.md) defines the frozen cost grid,
  exact-equivalence classes, selection rule, and limitations.
- [English coverage and speed](english-coverage.md) records a separate
  model-size/quality/runtime experiment. Its timings are not interchangeable
  with the multilingual runtime suite.
- [Candidate evaluation](candidates.md) records included and skipped candidate
  families so that absence is not mistaken for a zero result.

Every published claim remains bounded by the versions, source identities,
hardware, adapters, and candidate sets recorded with its campaign.
