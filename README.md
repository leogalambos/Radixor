<p align="center">
  <img src="docs/assets/images/radixor-logo.png" width="160" alt="Radixor logo" />
</p>

# Radixor

[![License](https://img.shields.io/github/license/leogalambos/Radixor)](LICENSE)
[![Java](https://img.shields.io/badge/Java-21%2B-brightgreen)](docs/fast-track.md)
[![Python](https://img.shields.io/badge/Python-3.9%2B-1769ef)](docs/python/fast-track.md)
[![Maven Central](https://img.shields.io/maven-central/v/org.egothor/radixor)](https://central.sonatype.com/artifact/org.egothor/radixor)
[![Published reports](https://img.shields.io/badge/reports-GitHub%20Pages-blue)](https://leogalambos.github.io/Radixor/builds/latest/)
[![Quality gates](https://github.com/leogalambos/Radixor/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/leogalambos/Radixor/actions/workflows/build.yml)
[![Coverage](https://img.shields.io/endpoint?url=https://leogalambos.github.io/Radixor/builds/latest/metrics/coverage-badge.json)](https://leogalambos.github.io/Radixor/builds/latest/coverage/)
[![Mutation score](https://img.shields.io/endpoint?url=https://leogalambos.github.io/Radixor/builds/latest/metrics/pitest-badge.json)](https://leogalambos.github.io/Radixor/builds/latest/pitest/)

Radixor is a deterministic multilingual stemmer for Java and CPython. It learns
word-to-stem transformations from lexical resources, compiles them into compact
tries of patch commands, and applies the selected command to each input token.
The training resource supplies evidence; it is not a closed runtime vocabulary.

The project separates three concerns that are often mixed together:

- model preparation from runtime lookup;
- reference agreement from held-out-family generalization; and
- linguistic behavior from environment-specific runtime timing.

<a id="table-of-contents"></a>
<a id="why-radixor"></a>
<a id="heritage"></a>
<a id="what-radixor-adds"></a>
<a id="documentation"></a>[Read the documentation](https://leogalambos.github.io/Radixor/)
· [Understand the approach](docs/why-radixor-is-different.md)
· [Inspect the evidence](docs/benchmarking.md)

<a id="key-features"></a>
<a id="getting-started"></a>
## Choose a runtime

All three runtimes consume compatible compiled Radixor models, but expose
different capabilities.

| Runtime | Distribution | Choose it for |
| --- | --- | --- |
| Java | `org.egothor:radixor` plus model artifacts | Complete model construction, configuration, extension, persistence, and runtime APIs |
| Python (PyO3) | `radixor` | Native batch stemming and Python-side dictionary compilation |
| Python-C | `radixor-c` | Low-overhead scalar stemming from prepared compiled models |

See [Choose a runtime](docs/getting-started.md) for the capability matrix and
model-packaging choices. The [published model catalog](docs/stemmer-model-catalog.md)
records every model identity, version, source, license, checksum, and artifact.

## First result

<a id="java-dependencies"></a>
<a id="java-programmatic-usage"></a>
### Java

Add the algorithmic core and either one model artifact or a model aggregate.
The core JAR intentionally contains no language data.

```groovy
dependencies {
    implementation 'org.egothor:radixor:<latest-java-version>'
    runtimeOnly 'org.egothor:radixor-model-us-uk-default:<compatible-model-version>'
}
```

```java
final FrequencyTrie<CompiledPatchCommand> english =
        StemmerPatchTrieLoader.loadCompiled(
                StemmerPatchTrieLoader.Language.US_UK,
                true,
                ReductionMode.MERGE_SUBTREES_WITH_EQUIVALENT_RANKED_GET_ALL_RESULTS);
final String token = "running";
final CompiledPatchCommand command = english.get(token);
final String stem = command == null ? token : command.apply(token);
System.out.println(stem); // run
```

Continue with the [five-minute Java guide](docs/fast-track.md) or the
[production integration guide](docs/quick-start.md).

<a id="python"></a>
### Python

```bash
python -m pip install --only-binary=:all: radixor
```

```python
from radixor import Stemmer

english = Stemmer("en")
print(english.stem("running"))  # run
```

Continue with the [Python guide](docs/python/fast-track.md).

### Python-C

```bash
python -m pip install --only-binary=:all: radixor-c
```

```python
from radixor_c import Stemmer

english = Stemmer("en")
print(english.stem("running"))  # run
```

Continue with the [Python-C guide](docs/python-c/quick-start.md).

<a id="performance"></a>
<a id="quality-and-operations"></a>
## Evidence at a glance

The current checked-in evidence covers all 143 registered default language
models. Direct quality comparison is available for 33 unique languages in two
dictionary-processing modes, producing 66 directly compared matrices. The
remaining matrices retain Radixor-only measurements or explicitly undefined
denominators; they are not presented as comparative wins.

Radixor models are trained from the same lexical resources used as the
dictionary-reference target. Those measurements therefore quantify
same-resource agreement, not independent external linguistic validity. The
separate held-out-family experiment removes lexical families from construction
and reports 7,150 scenarios across the frozen 20-language campaign and its
123-language continuation.

- [Evidence overview](docs/benchmarking.md) explains what each stream can support.
- [Current results](docs/benchmarks/index.md) summarizes quality and runtime findings.
- [Language explorer](docs/benchmarks/languages/index.md) retains every per-language result.
- [Generalization](docs/benchmarks/generalization.md) reports all held-out-family findings and provenance.
- [English coverage and speed](docs/benchmarks/reference/english-coverage.md) preserves the complete ten-point quality/runtime curve.
- [Edit-cost sensitivity](docs/benchmarks/edit-cost-sensitivity.md) preserves the 234,000-observation historical campaign and its language-specific conclusions.
- [Methods and raw data](docs/benchmarks/reference/index.md) leads to protocols, CSV files, checksums, hardware, and limitations.

No single score combines reference agreement, generalization, and runtime.

<a id="dictionaries-and-language-resources"></a>
<a id="radixor-4-artifact-architecture"></a>
## Model and artifact boundaries

`radixor-models-standard` is a POM-only Java runtime aggregate of 31 maintained
defaults. `radixor-models-extended` contains the remaining active models, and
`radixor-models-filtered` is an opt-in aggregate of non-default alternatives.
`radixor-models-bom` manages versions but adds no runtime model. Python installs
the compatible 31-model `radixor-models-standard` data distribution.

For exact artifact counts, optional model selection, large-model memory
requirements, and licensing boundaries, use the maintained references:

- [Stemmer models](docs/stemmer-models.md)
- [Model selection and loading](docs/model-selection-and-loading.md)
- [Built-in languages](docs/built-in-languages.md)
- [Dictionary source format](docs/dictionary-format.md)
- [Compiled data formats](docs/data-formats.md)
- [Compatibility guarantees](docs/compatibility-and-guarantees.md)

The Java software is BSD-3-Clause licensed. Model artifacts retain their
file-applicable upstream licenses and packaged attribution; a software-source
license header on build logic does not relicense model data.

<a id="concepts-and-internals"></a>
<a id="project-philosophy"></a>
<a id="historical-note"></a>
## Project links

- [Architecture and runtime flow](docs/architecture-and-reduction.md)
- [API and integration documentation](docs/programmatic-usage.md)
- [Technology and lineage](docs/technology-lineage.md)
- [Quality and operations](docs/quality-and-operations.md)
- [Security and support](docs/trust-security-and-support.md)
- [Published CI reports](docs/reports.md)
- [Research publications](docs/scientific-results.md)
- [Contributing dictionaries](docs/contributing-dictionaries.md)

Radixor continues the Egothor/Stempel patch-command lineage with independently
versioned models, deterministic compilation, binary persistence, controlled
reduction semantics, and auditable quality and performance evidence.
