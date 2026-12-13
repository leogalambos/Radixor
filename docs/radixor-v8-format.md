# Radixor trie format v8

This specification defines the deterministic Radixor v8 trie layout
(`RXS8`). The Java, Python (PyO3), and Python-C runtimes read it without
access to the source used to construct the trie. Existing v7 files use
the Radixor v7 codec.

## Transport and primitive encoding

The file contains one RFC 1952 GZIP member. The decoder verifies the member
header, DEFLATE stream, CRC32 and ISIZE trailer. Additional members, bytes
after the trailer, and unparsed payload bytes are errors. The decoder
reads one complete file through end of stream. The public Java
`loadBinaryCompiled(InputStream)` closes its input. Python and Python-C
leave caller-supplied streams open when loading through
`CompiledTrieV8.load()`.

All payload integers are big-endian. `i32` is a signed 32-bit integer. Counts
and IDs are nonnegative except where a field explicitly permits `-1`.
`u8` and `u16` are unsigned. Boolean fields contain exactly 0 or 1. A text
field is its `i32` length followed by that many `u16` code units. This
preserves Java strings, including supplementary characters and unpaired
surrogates. No implicit character normalization occurs during decoding.

## Payload header

The header occupies the start of the uncompressed payload. Fields appear
in the order shown.

| Field | Encoding and meaning |
| --- | --- |
| Magic | Four ASCII bytes `EGTR` |
| Version | `i32` equal to 8 |
| Layout | Four ASCII bytes `RXS8` that identify this wire layout |
| Features | `i32` bit mask. Bit 0 indicates filter sections. All other bits are zero |
| Q | `i32` loop cap used by symbolic compilation |
| R | `i32` maximum original input length in UTF-16 code units |
| Key cap | `i32` maximum intermediate input-filter length, including the final trie key. At least R. The effective expansion margin is key cap minus R |
| Output cap | `i32` maximum intermediate patch and output-filter length. At least R |
| Normalization | `i32`, 0 for input as supplied. Other values are unsupported |
| Traversal | `i32`, 0 for descending UTF-16 index. Other values are unsupported |
| Node count | `i32`, at least one |
| Edge count | `i32`, sum of child slots in all node records |
| Group table count | `i32` |
| Group member count | `i32`, sum of member records in all group tables |
| Patch count | `i32` |
| Grammar digest | 32 raw bytes of SHA-256 over the source grammar bytes |
| Source revision | Text. Empty for an unversioned local source |
| Compiler revision | Text. Identifies the compiler used for the build |

A version 8 artifact defines a deterministic traversal and optional rewrite
passes. R bounds the original input length. Grammar identifiers in the
header record provenance for producers that compile a source grammar. The
decoder reads these fields as metadata. If the final result is empty, the
runtime returns the original input.

## Graph

The following sections follow the header in order.

1. **Patches.** For each patch, one text field containing a Radixor
   backward patch command. Patch identifiers are zero-based. The wire
   grammar is `Na` alone or one or more two-unit operations. Operation
   codes `I` and `R` take a literal code unit. Codes `D` and `-`
   take a count encoded as a code unit at least `a`, with value
   `operand - 'a' + 1`. No other codes are valid. The decoder checks this
   grammar before compiling a patch.
2. **Group tables.** Each table contains an `i32` group count (at least one),
   an `i32` default group ID (`-1` for no default), then an `i32` member
   count. Each member contains its character as `u16` and its group ID as
   `i32`. Characters are strictly increasing in unsigned order. Each group
   must be represented by a member or be the default. The default applies
   to any character absent from the member list.
3. **Nodes.** Each node contains a table ID (`i32`), its end-of-key action
   and its early action, then its child slots. A table ID of `-1` gives zero
   slots. Otherwise the number and order of slots follow the table's group
   IDs. Each slot contains an `i32` child ID that is less than the current
   node ID. IDs start at zero. The final node is the root and every node
   must be reachable from it. The early action, when present, ends lookup
   irrespective of the remaining key and is valid only on a node without
   child slots. A node without children must have at least one action.
