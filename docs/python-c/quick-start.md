# Python-C quick start

## 1. Install

```bash
python -m pip install --only-binary=:all: radixor-c
```

The dependency `radixor-models-standard` supplies the 31 compiled standard
models. Radixor-C supports CPython 3.10 through 3.14.

## 2. Stem one word

```python
from radixor_c import Stemmer

english = Stemmer("en")
print(english.stem("running"))       # run
```

Construct a stemmer once and reuse it. Scalar calls are the principal reason
to choose this C runtime.

## 3. Stem a collection

```python
words = ["running", "studies", "cars"]
print(english.stem_batch(words))
```

Batch and PyStemmer-compatible calls are available for API portability:

```python
english.stemWord("running")
english.stemWords(words)
```

`stemWord()` and `stemWords()` preserve unmatched v7 inputs. `stem()` and
`stem_batch()` return `None` for those inputs. A stored no-op returns the
token in both APIs. The [controlled v7 example](../python/fast-track.md#read-the-result-of-a-v7-lookup)
shows all three cases. With v8, inputs beyond the declared length bound raise
`ValueError`.

## 4. Load a custom compiled model

```python
custom = Stemmer(compiled="models/domain-english.rxc")
```

Radixor-C accepts a prepared [compiled Radixor model](../data-formats.md) only.
To create it, use Java or install
`radixor` in the preparation environment:

```python
import radixor

radixor.compile("domain.tsv.gz", "models/domain-english.rxc", language="en")
```

See [Data Formats](../data-formats.md) for the complete workflow.

A [v8-capable build](../snowball-tries.md#availability) uses the same `Stemmer(compiled=...)` call to open a
[Radixor v8 trie](../snowball-tries.md#python-and-python-c) produced by
the Java compiler.
