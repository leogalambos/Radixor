# Python fast track

This is the shortest path from an empty Python environment to a working
Radixor stemmer. First choose the native runtime. Both installations resolve
the separate standard-model package with 31 precompiled language models.

## 1. Choose and install

=== "Python-C"

    ```bash
    python -m pip install --only-binary=:all: radixor-c
    ```

    Use this package to stem individual tokens or batches from standard or prepared models.
    It supports CPython 3.10–3.14.

=== "Python (PyO3)"

    ```bash
    python -m pip install --only-binary=:all: radixor
    ```

    Use this package when processing batches or compiling text dictionaries.
    It supports CPython 3.9 and newer.

## 2. Stem words

=== "Python-C"

    ```python
    from radixor_c import Stemmer

    stemmer = Stemmer("en")
    print(stemmer.stem("running"))
    ```

=== "Python (PyO3)"

    ```python
    from radixor import Stemmer

    stemmer = Stemmer("en")

    print(stemmer.stem("running"))
    print(stemmer.stem_batch(["running", "running"]))  # ['run', 'run']
    ```

Both examples print `run` on the first line. The PyO3 example also
prints `['run', 'run']`.

### Read the result of a v7 lookup

This small PyO3 example uses a controlled dictionary. With one family
`cat ⇥ cats` and `store_original=True`, the trie has a rewrite for
`cats` and a no-op for `cat`. Here `⇥` represents a tab.

```python
from pathlib import Path
from radixor import Stemmer

dictionary = Path("tiny-stems.tsv")
dictionary.write_text("cat\tcats\n", encoding="utf-8")
tiny = Stemmer(path=str(dictionary), backward=True, store_original=True)

print(tiny.stem_batch(["cats", "cat", "ZzZUnknown"]))  # ['cat', 'cat', None]
```

| v7 lookup outcome | Input | `stem()` | `stemWord()` |
| --- | --- | --- | --- |
| Rewrite found | `cats` | `"cat"` | `"cat"` |
| No-op found | `cat` | `"cat"` | `"cat"` |
| No patch found | `ZzZUnknown` | `None` | `"ZzZUnknown"` |

Both ports use these result conventions for v7. A batch of strings
returned by `stem_batch()` can contain `None`. If you want one string
per token, use `stemWords()`.

!!! note "A v8 length limit is a separate outcome"
    A v8 trie accepts a declared input domain. A token beyond its UTF-16
    length limit raises `ValueError` in both Python ports, including when
    called through `stemWord()`. See the [loading contract](../snowball-tries.md#load-and-stem).

## 3. Use PyStemmer-compatible fallback semantics

For a low-friction migration from PyStemmer, use the compatible method names:

```python
stemmer.stemWord("running")
stemmer.stemWords(["running"])  # ['run']
```

These methods return the original input whenever no patch command is found, so
their results are always strings rather than `None`.

With Python (PyO3), `import Stemmer` is optional and only for zero-source-change
migration when PyStemmer is absent; otherwise use
`from radixor import Stemmer`. Python-C uses `from radixor_c import Stemmer`.

## Next

- Continue with [Python (PyO3) production integration](quick-start.md) for model selection,
  batch processing, custom compiled models, and deployment guidance.
- Continue with [Python-C first result](../python-c/quick-start.md) for scalar and batch calls on prepared models.
- Use [Python (PyO3) Usage and API](usage.md) as the method reference.
- To use a Snowball grammar, [load its compiled v8 trie](../snowball-tries.md#python-and-python-c) in either Python runtime.
- Review the reproducible [Python performance results](performance.md).
