/*******************************************************************************
 * Copyright (C) 2026, Leo Galambos
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 ******************************************************************************/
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