4. **Filters.** If feature bit 0 is set, encode the input filter followed
   by the output filter. At least one contains a pass.
5. **Fingerprint.** The final 32 bytes contain SHA-256 over all preceding
   payload bytes. The field itself and GZIP bytes are excluded. The public
   hexadecimal representation is lowercase.

There are exactly two action records per node. An action is a tag (`u8`)
followed by an operand (`i32`).

| Tag | Operand | Semantics |
| --- | --- | --- |
| 0 | `-1` | No action |
| 1 | `-1` | Return the exact raw input immediately |
| 2 | Patch ID | Apply the referenced patch to the complete trie key |

Lookup starts at the root and first checks its early action. Without an
early action, use the end-of-key action if the key is exhausted. Otherwise,
look up the next key character in the node's group table and descend to
that group's child. A missing transition or action is an internal contract
failure for an in-domain key produced by an exact compiler. It must not be
interpreted as a successful lookup.

Trie traversal uses constant auxiliary space and allocates no per-token
objects. Measure patch and filter allocation separately and include both
in the end-to-end allocation result.

After reading the required graph and filter data, the Java reader may
pack character groups into a shared ordinal lookup and byte rows.
Packing applies to both artifact profiles. It uses the remaining reader
allocation budget and is limited to layouts whose primitive payload
fits within that of the standard lookup arrays.
For alphabets spanning distant UTF-16 values, a page directory can
address compact slices containing only the occupied ranges of each
page. This preserves the default group for every unrepresented value
while keeping each lookup constant-time.

For tag 2, the selected command must be applicable to the whole key.
`Na` is the identity command. Process other commands from the input's
end and fill the result from its end. Skip consumes and emits the
specified number of original units in order. Delete consumes without
emitting. Replacement consumes one and emits its literal. Insertion
emits its literal without consuming. Preserve any unread prefix. Before result allocation,
verify that the command consumes no more than the key length and that the
computed result length fits the output cap. Apply the output filter if
present. If the final result is empty, return the raw input. A zero-length
patch result can be handled directly because no filter pattern matches an
empty input. For tag 1, skip patch application and the output filter.
Retain the raw input independently of the trie key because an input filter
may already have run to determine the action. The encoder emits tag 1 for
a symbolically empty result.

### Trace a lookup

Consider an input filter that rewrites the raw token `X` to the key `xy`.
The original token is checked against `R`. The filtered key must fit the
key cap. Two possible actions illustrate what can happen next:

- **Return raw input.** The action returns `X` directly.
- **Apply a patch.** The backward patch `Da` deletes the last unit from
  `xy`, yielding `x` before any output filter. The result and any
  output-filter intermediate values must fit the output cap.

This trace illustrates the representations. The preceding action definitions
specify the actual execution rules. The grammar digest identifies source
bytes. The payload fingerprint validates the compiled bytes.

## Filter encoding and execution

A filter starts with an `i32` pass count. Each pass contains a mode
(`u8`, 0 for streaming or 1 for restart), a minimum input length
(`i32`), a rewrite limit (`i32`), a rule count (`i32`, at least one)
and that many ordered rules. The rewrite limit is zero in streaming mode
and positive in restart mode. A pass starts only if its input is at least
its minimum length.

Each rule contains a left context, an `i32` positive pattern length, then
one character class per pattern position, a right context, and its literal
replacement text. A context tag of 0 encodes any context, 1 encodes only the
boundary, 2 encodes a class away from the boundary, and 3 encodes a class or
the boundary. Tags 2 and 3 carry a class. A class contains a negation flag
(`u8`), an `i32` member count and strictly increasing `u16` members.

Streaming mode reads left to right. At each position, test rules in order
against the unread input. The first matching rule consumes the pattern and
appends its replacement. Without a match, copy and advance over one code
unit. Left context uses the start boundary at cursor zero. At other
cursors it uses the last unit written, or U+0000 if earlier replacements
have removed the entire output prefix. Right context uses the first unit
after the consumed pattern, or the end boundary.

