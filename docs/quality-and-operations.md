# Quality and operations

This page owns the test taxonomy, deterministic-build checks, quality gates,
and routine operational verification. Benchmark results and interpretation live
under [Benchmarking](benchmarking.md); application lifecycle guidance lives in
[Java Integration Deep Dive](integration-deep-dive.md); support and security
commitments live in [Trust, Security and Support](trust-security-and-support.md).

## Engineering position

Radixor uses independently inspectable signals:

- deterministic behavior,
- reproducible compiled artifacts,
- structural test coverage,
- mutation testing,
- explicit benchmark methodology,
- minimal operational ambiguity in deployment.

The [published reports](reports.md) expose the current output of these checks;
the checks, rather than this description, are the evidence.

## Why quality discipline matters here

A stemmer can appear deceptively simple from the outside. In practice, however, correctness depends on several interacting layers:

- dictionary parsing,
- patch-command generation,
- trie construction,
- reduction semantics,
- binary persistence,
- runtime lookup behavior.

A defect in any one of these layers can produce subtle and difficult-to-detect errors, including silent ranking drift, loss of ambiguity information, reconstruction inconsistencies, or incorrect stemming outcomes under only a narrow subset of inputs.

Radixor therefore combines example-based and structural tests with mutation
testing, coverage analysis, benchmark visibility, and artifact publication.

## Determinism and reproducibility

Determinism is a foundational property of the project.

Given the same dictionary input and the same reduction settings, the build
produces:

- the same compiled trie semantics,
- the same local value ordering,
- the same observable `get()` and `getAll()` behavior,
- the same persisted binary output structure in semantic terms.

This matters for more than technical elegance. It enables:

- stable search behavior across deployments,
- reproducible build outputs,
- reliable regression analysis,
- explainable differences when a dictionary or reduction setting changes.

A deterministic system is easier to test, easier to reason about, and safer to integrate into production pipelines.

## Test strategy

The test suite separates fast safety checks, semantic coverage, integration,
compatibility, release confidence, and extended robustness work.

The recommended execution strategy is defined by the tagged test profiles in [Test taxonomy and execution filtering](test-taxonomy-and-filtering.md). In practice, teams can execute profile tasks directly:

- `./gradlew ciSmoke`: fast local/PR safety checks (`unit`, excluding `slow`; additionally excludes
  `CompileIntegrationTest` as a defensive safeguard).
- `./gradlew ciSlow`: enterprise heavy gate for all tests marked with `slow` (typically
  production dictionary and large corpus verification). This should be used for scheduled/manual
  hardening gates and not in standard release build.
- `./gradlew ciCore`: behavioral coverage of trie and frequency-trie paths (`unit` + `property` where applicable)
- `./gradlew ciIntegration`: pipeline and CLI integration path checks
- `./gradlew ciCompat`: compatibility and regression verification for persisted artifacts
- `./gradlew ciRelease`: full non-slow suite for release-confidence runs (all test tags except `slow`,
  plus explicit name-based exclusion of `CompileIntegrationTest*` and
  `StemmerPatchTrieLoaderTest$BundledDictionaryTests*` as additional guardrails)
- `./gradlew ciNightly`: extended fuzz profile for robustness hardening
- `./gradlew ci`: umbrella profile depending on smoke/core/integration/compat

## Test taxonomy and execution filtering

The full tag taxonomy and executable filter examples are documented in
[Test taxonomy and execution filtering](test-taxonomy-and-filtering.md).

### Structural coverage

High code coverage is treated as a useful signal, but not as a sufficient goal on its own. Coverage is valuable only when the covered scenarios actually pressure the implementation in meaningful ways.

In Radixor, strong coverage is expected across areas such as:

- patch encoding and application,
- mutable trie construction,
- subtree reduction,
- compiled trie lookup,
- binary serialization and deserialization,
- reconstruction from compiled state,
- dictionary parsing and CLI behavior.

### Mutation resistance

