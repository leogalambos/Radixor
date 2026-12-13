/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

/**
 * Immutable, thread-safe descriptive metadata from a compiled v8 trie.
 * Source and compiler revisions identify the inputs recorded by the producer.
 * Loading a trie verifies its payload fingerprint.
 *
 * @param loopLimit compile-time symbolic loop cap
 * @param maxInputLength maximum raw input length in UTF-16 code units
 * @param keyLengthCap maximum intermediate input-filter and trie-key length
 * @param outputLengthCap maximum intermediate patch and output-filter length
 * @param filtered whether the file contains one or more filter passes
 * @param nodeCount number of distinct graph nodes
 * @param edgeCount number of child slots in the graph
 * @param groupTableCount number of shared character group tables
 * @param groupMemberCount total number of explicit group memberships
 * @param patchCount number of patch table entries
 * @param grammarSha256 lowercase hexadecimal digest of the original grammar bytes
 * @param sourceRevision source revision, empty for an unversioned local source
 * @param compilerRevision compiler revision recorded by the producer
 */
public record TrieV8Metadata(
        int loopLimit,
        int maxInputLength,
        int keyLengthCap,
        int outputLengthCap,
        boolean filtered,
        int nodeCount,
        int edgeCount,
        int groupTableCount,
        int groupMemberCount,
        int patchCount,
        String grammarSha256,
        String sourceRevision,
        String compilerRevision) {
}