Restart mode operates on the mutable word. The decoder rejects left context
tag 3 in restart mode. At cursor zero a left boundary
context may match without consuming a context unit. A left class context
can also match the unit at the cursor. In that case the pattern begins
one unit later and the matched left unit is preserved. With no left
context, the pattern begins at the cursor. The right context has the same
meaning as in streaming mode. After a match, replace the pattern and retry
at the same cursor. With no match, advance one unit. Stop at the word's
end. Check the per-pass rewrite budget before every replacement. Hitting
the budget while a rule still matches, or exceeding the applicable key or
output cap, signals an explicit failure. Any extraction of a filter from
a grammar needs a preservation and coverage proof to support an exactness
claim over the whole bounded input domain. Corpus sampling is corroboration.
In particular, filtering an isolated
replacement does not prove that the same replacement survives later
context-sensitive passes inside a word. Explore a conservative superset
of reachable keys if a precise reachability bound cannot be established.
The Java reader can index a bounded filter pass by the UTF-16 code unit
at the cursor. The index selects candidate rules in serialized order,
including rules whose negated classes match outside the index. Matching
still checks the remaining pattern and its contexts. In restart mode,
the index uses the left class at the cursor when the rule preserves that
unit. The index stores one integer mask per code unit in a bounded
absolute or relative range and takes linear time in the rules, indexed
class members, and range length to build. A single restart rule with a
literal first pattern unit can skip the unchanged prefix before its
first possible match. A prefix-only streaming pass tests the start
boundary once and can use the same candidate index when it has enough
rules to benefit.

The reader can also compile context-free, single-unit rules into direct
substitutions. A compact character array handles fixed-width replacements
over a short range. Paged lookup handles deletions, expansions, and
distant code units. A restart pass uses this representation only when
none of its replacement units can trigger a rule in that pass. This
preserves per-rewrite checks on the length of the entire rewritten word
and on the number of rewrites. A specialized substitution scans the
input once and copies only after a change. The general rule matcher
handles passes that exceed the optional representation or memory limits.

For equivalence across the entire declared input domain, the producer
must verify the graph and any extracted filters over that domain.

## Reader limits

Apply nested and cumulative checks before arrays or strings are allocated.
The decoder rejects compressed files over 64 MiB or payloads over 128 MiB.
Other limits are 2,000,000 nodes, 12,000,000 child slots, 1,000,000 group
tables, 8,000,000 group members, 2,000,000 patches, 16,384 code units per
text field, 8,000,000 total text code units, 4,096 for R and 65,536 for
either length cap. Combined filters may contain at most 128 passes,
65,536 rules, 1,000,000 class records and 8,000,000 class members.
Each restart pass is capped at 1,000,000 rewrites. All checks use widened
arithmetic. Limit total decoded allocations to 512 MiB using conservative
allocation charges for arrays and object counts before allocation. The
encoder checks the same limits and validates its finished file with the
decoder before publishing it.

For stable compiler inputs and options, the encoder emits deterministic
IDs, section order and payload bytes. Table and patch IDs follow first
use in deterministic node order. Use ascending group IDs as DFS child
order and assign node IDs on exit. Shared subtrees receive one ID. The
fingerprint and uncompressed bytes are reproducible. Compression bytes may
vary. Changes requiring different decoding or runtime semantics must have
an explicit version or required feature that older readers reject.

## Golden payload

The following hexadecimal fields are concatenated without whitespace.
The last line is the fingerprint. Wrap the complete sequence in a single
GZIP member. The example uses Q=5, R=12 and length caps of 12. It has no
filters, group tables, edges or patches. A root with two tag 1 actions
returns the original content for every in-domain input.

```text
45475452 00000008 52585338 00000000 00000005 0000000c 0000000c 0000000c
00000000 00000000 00000001 00000000 00000000 00000000 00000000
0000000000000000000000000000000000000000000000000000000000000000
00000000 00000000
ffffffff 01ffffffff 01ffffffff
7bad7772b2a648bccbd121d51adb5849a05841c84e5780b3edd91f9ee77e4a98
```
