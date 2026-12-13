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
"""Public loading interface for native v8 tries."""

from __future__ import annotations

import hashlib
import zlib
from dataclasses import dataclass
from functools import lru_cache
from os import PathLike
from typing import BinaryIO, Iterable

from ._radixor_c import TrieV8Core

_COMPRESSED_LIMIT = 64 << 20
_PAYLOAD_LIMIT = 128 << 20
_READ_SIZE = 64 << 10
_DIGEST_SIZE = hashlib.sha256().digest_size


def _read_archive(stream: BinaryIO) -> tuple[bytes, str]:
    """Read one bounded, fingerprinted GZIP member from a binary stream."""
    decoder = zlib.decompressobj(zlib.MAX_WBITS + 16)
    payload = bytearray()
    compressed = 0
    while True:
        chunk = stream.read(_READ_SIZE)
        if not isinstance(chunk, bytes):
            raise TypeError("Radixor v8 loading requires a binary stream")
        size = bytes.__len__(chunk)
        if size == 0:
            break
        compressed += size
        if compressed > _COMPRESSED_LIMIT:
            raise ValueError("Radixor v8 compressed size limit exceeded")
        if decoder.eof:
            raise ValueError("Trailing bytes after Radixor v8 GZIP member")
        if type(chunk) is not bytes:
            # Use the same byte contents for accounting and decompression.
            chunk = bytes.__bytes__(chunk)
        try:
            payload.extend(decoder.decompress(chunk, _PAYLOAD_LIMIT + 1 - len(payload)))
        except zlib.error as exc:
            raise ValueError("Invalid Radixor v8 GZIP member") from exc
        if len(payload) > _PAYLOAD_LIMIT or decoder.unconsumed_tail:
            raise ValueError("Radixor v8 payload size limit exceeded")
        if decoder.unused_data:
            raise ValueError("Trailing bytes after Radixor v8 GZIP member")
    if not decoder.eof or len(payload) < _DIGEST_SIZE:
        raise ValueError("Truncated Radixor v8 archive")
    body = memoryview(payload)[:-_DIGEST_SIZE]
    digest = hashlib.sha256(body)
    if digest.digest() != payload[-_DIGEST_SIZE:]:
        raise ValueError("Radixor v8 payload fingerprint mismatch")
    return bytes(body), digest.hexdigest()


@dataclass(frozen=True, slots=True)
class TrieV8Metadata:
    """Immutable compilation bounds, graph sizes, and source provenance."""

    loop_limit: int
    max_input_length: int
    key_length_cap: int
    output_length_cap: int
    filtered: bool
    node_count: int
    edge_count: int
    group_table_count: int
    group_member_count: int
    patch_count: int
    grammar_sha256: str
    source_revision: str
    compiler_revision: str


@dataclass(frozen=True, slots=True, eq=False)
class CompiledTrieV8:
    """Immutable native stemmer loaded from a Radixor v8 trie."""

    _core: TrieV8Core
    metadata: TrieV8Metadata
    fingerprint: str

    @classmethod
    def load(
        cls, source: str | bytes | PathLike[str] | PathLike[bytes] | BinaryIO
    ) -> CompiledTrieV8:
        """Load a path or a caller-owned binary stream through the end of one member.

        The source can be a filesystem path or a binary stream. Files opened
        by the loader are closed. Caller-owned streams stay open.
        Malformed, truncated, or over-limit artifacts raise ValueError.
        """
        if isinstance(source, (str, bytes, PathLike)):
            with open(source, "rb") as stream:
                payload, fingerprint = _read_archive(stream)
        else:
            payload, fingerprint = _read_archive(source)
        core = TrieV8Core(payload)
        return cls(core, TrieV8Metadata(*core.metadata()), fingerprint)

    @property
    def max_input_length(self) -> int:
        """Maximum length of the original word, in UTF-16 code units."""
        return self.metadata.max_input_length

    def stem(self, word: str) -> str:
        """Stem a raw word and preserve it if the result would be empty.

        Raise ValueError for a word longer than max_input_length and
        RuntimeError if a compiled transition or rewrite cannot complete.
        """
        if not isinstance(word, str):
            raise TypeError("Radixor v8 stem() requires a string")
        if str.__len__(word) > self.max_input_length:
            raise ValueError("Radixor v8 input exceeds the UTF-16 domain")
        units = str.encode(word, "utf-16-be", "surrogatepass")
        result = self._core.stem_units(units)
        if result == units:
            return word
        return result.decode("utf-16-be", "surrogatepass")


def _load_if_v8(path: str) -> CompiledTrieV8 | None:
    """Select the v8 reader from the on-disk magic and wire version."""
    try:
        stream = open(path, "rb")
    except FileNotFoundError:
        # Without a header, leave missing-file diagnostics to the existing loader.
        return None
    with stream:
        magic = stream.read(8)
        if magic.startswith(b"\x1f\x8b"):
            stream.seek(0)
            magic = _read_gzip_prefix(stream)
        if magic != b"EGTR\x00\x00\x00\x08":
            return None
        stream.seek(0)
        return CompiledTrieV8.load(stream)


def _read_gzip_prefix(stream: BinaryIO) -> bytes:
    """Read the trie header within the compressed size limit."""
    decoder = zlib.decompressobj(zlib.MAX_WBITS + 16)
    remaining = _COMPRESSED_LIMIT
    header = bytearray()
    while len(header) < 8:
        if remaining == 0:
            raise ValueError("Radixor trie header exceeds the compressed size limit")
        chunk = stream.read(min(_READ_SIZE, remaining))
        if not chunk:
            break
        remaining -= len(chunk)
        try:
            header.extend(decoder.decompress(chunk, 8 - len(header)))
        except zlib.error as exc:
            raise ValueError("Invalid Radixor trie GZIP member") from exc
        if decoder.eof:
            if len(header) < 8 and (decoder.unused_data or stream.read(1)):
                raise ValueError("Trailing bytes after incomplete Radixor trie header")
            break
    return bytes(header)


class _TrieV8StemmerCore:
    """Expose the high-level stemming methods for a deterministic v8 model."""

    def __init__(self, stemmer: CompiledTrieV8, cache_size: int) -> None:
        self._stemmer = stemmer
        self._stem = lru_cache(maxsize=cache_size)(stemmer.stem) if cache_size else stemmer.stem

    def stem(self, word: str) -> str:
        """Stem a string with the normalization stored by the model."""
        if not isinstance(word, str):
            raise TypeError("Radixor v8 stem() requires a string")
        return self._stem(str.__str__(word))

    def stem_batch(self, words: Iterable[str]) -> list[str]:
        """Stem words in input order."""
        return [self.stem(word) for word in words]

    def stemWord(self, word: str | bytes) -> str | bytes:
        """Stem a word, retaining the str or UTF-8 bytes type."""
        if isinstance(word, bytes):
            return self.stem(bytes.decode(word, "utf-8")).encode("utf-8")
        return self.stem(word)

    def stemWords(self, words: Iterable[str | bytes]) -> list[str | bytes]:
        """Stem words in input order, retaining the type of each word."""
        return [self.stemWord(word) for word in words]

    def stem_all(self, word: str) -> list[str]:
        """Return the deterministic result as a single-element list."""
        return [self._stemmer.stem(word)]

    def stem_all_batch(self, words: Iterable[str]) -> list[list[str]]:
        """Return one deterministic result per word as lists."""
        return [self.stem_all(word) for word in words]
