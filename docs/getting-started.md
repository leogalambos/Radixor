# Choose a Radixor runtime

Radixor is a dictionary-trained transformation stemmer. It learns compact
word-to-stem operations from lexical evidence and applies them through a
reduced trie, allowing the runtime to generalize beyond word forms explicitly
listed in the training data. The result is deterministic multilingual stemming
with compact deployable models and independently reproducible quality and
performance measurements.

Radixor is available through three implementations. They share the standard
language catalog and interoperable [compiled Radixor models](data-formats.md),
but differ in integration surface and model-management capabilities.

## Choose by task

| I want to... | Recommended path |
|---|---|
| Stem individual tokens or batches with a prepared Python model | [Python-C first result](python-c/quick-start.md) or [compare the two Python runtimes](python/index.md) |
| Compile a text dictionary or use the richer Python pipeline API | [Python (PyO3) first result](python/fast-track.md) |
| Integrate the complete reference implementation into a JVM application | [Java fast track](fast-track.md) |
| Move from PyStemmer without changing familiar method names | [Python migration methods](python/fast-track.md#3-use-pystemmer-compatible-fallback-semantics) |
| Select a published model | [Model selection and loading](model-selection-and-loading.md) |
| Compile a source dictionary | [CLI compilation](cli-compilation.md) or [Python model compilation](python/model-compilation.md) |
| Compile a Snowball grammar or use a compiled v8 trie | [Compile a grammar into a Radixor v8 trie](snowball-tries.md) or [load a v8 trie](snowball-tries.md#load-and-stem) |
| Deploy an interoperable compiled model | [Compiled data formats](data-formats.md) |
| Evaluate measured quality and throughput | [Current benchmark results](benchmarks/index.md) and [Python runtime performance](python/performance.md) |
| Review support, security, or release policy | [Trust, security, and support](trust-security-and-support.md) |

| Implementation | Role | Best fit | Performance model | Model capabilities |
|---|---|---|---|---|
| **Java** (`org.egothor:radixor`) | Complete reference implementation | JVM applications and model development | Direct JVM calls; allocation-conscious APIs | Selectable reduction and normalization, dictionary trie construction, extension, and persistence. Loads v7 and v8 tries. The separate Java compiler builds v8 tries from Snowball grammars. |
| **Python (PyO3)** (`radixor`) | Native Python runtime with batch, compilation, and customization APIs | Python pipelines that need model compilation, rich results, or high batch throughput | Batch methods amortize the Python/native boundary | Loads compiled v7 and v8 tries, compiles dictionaries, and supports custom rules |
| **Python-C** (`radixor-c`) | Focused runtime implemented against the CPython C API | Python applications that primarily consume prepared models | Scalar and batch entry points for prepared models | Loads compiled v7 and v8 tries and stems text; it does not expose trie compilation or modification |

Java is the complete reference implementation. `radixor-c` is not a
reduced-quality stemmer: it uses the same compiled models and produces the same
stemming results. Its smaller **management API** is an intentional runtime
boundary. Both Python ports offer batch calls. Use PyO3 when the application
needs dictionary compilation or its richer pipeline API. The published
[Python speed results](python/performance.md#what-is-measured) used batches
of 100 and disabled caching. Use your own call pattern when comparing scalar
performance.

For applications that use Snowball stemming, compile the grammar in Java
and use the resulting v8 trie in any runtime. The [Snowball v8 benchmark](benchmarks/snowball-v8-all-languages.md)
compares the two Java engines on the same inputs and reports output agreement
and throughput across 39 profiles.

## Released packages and v8 availability

The **4.4.0** releases for [Java](https://central.sonatype.com/artifact/org.egothor/radixor),
[Python (PyO3)](https://pypi.org/project/radixor/) and
[Python-C](https://pypi.org/project/radixor-c/) support the standard
dictionary workflow and compiled v7 trie files.

Radixor **4.5.0** introduces the v8 reader and Java grammar compiler.
To use the feature before the release, follow the
[v8 build and loading instructions](snowball-tries.md#availability) for your
runtime. Release numbers identify software packages. The v7 and v8 labels
identify trie file formats.

<span id="supported-releases-and-versioning"></span>

## Support and versioning

Runtime and model versions have distinct compatibility boundaries. See
[Trust, security, and support](trust-security-and-support.md) for the current
support window, versioning policy, and private vulnerability-reporting channel.

## Fast track

=== "Python-C"

    ```bash
    python -m pip install radixor-c
    ```

    ```python
    from radixor_c import Stemmer

    stemmer = Stemmer("en")
    print(stemmer.stem("running"))  # run
    ```

    Continue with the [Python-C quick start](python-c/quick-start.md).

=== "Python (PyO3)"

    ```bash
    python -m pip install radixor
    ```

    ```python
    from radixor import Stemmer

    stemmer = Stemmer("en")
    print(stemmer.stem_batch(["running", "studies", "cars"]))
    ```

    Continue with the [Python quick start](python/quick-start.md).

=== "Java"

    Start with the [Java fast track](fast-track.md), then see how to
    [extend a compiled stemmer](programmatic-extending-and-persistence.md).

## Shared concepts

- [Compiled data formats](data-formats.md) explains source dictionaries, compiled tries,
  which runtime can create them, and how they move between implementations.
- [Built-in languages](built-in-languages.md) documents aliases, model IDs and defaults.
- [Python runtime performance](python/performance.md) is the shared benchmark page for
  both Python runtimes, measured over the same corpus and benchmark session.
- [Architecture](architecture.md) explains the common stemming semantics and
  runtime-specific data structures.