Mutation testing is especially important for this project because it helps distinguish superficial test execution from genuinely discriminating tests.

A project can report high line or branch coverage while still failing to detect semantically dangerous implementation drift. Mutation testing provides a stronger objective signal: whether the test suite actually notices meaningful behavioral changes.

For Radixor, mutation scores are an engineering signal for whether tests detect
behavioral changes in compact, branch-sensitive algorithms. They complement
coverage and targeted correctness tests; they do not by themselves establish
software quality.

### Boundary and negative-path validation

The project also benefits from extensive negative and edge-case testing, for example around:

- malformed patch commands,
- missing or corrupt binary data,
- invalid CLI arguments,
- ambiguous mappings,
- dominance-threshold edge conditions,
- reconstruction of reduced compiled tries,
- empty inputs and short words.

These cases are important because many real integration failures occur at the boundary conditions, not in the central happy path.

## Quality signals and published evidence

GitHub Pages retains the following revision-specific outputs rather than
leaving them only in transient CI logs:

- unit test results,
- coverage reports,
- mutation testing reports,
- static analysis reports,
- benchmark outputs,
- software-composition artifacts.

The canonical [Reports and published build artifacts](reports.md) inventory
links each current report, the retained historical builds, stable aliases, and
publication behavior. [Benchmarking](benchmarking.md) defines how to interpret
measured results; a report's presence alone is not a quality conclusion.

<span id="preparation-phase"></span>
<span id="runtime-phase"></span>

## Operational model

Preparation creates or refines dictionary data, compiles and validates a
reduced read-only trie, and can persist a deployable binary stemmer. Runtime
loads that artifact once, reuses it, and performs only lookup and patch
application. [Java integration deep dive](integration-deep-dive.md) owns the
complete deployment workflow, lifecycle, concurrency, observability, and
rollout checklist.

## Production posture

The production sequence is:

1. prepare or refine the lexical resource,
2. compile it offline,
3. validate the resulting artifact,
4. deploy the compiled binary,
5. load it once and reuse it.

This sequence provides:

- no runtime compilation cost,
- no repeated parsing overhead,
- clear versioning of stemming behavior,
- better reproducibility across environments,
- simpler operational diagnosis when results change.

## Auditability and dependency posture

The dependency surface, input trust boundaries, artifact checks, and limits of
checksum verification are security concerns. They are documented in
[Trust, security, and support](trust-security-and-support.md#dependency-and-artifact-trust).

## Security-minded operational guidance

Treat source dictionaries and compiled artifacts as controlled inputs. The
canonical security page explains private vulnerability reporting, hostile or
oversized input, decompression and native-memory risks, supply-chain integrity,
and the evidence expected from a controlled build.

## Performance as a quality concern

The benchmark suite makes throughput historically visible, but a timing result
is meaningful only with its workload, quality result, hardware, uncertainty,
and provenance. [Benchmarking](benchmarking.md) owns these interpretation rules
and separates reference agreement, held-out generalization, and runtime timing.

## Operational observability

Radixor is not an observability framework. The host application owns load
failure reporting, startup monitoring, throughput and memory measurements, and
any sampling of ambiguity-heavy results. These practices are part of the
[integration lifecycle](integration-deep-dive.md#operational-checklist).

## What feedback is most valuable

Report ordinary defects and documentation problems through the public channel
listed in [Trust, security, and support](trust-security-and-support.md#support-and-ordinary-defects).
Use private vulnerability reporting for security details.

## Practical summary

Radixor combines:

- strong algorithmic performance,
- deterministic behavior,
- explicit validation standards,
- transparent published quality evidence,
- low operational ambiguity,
- easy auditability of the core implementation.

The relevant quality claim is not speed alone. Measurements remain useful only
when the behavior is explainable, testable, reproducible, and tied to the
documented artifact and revision.

## Related documentation

- [Benchmarking](benchmarking.md)
- [Reports](reports.md)
- [CLI compilation](cli-compilation.md)
- [Programmatic usage](programmatic-usage.md)
