# Compile a Snowball grammar into a Radixor trie

The optional Java compiler turns a supported Snowball grammar into a
Radixor v8 trie. Build the compiler from the Radixor checkout using a
JDK and the repository's Gradle wrapper. The compiler and Radixor core
target Java 21. Regular Radixor models continue to use v7.

## Availability

Radixor **4.5.0** introduces v8 loading for Java, PyO3, and Python-C.
The **4.4.0** releases support v7. To use v8 before the 4.5.0 release,
build the compiler and loader from a checkout that includes the v8 reader.

| Task | What to use |
| --- | --- |
| Build a v8 trie | [Radixor checkout](https://github.com/leogalambos/Radixor), JDK 21 or newer, and the Java compiler below. |
| Load in Java | Build the core JAR with `./gradlew :jar` from that checkout. |
| Load in Python (PyO3) | [Build and install the PyO3 package from the checkout](python/installation.md#install-or-build-from-the-github-source-repository). |
| Load in Python-C | [Build and install the C package from the checkout](python-c/installation.md#build-from-the-repository). |

Deploy the generated v8 file with the runtime you chose. Python deployment
uses the installed native extension and the file. Java is needed in the
preparation environment to compile the grammar.

## Build a trie

Choose the compilation path before running any commands.

| Your input | Command | Scope of the output |
| --- | --- | --- |
| A published grammar with a documented profile | `compile-published` | Uses the pinned upstream grammar. Some profiles use filters qualified on the [published vocabulary and generated cases](benchmarks/data/snowball-v8-differential.tsv). |
| Your own supported stateless grammar | `compile` | Builds an unfiltered trie if exact compilation is possible within the configured bounds. |

The default profile allows five loop iterations (`Q=5`) and at most
12 UTF-16 code units in the original token (`R=12`). A filtered profile
also has lexical input conventions. For example, the filtered Arabic
profile reserves leading U+E000 as an internal marker. Unfiltered
compilation still has declared bounds.

Install the Java launcher locally from the checkout.

```sh
./gradlew :snowball:compiler:installDist
compiler=snowball/compiler/build/install/radixor-snowball/bin/radixor-snowball
```

Choose one way to provide the pinned Czech grammar. The compiler checks
the archive and grammar SHA-256 values against the
[benchmark inputs](benchmarks/snowball-v8-all-languages.md#benchmark-inputs).

=== "Download the release archive"

    ```sh
    "$compiler" compile-published --language czech --output build/snowball/czech.radixor-v8.gz
    ```

=== "Use a local release archive"

    ```sh
    "$compiler" compile-published --language czech --archive /path/to/snowball-3.2.1.tar.gz \
      --output build/snowball/czech.radixor-v8.gz
    ```

`compile-published --source` accepts a local `.sbl` file or Snowball
source checkout and checks the selected grammar against the same manifest.
To compile a custom local grammar, use `compile --input /path/to/example.sbl`
with `--output`. Record the file fingerprint, the reported
`maxInputLength` (`R`), and the `filtered` flag from `inspect`. For a
published grammar, also record the profile ID and the source revision.

```sh
"$compiler" inspect build/snowball/czech.radixor-v8.gz
```

Local `compile` emits an exact, unfiltered v8 trie when it can represent
the stateless grammar within its bounds. `compile-published` authenticates
the selected grammar. At the manifest bounds it can use the filter
pipeline for that release. The
[verification matrix](benchmarks/data/snowball-v8-differential.tsv)
records the tested profile for each grammar.

All 39 manifest grammars compiled and passed on the pinned vocabulary at
the default bounds. The verification runs used `JAVA_OPTS=-Xmx6g` and
`--time-limit 600`. The English profile uses an unfiltered trie to
preserve uppercase and literal marker characters in raw inputs.

The published filter profiles are qualified for the pinned vocabularies and
the accompanying generated cases. Use their lexical input conventions.
An arbitrary raw token can collide with an algorithm's internal marks.
For example, the filtered Arabic profile treats a leading U+E000 as an
internal prefix flag. Use the local unfiltered route for unrestricted
raw-input equivalence where it fits the compilation limits.
The default bounds are five loop iterations and 12 UTF-16 code units in the
original word. Use `--q` and `--r` to set the bounds. A larger `R` can
substantially increase the number of symbolic states and trie nodes.
`--max-states`, `--max-mdd-nodes` and `--time-limit` bound the compilation.
Check the diagnostic if a grammar cannot be compiled exactly under those
conditions. A completely deleted word becomes its original input.

The compiler publishes complete files through a sibling temporary file and
requires explicit `--overwrite` for replacement. It uses atomic replacement
where available and a recoverable backup named `.FILE.radixor-backup` on
the fallback path. If recovery is required, use `inspect` to check the
target and backup. Restore the backup if the target is missing or invalid.
Directory entries are synchronized where the platform supports directory
channels. Power-loss recovery guarantees depend on filesystem support.

## Load and stem

The same loader reads Radixor v7 and v8 tries and selects the reader
from the file header.

| Token and result | Runtime outcome | Application policy |
| --- | --- | --- |
| Within `R`, with a changed result | Returns the resulting stem when the encoded operation succeeds. | Use the stem. |
| Within `R`, with an unchanged or completely deleted result | Returns the original token. | Keep the token. |
| Beyond `R` | Java lookup raises `IllegalArgumentException`. Python and Python-C raise `ValueError`. | Reject the token or explicitly pass it through. Use the same policy for indexing and queries. |

With `R=12`, 12 ASCII characters use all 12 units. Eleven ASCII
characters followed by U+1F600 use 13 UTF-16 units. This example shows how
to count units. Each grammar defines its own input conventions.

### Java

Use the Radixor core on the Java classpath. Load the file once and
share the immutable trie.
Check `maxInputLength()` if your application needs a fallback for words
outside the compiled domain.

```java
import java.nio.file.Path;
import org.egothor.stemmer.CompiledPatchCommand;
import org.egothor.stemmer.FrequencyTrie;
import org.egothor.stemmer.StemmerPatchTrieLoader;

FrequencyTrie<CompiledPatchCommand> trie =
        StemmerPatchTrieLoader.loadBinaryCompiled(Path.of("build/snowball/czech.radixor-v8.gz"));
String word = "obcemi";
CompiledPatchCommand command = word.length() <= trie.maxInputLength() ? trie.get(word) : null;
String stem = command == null ? word : command.apply(word);
```

The example preserves words outside the declared domain as its application
policy. Radixor v8 lookups within the domain return one command that
applies to the original word, including a no-op for unchanged words.
Accordingly, `getAll()` returns one element. Dictionary graph inspection,
rebuilding and serialization operate on dictionary tries. Use the grammar
compiler to write a v8 file.

### Python and Python-C

Use `Stemmer(compiled=path)` from the installed port.

```python
from radixor import Stemmer
# With Python-C, import Stemmer from radixor_c.

stemmer = Stemmer(compiled="build/snowball/czech.radixor-v8.gz")
limit = 12  # maxInputLength returned by inspect for this file

def stem_or_keep(word: str) -> str:
    units = len(word.encode("utf-16-le", errors="surrogatepass")) // 2
    return word if units > limit else stemmer.stemWord(word)

print(stem_or_keep("obcemi"))
```

For v8 tries, `Stemmer` applies any model filters and returns
one deterministic result, and raises `ValueError` if a word exceeds
the compiled UTF-16 length bound. The lower-level
`CompiledTrieV8.load()` also accepts binary streams and exposes
`max_input_length`, the verified `fingerprint`, and immutable `metadata`.

Build Snowball tries locally with the Java compiler. The model packages
contain the v7 dictionary tries. See the [v8 specification](radixor-v8-format.md)
for the wire format and stemming behavior.

## Compare with official Java Snowball

Use the pinned source archive, official Java archive, and vocabulary listed
in the [benchmark inputs](benchmarks/snowball-v8-all-languages.md#benchmark-inputs).
The vocabulary must match the bytes identified in the [SHA-256 manifest](benchmarks/data/snowball-v8-vocabulary.sha256)
including the GZIP framing where listed.

```sh
./gradlew :snowballV8Jmh -PsnowballLanguage=czech \
  -PsnowballSourceArchive=/path/to/snowball-3.2.1.tar.gz \
  -PsnowballJavaArchive=/path/to/libstemmer_java-3.2.1.tar.gz \
  -PsnowballVocabulary=/path/to/snowball-data/czech/voc.txt
```

Use `:prepareSnowballComparison` in place of `:snowballV8Jmh` for correctness
verification alone. The comparison verifies the artifact and vocabulary
digests and checks both algorithms on the same in-domain words before
timing. It separately counts longer vocabulary entries. JMH writes the
JSON timing and allocation report under `build/snowball/comparison/`.

The comparison uses direct Java Snowball 3.2.1 with the same empty-output
policy as Radixor. One timed operation stems one word. Setup and trie loading
are outside the timing loop. Report language, input bounds, Java version,
artifact fingerprint and confidence interval with each result. A result for
one grammar is evidence for that grammar and workload.

## Use Snowball stemming in information retrieval

Generate a Radixor trie from a published Snowball grammar when the
Snowball algorithm is the right fit for your search workload. Radixor
also supports dictionary-derived tries. Evaluate either choice on the
target collection and queries if retrieval precision and recall drive
the decision.

The [39-profile Java benchmark](benchmarks/snowball-v8-all-languages.md#results)
compares both engines on the same inputs and reports the result for
each profile. Published trie profiles are checked against the matching
Snowball release at the declared length bound, with the original input
returned after a complete deletion. See the [profile limits](#build-a-trie)
for the scope of that agreement.

Build Snowball tries locally with the Java compiler from the authenticated
upstream grammar. Radixor distributes its dictionary-derived models in
v7 and keeps Snowball tries out of its model packages to simplify
distribution licensing. The common stemming loaders above accept both
formats.
