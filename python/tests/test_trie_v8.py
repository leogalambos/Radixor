###############################################################################
# Copyright (C) 2026, Leo Galambos
# All rights reserved.
#
# Redistribution and use in source and binary forms, with or without
# modification, are permitted provided that the following conditions are met:
#
# 1. Redistributions of source code must retain the above copyright notice,
#    this list of conditions and the following disclaimer.
#
# 2. Redistributions in binary form must reproduce the above copyright notice,
#    this list of conditions and the following disclaimer in the documentation
#    and/or other materials provided with the distribution.
#
# 3. Neither the name of the copyright holder nor the names of its contributors
#    may be used to endorse or promote products derived from this software
#    without specific prior written permission.
#
# THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
# AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
# IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
# ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
# LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
# CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
# SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
# INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
# CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
# ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
# POSSIBILITY OF SUCH DAMAGE.
###############################################################################
"""Exercise v8 interchange without shipping a Snowball grammar or model."""

import gzip
import hashlib
import io
import struct
from dataclasses import FrozenInstanceError

import pytest

from radixor import CompiledTrieV8, TrieV8Metadata, Stemmer


def _ints(*values):
    return struct.pack(f">{len(values)}i", *values)


def _text(value):
    encoded = value.encode("utf-16-be", "surrogatepass")
    return _ints(len(encoded) // 2) + encoded


def _action(tag, value=-1):
    return bytes([tag]) + _ints(value)


def _node(table, end, early, *children):
    return _ints(table) + end + early + _ints(*children)


def _header(features, nodes, edges, tables, members, patches, cap=12):
    return (b"EGTR" + _ints(8) + b"RXS8" + _ints(
        features, 5, 12, cap, cap, 0, 0, nodes, edges, tables, members, patches
    ) + b"\x00" * 32 + _text("fixture") + _text("fixture-compiler"))


def _class(chars):
    return b"\x00" + _ints(len(chars)) + chars.encode("utf-16-be")


def _rule(chars, replacement, left=b"\x00", right=b"\x00"):
    return left + _ints(1) + _class(chars) + right + _text(replacement)


def _filter(*passes):
    return _ints(len(passes)) + b"".join(passes)


def _pass(*rules, restart_limit=0):
    return bytes([bool(restart_limit)]) + _ints(0, restart_limit, len(rules)) + b"".join(rules)


def _archive(body):
    return gzip.compress(body + hashlib.sha256(body).digest(), mtime=0)


def _identity():
    return _header(0, 1, 0, 0, 0, 0) + _node(-1, _action(1), _action(1))


def _with_filters(before, after):
    return (_header(1, 1, 0, 0, 0, 1) + _text("Na")
            + _node(-1, _action(2, 0), _action(2, 0)) + before + after)


def test_loads_from_path_and_exposes_immutable_metadata(tmp_path):
    body = _identity()
    path = tmp_path / "model.bin"
    path.write_bytes(_archive(body))
    stemmer = CompiledTrieV8.load(path)

    assert stemmer.max_input_length == 12
    assert stemmer.fingerprint == hashlib.sha256(body).hexdigest()
    assert stemmer.metadata == TrieV8Metadata(
        5, 12, 12, 12, False, 1, 0, 0, 0, 0, "0" * 64, "fixture", "fixture-compiler"
    )
    with pytest.raises(FrozenInstanceError):
        stemmer.metadata.max_input_length = 1


def test_keeps_caller_stream_and_exact_raw_input_open():
    stream = io.BytesIO(_archive(_identity()))
    stemmer = CompiledTrieV8.load(stream)
    word = "Z\U0001f600\ud800\u0301"
    assert stemmer.stem(word) is word
    assert stemmer.stem("") == ""
    assert not stream.closed
    assert stream.read() == b""


def test_stream_byte_subclass_cannot_spoof_chunk_length():
    class Chunk(bytes):
        def __len__(self):
            return 0

        def __buffer__(self, flags):
            return memoryview(b"not the compressed archive")

    class Stream(io.BytesIO):
        def read(self, size=-1):
            return Chunk(super().read(size))

    stemmer = CompiledTrieV8.load(Stream(_archive(_identity())))
    assert stemmer.stem("word") == "word"

def test_bounds_raw_input_by_utf16_code_units():
    stemmer = CompiledTrieV8.load(io.BytesIO(_archive(_identity())))
    assert stemmer.stem("\U0001f600" * 6) == "\U0001f600" * 6
    with pytest.raises(ValueError, match="UTF-16"):
        stemmer.stem("\U0001f600" * 7)
    with pytest.raises(TypeError):
        stemmer.stem(b"word")


def test_applies_suffix_patch_and_preserves_input_if_result_is_empty():
    body = (_header(0, 3, 2, 1, 1, 1) + _text("Da")
            + _ints(2, 0, 1) + b"\x00s" + _ints(1)
            + _node(-1, _action(1), _action(1))
            + _node(-1, _action(2, 0), _action(2, 0))
            + _node(0, _action(1), _action(0), 0, 1))
    stemmer = CompiledTrieV8.load(io.BytesIO(_archive(body)))
    assert stemmer.stem("Cats") == "Cat"
    assert stemmer.stem("CAT") == "CAT"
    assert stemmer.stem("s") == "s"


def test_combines_streaming_sentinel_and_restart_with_output_pass():
    after_deletion = b"\x02" + _class("\x00")
    before = _filter(_pass(_rule("x", ""), _rule("A", "b", left=after_deletion)))
    after = _filter(_pass(_rule("b", "c"), restart_limit=1), _pass(_rule("c", "Z")))
    stemmer = CompiledTrieV8.load(io.BytesIO(_archive(_with_filters(before, after))))
    assert stemmer.metadata.filtered
    assert stemmer.stem("xA") == "Z"
    assert stemmer.stem("x") == "x"
    assert stemmer.stem("A") == "A"


def test_restarts_at_same_position_and_enforces_rewrite_limit():
    before = _filter(_pass(_rule("a", "a"), restart_limit=1))
    stemmer = CompiledTrieV8.load(
        io.BytesIO(_archive(_with_filters(before, _filter())))
    )
    with pytest.raises(RuntimeError, match="limit"):
        stemmer.stem("a")


def test_rejects_rewrite_that_exceeds_length_cap():
    before = _filter(_pass(_rule("a", "a" * 13)))
    stemmer = CompiledTrieV8.load(
        io.BytesIO(_archive(_with_filters(before, _filter())))
    )
    with pytest.raises(RuntimeError, match="length|bound"):
        stemmer.stem("a")


@pytest.mark.parametrize("damage", ["concatenated", "trailing", "truncated", "fingerprint", "crc"])
def test_rejects_damaged_container_without_closing_caller_stream(damage):
    body = _identity()
    valid = _archive(body)
    damaged = {
        "concatenated": valid + valid,
        "trailing": valid + b"\x00",
        "truncated": valid[:-1],
        "fingerprint": gzip.compress(body + b"\x00" * 32),
        "crc": valid[:-8] + bytes([valid[-8] ^ 1]) + valid[-7:],
    }[damage]
    stream = io.BytesIO(damaged)
    with pytest.raises(ValueError):
        CompiledTrieV8.load(stream)
    assert not stream.closed


@pytest.mark.parametrize("body", [
    _identity()[:-1],
    _identity() + b"\x00",
    _identity()[:4] + _ints(7) + _identity()[8:],
    _header(0, 2, 0, 0, 0, 0) + _node(-1, _action(1), _action(1)) * 2,
    _header(0, 1, 0, 0, 0, 1) + _text("Xa") + _node(-1, _action(2, 0), _action(2, 0)),
    _with_filters(_filter(), _filter()),
])
def test_rejects_invalid_structure_with_valid_fingerprint(body):
    with pytest.raises(ValueError):
        CompiledTrieV8.load(io.BytesIO(_archive(body)))


def _v7_dictionary():
    descriptor = (
        "radixor.metadata.v1\nformatVersion=7\ntraversalDirection=BACKWARD\n"
        "reductionMode=MERGE_SUBTREES_WITH_EQUIVALENT_DOMINANT_GET_RESULTS\n"
        "dominantWinnerMinPercent=75\ndominantWinnerOverSecondRatio=3\n"
        "contractUniformSubtrees=true\ndiacriticProcessingMode=AS_IS\n"
        "caseProcessingMode=AS_IS\n"
    )

    def java_text(value):
        data = value.encode("ascii")
        return struct.pack(">H", len(data)) + data

    return gzip.compress(
        b"EGTR" + _ints(7, 2, 0) + java_text(descriptor) + _ints(1) + java_text("Ra")
        + b"\x00" + _ints(1) + b"\x00s" + _ints(1, 0)
        + b"\x00" + _ints(0, 1, 0, 1),
        mtime=0,
    )


def test_stemmer_dispatches_both_versions_by_header(tmp_path):
    path = tmp_path / "model.custom"
    path.write_bytes(_v7_dictionary())
    dictionary = Stemmer(compiled=path)
    assert dictionary.stem("s") == "a"
    assert dictionary.stem("x") is None

    before = _filter(_pass(_rule("A", "B")))
    path.write_bytes(_archive(_with_filters(before, _filter())))
    snowball = Stemmer(compiled=path)
    assert snowball.stem("A") == "B"
    assert snowball.stem_batch(["A", "x"]) == ["B", "x"]
    assert snowball.stemWord(b"A") == b"B"
    assert snowball.stemWords([b"A", "x"]) == [b"B", "x"]
    assert snowball.stem_all("A") == ["B"]
    assert snowball.stem_all_batch(["A", "x"]) == [["B"], ["x"]]
    path.write_bytes(_v7_dictionary())
    snowball.maxCacheSize = 0
    assert snowball.stem("A") == "B"
    assert dictionary.stem("s") == "a"
    with pytest.raises(ValueError, match="dictionary builder"):
        snowball.to_builder()
    with pytest.raises(ValueError, match="UTF-16"):
        snowball.stem("x" * 13)


def test_stemmer_rejects_bad_v8_fingerprint(tmp_path):
    path = tmp_path / "broken.rxc"
    path.write_bytes(gzip.compress(_identity() + b"\x00" * 32))
    with pytest.raises(ValueError, match="fingerprint"):
        Stemmer(compiled=path)


def test_stemmer_rejects_v8_after_an_empty_gzip_member(tmp_path):
    path = tmp_path / "members.rxc"
    path.write_bytes(gzip.compress(b"") + _archive(_identity()))
    with pytest.raises(ValueError, match="Trailing bytes"):
        Stemmer(compiled=path)
