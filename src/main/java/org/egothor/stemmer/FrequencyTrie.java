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
package org.egothor.stemmer;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.egothor.stemmer.trie.CompiledNode;
import org.egothor.stemmer.trie.LocalValueSummary;
import org.egothor.stemmer.trie.MutableNode;
import org.egothor.stemmer.trie.ReducedNode;
import org.egothor.stemmer.trie.ReductionContext;
import org.egothor.stemmer.trie.ReductionSignature;

/**
 * Read-only trie mapping {@link String} keys to one or more values with
 * frequency tracking.
 *
 * <p>
 * A key may be associated with multiple values. Each value keeps the number of
 * times it was inserted during the build phase. The method {@link #get(String)}
 * returns the locally most frequent value stored at the terminal node of the
 * supplied key, while {@link #getAll(String)} returns all locally stored values
 * ordered by descending frequency.
 *
 * <p>
 * If multiple values have the same local frequency, their ordering is
 * deterministic. The preferred value is selected by the following tie-breaking
 * rules, in order:
 * <ol>
 * <li>shorter {@link String} representation wins, based on
 * {@code value.toString()}</li>
 * <li>if the lengths are equal, lexicographically lower {@link String}
 * representation wins</li>
 * <li>if the textual representations are still equal, first-seen insertion
 * order remains stable</li>
 * </ol>
 *
 * <p>
 * Values may be stored at any trie node, including internal nodes and leaf
 * nodes. Therefore, reduction and canonicalization always operate on both the
 * node-local terminal values and the structure of all descendant edges.
 * </p>
 *
 * <p>
 * Instances are immutable and safe for concurrent lookup. A
 * {@linkplain #withLookupMode(LookupMode) lookup-mode view} shares the same
 * compiled node graph and changes only which applicable node or nodes a read
 * selects. Returned arrays and collections are caller-owned or immutable.
 * </p>
 *
 * <p>
 * A compiled Radixor v8 trie supplies one patch for each key in its compiled
 * domain, regardless of lookup mode. Its grammar operates on the original
 * key, including for the normalized lookup methods. Lookups that evaluate a key
 * beyond {@link #maxInputLength()} throw {@link IllegalArgumentException}.
 * Dictionary graph serialization and {@link FrequencyTrieBuilders} graph
 * operations require a dictionary trie.
 * </p>
 *
 * @param <V> value type
 */
@SuppressWarnings({ "PMD.CyclomaticComplexity", "PMD.CouplingBetweenObjects" })
public sealed class FrequencyTrie<V> permits V8FrequencyTrie {

    /**
     * Logger of this class.
     */
    private static final Logger LOGGER = Logger.getLogger(FrequencyTrie.class.getName());

    /**
     * Domain separator used by the trie fingerprint canonical input.
     */
    private static final String FINGERPRINT_DOMAIN = "RADIXOR-FREQUENCY-TRIE-FINGERPRINT";

    /**
     * Version of the canonical fingerprint input format.
     */
    private static final int FINGERPRINT_FORMAT_VERSION = 2;

    /**
     * Root node of the compiled dictionary trie, or null for a specialized graph.
     */
    private final CompiledNode<V> root;

    /**
     * Metadata persisted together with this trie.
     */
    private final TrieMetadata metadata;

    /**
     * Lazily initialized canonical SHA-256 fingerprint bytes. Every read and write
     * is guarded by {@link #fingerprintLock}. The value is assigned only after
     * calculation succeeds, so failed initialization leaves the cache empty. The
     * internal array is never exposed directly to callers.
     */
    private byte[] fingerprintBytes;

    /**
     * Guards all access to {@link #fingerprintBytes}. Holding this lock for every
     * cache read and write safely publishes successful lazy initialization to
     * subsequent callers.
     */
    private final ReentrantLock fingerprintLock = new ReentrantLock();

    /**
     * Cached traversal direction used for key lookup.
     */
    private final WordTraversalDirection lookupTraversalDirection;

    /**
     * Whether lookups require lowercase normalization.
     */
    private final boolean lowercasesLookupKeys;

    /**
     * Whether lookups require diacritic stripping.
     */
    private final boolean removeDiacritics;

    /**
     * Shared empty array instance for empty lookup results from
     * {@link #getAll(String)}.
     */
    private final V[] emptyValues;

    /**
     * Read-time command-selection policy for the {@code get} / {@code getAll}
     * family. Never persisted; defaults to {@link LookupMode#FIRST}.
     */
    private final LookupMode lookupMode;

    /**
     * Cached {@code true} when {@link #lookupTraversalDirection} consumes keys
     * from the end (BACKWARD), used by the {@code LAST}/{@code ALL} traversals.
     */
    private final boolean backwardLookup;

    /**
     * Binary format magic header.
     */
    private static final int STREAM_MAGIC = 0x45475452;

    /**
     * Minimum supported stream version constant retained for explicit range checks.
     */
    private static final int MIN_STREAM_VERSION = 1;

    /**
     * Number of stored values for which {@link #getEntries(String)} can return an
     * empty result.
     */
    private static final int NO_VALUE_COUNT = 0;

    /**
     * Number of stored values for which {@link #getEntries(String)} can use a
     * one-item immutable list special case.
     */
    private static final int SINGLE_VALUE_COUNT = 1;

    /**
     * Binary format version.
     */
    private static final int STREAM_VERSION = 7;

    /**
     * Version where traversal-direction ordinal is persisted.
     */
    private static final int TRAVERSAL_VERSION = 2;

    /**
     * Version where compact reduction metadata is persisted.
     */
    private static final int REDUCTION_VERSION = 3;

    /**
     * Version where case-processing mode ordinal is persisted.
     */
    private static final int CASE_VERSION = 4;

    /**
     * Version where the persisted metadata switched to a text block.
     */
    private static final int TEXT_METADATA_VERSION = 5;

    /**
     * Version where contracted accepting nodes are persisted.
     */
    private static final int ACCEPTING_NODE_VERSION = 6;

    /**
     * Version where distinct values are persisted once in a stream-local table.
     */
    private static final int VALUE_TABLE_VERSION = 7;

    /**
     * Argument name for lookup keys.
     */
    private static final String ARG_KEY = "key";

    /**
     * Default dense child lookup span in code points used when materializing
     * compiled nodes without an explicit override.
     * <p>
     * Increasing this value increases the chance of direct array indexing for child
     * lookup at runtime at the cost of per-node dense table memory for compact
     * character spans.
     * </p>
     */
    public static final int DEFAULT_MAX_EXPANDED_INDEX = 512;

    /**
     * Returns the current persisted binary stream format version.
     *
     * <p>
     * This method exists so other components can construct {@link TrieMetadata}
     * instances aligned with the currently written binary format without
     * duplicating constants.
     * </p>
     *
     * @return current trie stream format version
     */
    public static int currentFormatVersion() {
        return STREAM_VERSION;
    }

    /**
     * Returns whether the supplied metadata identifies a stream format with a
     * serialized value table.
     *
     * @param metadata parsed trie metadata
     * @return {@code true} when values are stored in a stream-local table
     * @throws NullPointerException if {@code metadata} is {@code null}
     */
    /* default */ static boolean usesValueTableFormat(final TrieMetadata metadata) {
        return Objects.requireNonNull(metadata, "metadata").formatVersion() >= VALUE_TABLE_VERSION;
    }

    /**
     * Receives trie values during visitor-style lookup.
     *
     * <p>
     * Implementations are caller-owned and are not retained by the trie. Returning
     * {@code false} stops iteration after the current callback.
     * </p>
     *
     * @param <V> value type
     */
    @FunctionalInterface
    public interface EntrySink<V> {

        /**
         * Accepts one ordered local value.
         *
         * @param value stored value
         * @param count stored local occurrence count
         * @param rank  zero-based rank in deterministic local ordering
         * @return {@code true} to continue iteration, {@code false} to stop
         */
        boolean accept(V value, int count, int rank);
    }

    /**
     * Creates a new compiled trie instance.
     *
     * @param arrayFactory array factory
     * @param root         compiled root node
     * @param metadata     trie metadata describing lookup and persistence semantics
     * @throws NullPointerException if any argument is {@code null}
     */
    private FrequencyTrie(final IntFunction<V[]> arrayFactory, final CompiledNode<V> root,
            final TrieMetadata metadata) {
        this(arrayFactory, metadata, Objects.requireNonNull(root, "root"));
    }

    /**
     * Creates a trie whose immutable graph is managed by its specialized implementation.
     *
     * @param arrayFactory array factory
     * @param metadata trie metadata
     */
    /* default */ FrequencyTrie(final IntFunction<V[]> arrayFactory, final TrieMetadata metadata) {
        this(arrayFactory, metadata, null);
    }

    private FrequencyTrie(final IntFunction<V[]> arrayFactory, final TrieMetadata metadata,
            final CompiledNode<V> dictionaryRoot) {
        this.root = dictionaryRoot;
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.lookupTraversalDirection = metadata.traversalDirection();
        this.lowercasesLookupKeys = metadata.caseProcessingMode() == CaseProcessingMode.LOWERCASE_WITH_LOCALE_ROOT;
        this.removeDiacritics = metadata.diacriticProcessingMode() == DiacriticProcessingMode.REMOVE;
        this.emptyValues = arrayFactory.apply(0);
        this.lookupMode = LookupMode.FIRST;
        this.backwardLookup = this.lookupTraversalDirection == WordTraversalDirection.BACKWARD;
    }

    /**
     * Creates a lookup-policy view over an existing compiled trie, sharing its
     * immutable compiled structure and metadata.
     *
     * @param source original trie
     * @param mode   lookup policy for the new view
     */
    /* default */ FrequencyTrie(final FrequencyTrie<V> source, final LookupMode mode) {
        this.root = source.root;
        this.metadata = source.metadata;
        this.lookupTraversalDirection = source.lookupTraversalDirection;
        this.lowercasesLookupKeys = source.lowercasesLookupKeys;
        this.removeDiacritics = source.removeDiacritics;
        this.emptyValues = source.emptyValues;
        this.lookupMode = mode;
        this.backwardLookup = source.backwardLookup;
    }

    /**
     * Returns the maximum original key length covered by this trie's compilation.
     *
     * @return the bound in UTF-16 code units, or {@link Integer#MAX_VALUE} when
     *         the trie declares no limit
     */
    public int maxInputLength() {
        return Integer.MAX_VALUE;
    }

    /**
     * Returns the read-time command-selection policy of this trie.
     *
     * <p>
     * The operation is constant-time and performs no allocation.
     * </p>
     *
     * @return current lookup mode
     */
    public LookupMode lookupMode() {
        return this.lookupMode;
    }

    /**
     * Returns a view of this trie that selects commands according to {@code mode}.
     *
     * <p>
     * The returned instance shares this trie's immutable compiled structure, so
     * the operation is cheap and thread-safe. The policy is a read-time concern
     * and is never persisted (see {@link LookupMode}). Returns {@code this} when
     * the mode is unchanged.
     * </p>
     *
     * @apiNote Serializing this view writes the shared trie structure and metadata,
     *          but not {@code mode}. A subsequently loaded trie therefore starts in
     *          {@link LookupMode#FIRST}.
     *
     * @param mode command-selection policy
     * @return a trie view applying {@code mode}; returns this instance when the
     *         requested mode is already active
     * @throws NullPointerException if {@code mode} is {@code null}
     */
    public FrequencyTrie<V> withLookupMode(final LookupMode mode) {
        Objects.requireNonNull(mode, "mode");
        if (mode == this.lookupMode) {
            return this;
        }
        return new FrequencyTrie<>(this, mode);
    }

    /**
     * Creates a trie from an already compiled root.
     *
     * @param arrayFactory array factory
     * @param root         compiled root
     * @param metadata     trie metadata
     * @param <V>          value type
     * @return trie instance
     */
    /* default */ static <V> FrequencyTrie<V> fromCompiled(final IntFunction<V[]> arrayFactory,
            final CompiledNode<V> root,
            final TrieMetadata metadata) {
        return new FrequencyTrie<>(arrayFactory, root, metadata);
    }

    /**
     * Returns the preferred value selected for the supplied key under this trie's
     * {@linkplain #lookupMode() lookup mode}.
     *
     * <p>
     * If multiple values have the same local frequency, the returned value is
     * selected deterministically by shorter {@code toString()} value first, then by
     * lexicographically lower {@code toString()}, and finally by stable first-seen
     * order.
     *
     * <p>
     * The supplied key is normalized according to persisted
     * {@link TrieMetadata#caseProcessingMode()} before traversal.
     * In {@link LookupMode#ALL}, this scalar operation uses the same
     * most-specific selection as {@link LookupMode#LAST}.
     * </p>
     *
     * @param key key to resolve
     * @return most frequent value, or {@code null} if the key does not exist or no
     *         value is stored at the addressed node
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public V get(final String key) {
        Objects.requireNonNull(key, ARG_KEY);
        final String normalized = normalizeLookupKey(key);
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(normalized)
                : TrieLookup.findLast(this.root, this.backwardLookup, normalized);
        if (node == null) {
            return null;
        }
        final V[] orderedValues = node.orderedValues();
        if (orderedValues.length == 0) {
            return null;
        }
        return orderedValues[0];
    }

    /**
     * Returns the preferred value for an already-normalized key.
     *
     * <p>
     * This method bypasses {@link TrieMetadata#caseProcessingMode()} and
     * {@link TrieMetadata#diacriticProcessingMode()}. Callers must supply input
     * normalized exactly as required by this trie's metadata. It is intended for
     * hot paths where normalization is guaranteed by an upstream tokenizer or
     * benchmark corpus and repeated lookup-time normalization would be redundant.
     * </p>
     *
     * @param key already-normalized key to resolve
     * @return most frequent value, or {@code null} if the key does not exist or no
     *         value is stored at the addressed node
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public V getNormalized(final CharSequence key) {
        Objects.requireNonNull(key, ARG_KEY);
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(key)
                : TrieLookup.findLast(this.root, this.backwardLookup, key);
        if (node == null) {
            return null;
        }
        final V[] orderedValues = node.orderedValues();
        if (orderedValues.length == 0) {
            return null;
        }
        return orderedValues[0];
    }

    /**
     * Returns the preferred value for an already-normalized {@link String} key.
     *
     * <p>
     * This overload keeps high-volume string lookup on a monomorphic path and
     * avoids the {@link CharSequence} dispatch used by the general overload.
     * Callers must supply input normalized exactly as required by this trie's
     * metadata.
     * </p>
     *
     * @param key already-normalized key to resolve
     * @return most frequent value, or {@code null} if the key does not exist or no
     *         value is stored at the addressed node
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public V getNormalizedString(final String key) {
        Objects.requireNonNull(key, ARG_KEY);
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(key)
                : TrieLookup.findLast(this.root, this.backwardLookup, key);
        if (node == null) {
            return null;
        }
        final V[] orderedValues = node.orderedValues();
        if (orderedValues.length == 0) {
            return null;
        }
        return orderedValues[0];
    }

    /**
     * Returns the values selected for the supplied key under this trie's
     * {@linkplain #lookupMode() lookup mode}.
     *
     * <p>
     * If multiple values have the same local frequency, the ordering is
     * deterministic by shorter {@code toString()} value first, then by
     * lexicographically lower {@code toString()}, and finally by stable first-seen
     * order.
     *
     * <p>
     * The returned array is a defensive copy.
     * Under {@link LookupMode#ALL}, values from all applicable nodes are ordered
     * from the most-specific node to the least-specific accepting ancestor,
     * retain each node's local frequency order, and are de-duplicated by
     * {@link Object#equals(Object)}. Other modes return one selected node's values.
     * </p>
     *
     * <p>
     * The supplied key is normalized according to persisted
     * {@link TrieMetadata#caseProcessingMode()} before traversal.
     * </p>
     *
     * @param key key to resolve
     * @return all values stored at the addressed node, ordered by descending
     *         frequency; returns an empty array if the key does not exist or no
     *         value is stored at the addressed node
     * @throws NullPointerException if {@code key} is {@code null}
     */
    @SuppressWarnings("PMD.MethodReturnsInternalArray")
    public V[] getAll(final String key) {
        Objects.requireNonNull(key, ARG_KEY);
        final String normalized = normalizeLookupKey(key);
        if (this.lookupMode == LookupMode.ALL) {
            return TrieLookup.collectAllValues(
                    TrieLookup.collectPath(this.root, this.backwardLookup, normalized), this.emptyValues);
        }
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(normalized)
                : TrieLookup.findLast(this.root, this.backwardLookup, normalized);
        if (node == null) {
            return this.emptyValues;
        }
        final V[] orderedValues = node.orderedValues();
        if (orderedValues.length == 0) {
            return this.emptyValues;
        }
        return Arrays.copyOf(orderedValues, orderedValues.length);
    }

    /**
     * Returns the selected values and their occurrence counts, ordered by the same
     * rules as {@link #getAll(String)}.
     *
     * <p>
     * The returned list is aligned with the arrays returned by
     * {@link #getAll(String)} and the internal compiled count representation.
     *
     * <p>
     * The returned list is immutable.
     *
     * <p>
     * In reduction modes that merge semantically equivalent subtrees, the returned
     * counts may be aggregated across multiple original build-time nodes that were
     * reduced into the same canonical compiled node.
     * Under {@link LookupMode#ALL}, a value occurring at multiple applicable nodes
     * appears once with the count from its most-specific occurrence.
     * </p>
     *
     * @param key key to resolve
     * @return immutable ordered list of value-count entries; returns an empty list
     *         if the key does not exist or no value is stored at the addressed node
     * @throws NullPointerException if {@code key} is {@code null}
     */
    public List<ValueCount<V>> getEntries(final String key) {
        Objects.requireNonNull(key, ARG_KEY);
        final String normalized = normalizeLookupKey(key);
        if (this.lookupMode == LookupMode.ALL) {
            return TrieLookup.collectAllEntries(
                    TrieLookup.collectPath(this.root, this.backwardLookup, normalized));
        }
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(normalized)
                : TrieLookup.findLast(this.root, this.backwardLookup, normalized);
        if (node == null) {
            return List.of();
        }

        final V[] orderedValues = node.orderedValues();
        final int valueCount = orderedValues.length;
        if (valueCount == NO_VALUE_COUNT) {
            return List.of();
        }

        if (valueCount == SINGLE_VALUE_COUNT) {
            return List.of(new ValueCount<>(orderedValues[0], node.orderedCounts()[0]));
        }

        final int[] orderedCounts = node.orderedCounts();
        final List<ValueCount<V>> entries = new ArrayList<>(valueCount);
        for (int index = 0; index < valueCount; index++) {
            entries.add(new ValueCount<>(orderedValues[index], orderedCounts[index]));
        }
        return Collections.unmodifiableList(entries);
    }

    /**
     * Visits all values stored at the node addressed by an already-normalized
     * {@code char[]} key slice.
     *
     * <p>
     * This method bypasses {@link TrieMetadata#caseProcessingMode()} and
     * {@link TrieMetadata#diacriticProcessingMode()}. The caller must provide input
     * normalized exactly as required by this trie's metadata. The trie is immutable
     * and thread-safe for concurrent reads; the supplied sink is caller-owned and
     * is not retained.
     * </p>
     *
     * @param key        normalized key storage
     * @param offset     first character offset
     * @param length     number of characters to read
     * @param sink       value sink
     * @param maxResults maximum number of results to visit
     * @return number of visited values
     * @throws NullPointerException      if {@code key} or {@code sink} is
     *                                   {@code null}
     * @throws IndexOutOfBoundsException if the key slice is invalid
     * @throws IllegalArgumentException  if {@code maxResults} is negative
     */
    public int getAllNormalized(final char[] key, final int offset, final int length, final EntrySink<? super V> sink,
            final int maxResults) {
        Objects.requireNonNull(key, ARG_KEY);
        Objects.requireNonNull(sink, "sink");
        Objects.checkFromIndexSize(offset, length, key.length);
        validateMaxResults(maxResults);
        if (maxResults == 0) {
            return 0;
        }
        if (this.lookupMode == LookupMode.ALL) {
            return TrieLookup.visitNodes(
                    TrieLookup.collectPath(this.root, this.backwardLookup, CharBuffer.wrap(key, offset, length)),
                    sink, maxResults);
        }
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(key, offset, length)
                : TrieLookup.findLast(this.root, this.backwardLookup, key, offset, length);
        return visitNode(node, sink, maxResults);
    }

    /**
     * Visits all values stored at the node addressed by an already-normalized
     * character sequence.
     *
     * @param key        normalized key
     * @param sink       value sink
     * @param maxResults maximum number of results to visit
     * @return number of visited values
     * @throws NullPointerException     if {@code key} or {@code sink} is
     *                                  {@code null}
     * @throws IllegalArgumentException if {@code maxResults} is negative
     * @see #getAllNormalized(char[], int, int, EntrySink, int)
     */
    public int getAllNormalized(final CharSequence key, final EntrySink<? super V> sink, final int maxResults) {
        Objects.requireNonNull(key, ARG_KEY);
        Objects.requireNonNull(sink, "sink");
        validateMaxResults(maxResults);
        if (maxResults == 0) {
            return 0;
        }
        if (this.lookupMode == LookupMode.ALL) {
            return TrieLookup.visitNodes(
                    TrieLookup.collectPath(this.root, this.backwardLookup, key), sink, maxResults);
        }
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(key)
                : TrieLookup.findLast(this.root, this.backwardLookup, key);
        return visitNode(node, sink, maxResults);
    }

    /**
     * Visits the first value stored at the node addressed by an already-normalized
     * {@code char[]} key slice.
     *
     * @param key    normalized key storage
     * @param offset first character offset
     * @param length number of characters to read
     * @param sink   value sink
     * @return {@code true} when a value was visited, otherwise {@code false}
     * @see #getAllNormalized(char[], int, int, EntrySink, int)
     */
    public boolean getFirstNormalized(final char[] key, final int offset, final int length,
            final EntrySink<? super V> sink) {
        return getAllNormalized(key, offset, length, sink, 1) == 1;
    }

    /**
     * Visits the first value stored at the node addressed by an already-normalized
     * character sequence.
     *
     * @param key  normalized key
     * @param sink value sink
     * @return {@code true} when a value was visited, otherwise {@code false}
     * @see #getAllNormalized(CharSequence, EntrySink, int)
     */
    public boolean getFirstNormalized(final CharSequence key, final EntrySink<? super V> sink) {
        return getAllNormalized(key, sink, 1) == 1;
    }

    /**
     * Visits all values stored at the node addressed by the supplied key, applying
     * metadata-driven lookup normalization when required.
     *
     * <p>
     * This method preserves the same lookup normalization semantics as
     * {@link #getAll(String)}. It may allocate when metadata requires lowercase or
     * diacritic normalization.
     * </p>
     *
     * @param key        key to resolve
     * @param sink       value sink
     * @param maxResults maximum number of results to visit
     * @return number of visited values
     */
    public int getAll(final CharSequence key, final EntrySink<? super V> sink, final int maxResults) {
        Objects.requireNonNull(key, ARG_KEY);
        Objects.requireNonNull(sink, "sink");
        validateMaxResults(maxResults);
        if (maxResults == 0) {
            return 0;
        }
        final CharSequence normalized = normalizeLookupKey(key);
        if (this.lookupMode == LookupMode.ALL) {
            return TrieLookup.visitNodes(
                    TrieLookup.collectPath(this.root, this.backwardLookup, normalized), sink, maxResults);
        }
        final CompiledNode<V> node = this.lookupMode == LookupMode.FIRST
                ? findNode(normalized)
                : TrieLookup.findLast(this.root, this.backwardLookup, normalized);
        return visitNode(node, sink, maxResults);
    }

    /**
     * Visits the first value stored at the node addressed by the supplied key,
     * applying metadata-driven lookup normalization when required.
     *
     * @param key  key to resolve
     * @param sink value sink
     * @return {@code true} when a value was visited, otherwise {@code false}
     * @see #getAll(CharSequence, EntrySink, int)
     */
    public boolean getFirst(final CharSequence key, final EntrySink<? super V> sink) {
        return getAll(key, sink, 1) == 1;
    }

    /**
     * Returns the logical key traversal direction used by this trie.
     *
     * <p>
     * The same direction must be used when reconstructing mutable builders or when
     * applying patch commands that were generated against keys stored in this trie.
     * </p>
     *
     * @return logical key traversal direction
     */
    public WordTraversalDirection traversalDirection() {
        return this.metadata.traversalDirection();
    }

    /**
     * Returns immutable persisted metadata associated with this trie.
     *
     * @return trie metadata
     */
    public TrieMetadata metadata() {
        return this.metadata;
    }

    /**
     * Returns the deterministic SHA-256 fingerprint of this trie.
     *
     * <p>
     * The fingerprint is a canonical model identity, not a Java object identity. It
     * includes a fingerprint-domain marker, the fingerprint input format version,
     * persisted metadata, and the complete compiled-node structure reachable from
     * the root, including edges, child references, local values, and local counts.
     * </p>
     *
     * <p>
     * The returned value is stable across JVM runs for equivalent trie content and
     * metadata. It does not include object identity, memory layout, runtime cache
     * state, absolute file paths, timestamps, or other process-local state.
     * </p>
     *
     * <p>
     * The fingerprint is calculated on first request and reused by later
     * fingerprint accessors.
     * </p>
     *
     * @return 64-character lowercase hexadecimal SHA-256 fingerprint
     */
    public String getFingerprint() {
        return toLowerHex(fingerprintBytes());
    }

    /**
     * Returns a defensive copy of the raw SHA-256 fingerprint bytes.
     *
     * <p>
     * The returned array has length {@code 32}. Mutating it does not affect this
     * trie.
     * </p>
     *
     * <p>
     * The fingerprint is calculated on first request and reused by later
     * fingerprint accessors.
     * </p>
     *
     * @return defensive copy of the 32-byte SHA-256 fingerprint
     */
    public byte[] copyFingerprintBytes() {
        final byte[] localFingerprintBytes = fingerprintBytes();
        return Arrays.copyOf(localFingerprintBytes, localFingerprintBytes.length);
    }

    /**
     * Returns the cached raw SHA-256 fingerprint bytes, computing them on the first
     * request.
     *
     * <p>
     * Access to the cache is guarded by {@link #fingerprintLock}. Because every read
     * and write of the cache occurs while holding the same lock, successful
     * initialization is safely published to all subsequent callers. If calculation
     * fails, no value is cached and a later call may retry.
     * </p>
     *
     * @return internal cached raw SHA-256 fingerprint bytes
     */
    private byte[] fingerprintBytes() {
        this.fingerprintLock.lock();
        try {
            byte[] localFingerprintBytes = this.fingerprintBytes;
            if (localFingerprintBytes == null) {
                localFingerprintBytes = computeFingerprintBytes(this.root, this.metadata);
                this.fingerprintBytes = localFingerprintBytes;
            }
            return localFingerprintBytes;
        } finally {
            this.fingerprintLock.unlock();
        }
    }

    private static <V> byte[] computeFingerprintBytes(final CompiledNode<V> root, final TrieMetadata metadata) {
        final MessageDigest messageDigest = newSha256Digest();
        updateUtf8(messageDigest, FINGERPRINT_DOMAIN);
        updateInt(messageDigest, FINGERPRINT_FORMAT_VERSION);
        updateUtf8(messageDigest, metadata.toTextBlock());

        final Map<CompiledNode<V>, Integer> nodeIds = new IdentityHashMap<>();
        final List<CompiledNode<V>> orderedNodes = new ArrayList<>();
        assignNodeIds(root, nodeIds, orderedNodes);

        updateInt(messageDigest, nodeIds.get(root));
        updateInt(messageDigest, orderedNodes.size());
        for (CompiledNode<V> node : orderedNodes) {
            updateNodeFingerprint(messageDigest, node, nodeIds);
        }
        return messageDigest.digest();
    }

    /**
     * Returns the root node mainly for diagnostics and tests within the package.
     *
     * @return compiled root node
     */
    /* default */ CompiledNode<V> root() {
        return this.root;
    }

    /**
     * Writes this compiled trie to the supplied output stream.
     *
     * <p>
     * The binary format is versioned and preserves canonical shared compiled nodes,
     * therefore the serialized representation remains compact even for tries
     * reduced by subtree merging.
     *
     * <p>
     * The supplied codec is responsible for persisting individual values of type
     * {@code V}.
     *
     * @param outputStream target output stream
     * @param valueCodec   codec used to write values
     * @throws NullPointerException if any argument is {@code null}
     * @throws IOException          if writing fails or this is a Radixor v8 trie
     */
    public void writeTo(final OutputStream outputStream, final ValueStreamCodec<V> valueCodec) throws IOException {
        Objects.requireNonNull(outputStream, "outputStream");
        Objects.requireNonNull(valueCodec, "valueCodec");

        final DataOutputStream dataOutput; // NOPMD
        if (outputStream instanceof DataOutputStream) {
            dataOutput = (DataOutputStream) outputStream;
        } else {
            dataOutput = new DataOutputStream(outputStream);
        }

        final Map<CompiledNode<V>, Integer> nodeIds = new IdentityHashMap<>();
        final List<CompiledNode<V>> orderedNodes = new ArrayList<>();
        assignNodeIds(this.root, nodeIds, orderedNodes);
        final Map<V, Integer> valueIds = new LinkedHashMap<>();
        final List<V> distinctValues = new ArrayList<>();
        collectDistinctValues(orderedNodes, valueIds, distinctValues);

        if (LOGGER.isLoggable(Level.FINE)) {
            LOGGER.log(Level.FINE, "Writing compiled trie with {0} canonical nodes.", orderedNodes.size());
        }

        dataOutput.writeInt(STREAM_MAGIC);
        dataOutput.writeInt(STREAM_VERSION);
        dataOutput.writeInt(orderedNodes.size());
        dataOutput.writeInt(nodeIds.get(this.root));
        writeMetadata(dataOutput, metadataForCurrentStream(this.metadata));
        writeValueTable(dataOutput, valueCodec, distinctValues);

        for (int nodeId = 0; nodeId < orderedNodes.size(); nodeId++) {
            writeNode(dataOutput, orderedNodes.get(nodeId), nodeId, nodeIds, valueIds);
        }

        dataOutput.flush();
    }

    /**
     * Reads a compiled trie from the supplied input stream.
     *
     * <p>
     * The caller must provide the same value codec semantics that were used during
     * persistence as well as the array factory required for typed result arrays.
     *
     * @param inputStream  source input stream
     * @param arrayFactory factory used to create typed arrays
     * @param valueCodec   codec used to read values
     * @param <V>          value type
     * @return deserialized compiled trie
     * @throws NullPointerException if any argument is {@code null}
     * @throws IOException          if reading fails or the binary format is invalid
     */
    public static <V> FrequencyTrie<V> readFrom(final InputStream inputStream, final IntFunction<V[]> arrayFactory,
            final ValueStreamCodec<V> valueCodec) throws IOException {
        return readFrom(inputStream, arrayFactory, valueCodec, -1);
    }

    /**
     * Reads a compiled trie from the supplied input stream, optionally overriding
     * dense child-index span configuration.
     * <p>
     * This setting is applied only while materializing the in-memory compiled
     * representation during load. It is not serialized in {@link TrieMetadata}, so
     * each load can independently choose its own runtime lookup trade-off.
     * </p>
     *
     * @param inputStream      source input stream
     * @param arrayFactory     array factory used to create typed arrays
     * @param valueCodec       codec used to read values
     * @param maxExpandedIndex dense lookup span override; zero disables dense
     *                         lookup, negative values use
     *                         {@link #DEFAULT_MAX_EXPANDED_INDEX}
     * @param <V>              value type
     * @return deserialized compiled trie
     * @throws NullPointerException if any argument is {@code null}
     * @throws IOException          if reading fails or the binary format is invalid
     */
    public static <V> FrequencyTrie<V> readFrom(final InputStream inputStream, final IntFunction<V[]> arrayFactory,
            final ValueStreamCodec<V> valueCodec, final int maxExpandedIndex) throws IOException {
        Objects.requireNonNull(valueCodec, "valueCodec");
        return readFromWithMetadata(inputStream, arrayFactory,
                (dataInput, metadata) -> valueCodec.read(dataInput), maxExpandedIndex);
    }

    /**
     * Reads a compiled trie while allowing value decoding to use already parsed
     * trie metadata.
     *
     * <p>
     * This package-private path materializes the requested final value type during
     * the normal graph read. It does not expose reader state or construct an
     * intermediate trie with a different value type.
     * </p>
     *
     * @param inputStream      source input stream
     * @param arrayFactory     factory used to create typed value arrays
     * @param valueReader      metadata-aware value reader
     * @param maxExpandedIndex dense lookup span override; zero disables dense
     *                         lookup, negative values use
     *                         {@link #DEFAULT_MAX_EXPANDED_INDEX}
     * @param <V>              final value type
     * @return deserialized compiled trie containing values returned by
     *         {@code valueReader}
     * @throws NullPointerException if any argument is {@code null}
     * @throws IOException          if reading fails or the binary format is invalid
     */
    /* default */ static <V> FrequencyTrie<V> readFromWithMetadata(final InputStream inputStream,
            final IntFunction<V[]> arrayFactory, final MetadataValueStreamReader<V> valueReader,
            final int maxExpandedIndex) throws IOException {
        return CompiledTrieReader.read(inputStream, arrayFactory, valueReader, maxExpandedIndex);
    }

    /**
     * Writes persisted trie metadata.
     *
     * @param dataOutput output stream
     * @param metadata   metadata to serialize
     * @throws IOException if writing fails
     */
    private static void writeMetadata(final DataOutputStream dataOutput, final TrieMetadata metadata)
            throws IOException {
        dataOutput.writeUTF(metadata.toTextBlock());
    }

    /**
     * Creates metadata aligned with the stream version emitted by the current
     * writer.
     *
     * <p>
     * The returned metadata preserves every semantic setting from the trie while
     * reporting the current binary format version. The immutable metadata stored by
     * the trie is not modified.
     * </p>
     *
     * @param metadata source trie metadata
     * @return metadata aligned with {@link #STREAM_VERSION}
     */
    private static TrieMetadata metadataForCurrentStream(final TrieMetadata metadata) {
        return new TrieMetadata(STREAM_VERSION, metadata.traversalDirection(), metadata.reductionSettings(),
                metadata.diacriticProcessingMode(), metadata.caseProcessingMode());
    }

    /**
     * Returns the number of canonical compiled nodes reachable from the root.
     *
     * <p>
     * The returned value reflects the size of the final reduced immutable trie, not
     * the number of mutable build-time nodes inserted before reduction. Shared
     * canonical subtrees are counted only once.
     *
     * @return number of canonical compiled nodes in this trie
     */
    public int size() {
        final Map<CompiledNode<V>, Integer> nodeIds = new IdentityHashMap<>();
        final List<CompiledNode<V>> orderedNodes = new ArrayList<>();
        assignNodeIds(this.root, nodeIds, orderedNodes);
        return orderedNodes.size();
    }

    /**
     * Assigns deterministic identifiers to all canonical compiled nodes reachable
     * from the supplied root.
     *
     * @param node         current node
     * @param nodeIds      assigned node identifiers
     * @param orderedNodes ordered nodes in identifier order
     */
    private static <V> void assignNodeIds(final CompiledNode<V> node, final Map<CompiledNode<V>, Integer> nodeIds,
            final List<CompiledNode<V>> orderedNodes) {
        if (nodeIds.containsKey(node)) {
            return;
        }

        final int nodeId = orderedNodes.size();
        nodeIds.put(node, nodeId);
        orderedNodes.add(node);

        for (CompiledNode<V> child : node.children()) {
            assignNodeIds(child, nodeIds, orderedNodes);
        }
    }

    /**
     * Collects the deterministic equality-based value table for serialization.
     *
     * <p>
     * Nodes are visited in canonical node-identifier order and values are visited
     * in their existing node-local order. The first occurrence according to
     * {@link Object#equals(Object)} and {@link Object#hashCode()} assigns the table
     * index.
     * </p>
     *
     * @param orderedNodes   canonical nodes in identifier order
     * @param valueIds       destination mapping from values to table indexes
     * @param distinctValues destination values in table-index order
     * @param <V>            value type
     */
    private static <V> void collectDistinctValues(final List<CompiledNode<V>> orderedNodes,
            final Map<V, Integer> valueIds, final List<V> distinctValues) {
        for (CompiledNode<V> node : orderedNodes) {
            for (V value : node.orderedValues()) {
                if (!valueIds.containsKey(value)) {
                    final int valueId = distinctValues.size();
                    valueIds.put(value, valueId);
                    distinctValues.add(value);
                }
            }
        }
    }

    /**
     * Writes every distinct value exactly once in table-index order.
     *
     * @param dataOutput     output stream
     * @param valueCodec     codec responsible for value encoding
     * @param distinctValues distinct values in deterministic table order
     * @param <V>            value type
     * @throws IOException if writing the table fails
     */
    private static <V> void writeValueTable(final DataOutputStream dataOutput, final ValueStreamCodec<V> valueCodec,
            final List<V> distinctValues) throws IOException {
        dataOutput.writeInt(distinctValues.size());
        for (V value : distinctValues) {
            valueCodec.write(dataOutput, value);
        }
    }

    /**
     * Writes one compiled node using stream-local value-table indexes.
     *
     * @param dataOutput output
     * @param node       node to write
     * @param nodeId     canonical identifier of {@code node}
     * @param nodeIds    node identifiers
     * @param valueIds   value-table indexes
     * @param <V>        value type
     * @throws IOException if writing fails
     */
    private static <V> void writeNode(final DataOutputStream dataOutput, final CompiledNode<V> node, final int nodeId,
            final Map<CompiledNode<V>, Integer> nodeIds, final Map<V, Integer> valueIds) throws IOException {
        dataOutput.writeBoolean(node.acceptsRemainingInput());
        dataOutput.writeInt(node.edgeLabels().length);
        for (int index = 0; index < node.edgeLabels().length; index++) {
            dataOutput.writeChar(node.edgeLabels()[index]);
            final Integer childNodeId = nodeIds.get(node.children()[index]);
            if (childNodeId == null) {
                throw new IOException("Missing child node identifier during serialization.");
            }
            dataOutput.writeInt(childNodeId);
        }

        dataOutput.writeInt(node.orderedValues().length);
        for (int index = 0; index < node.orderedValues().length; index++) {
            final V value = node.orderedValues()[index];
            final Integer valueId = valueIds.get(value);
            if (valueId == null) {
                final String valueContext = value == null ? "null"
                        : value.getClass().getName() + '[' + value + ']';
                throw new IOException("Missing value table index at canonical node " + nodeId + ", local value "
                        + index + ": " + valueContext);
            }
            dataOutput.writeInt(valueId);
            dataOutput.writeInt(node.orderedCounts()[index]);
        }
    }

    private static MessageDigest newSha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 digest is not available.", exception);
        }
    }

    private static <V> void updateNodeFingerprint(final MessageDigest messageDigest, final CompiledNode<V> node,
            final Map<CompiledNode<V>, Integer> nodeIds) {
        final char[] edgeLabels = node.edgeLabels();
        final CompiledNode<V>[] children = node.children();
        final V[] values = node.orderedValues();
        final int[] counts = node.orderedCounts();

        updateInt(messageDigest, node.acceptsRemainingInput() ? 1 : 0);
        updateInt(messageDigest, edgeLabels.length);
        for (char edgeLabel : edgeLabels) {
            updateInt(messageDigest, edgeLabel);
        }
        for (CompiledNode<V> child : children) {
            final Integer childNodeId = nodeIds.get(child);
            if (childNodeId == null) {
                throw new IllegalStateException("Missing child node identifier during trie fingerprinting.");
            }
            updateInt(messageDigest, childNodeId);
        }

        updateInt(messageDigest, values.length);
        for (V value : values) {
            updateUtf8(messageDigest, String.valueOf(value));
        }
        for (int count : counts) {
            updateInt(messageDigest, count);
        }
    }

    private static void updateUtf8(final MessageDigest messageDigest, final String value) {
        final byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        updateInt(messageDigest, encoded.length);
        messageDigest.update(encoded);
    }

    private static void updateInt(final MessageDigest messageDigest, final int value) {
        messageDigest.update((byte) (value >>> 24));
        messageDigest.update((byte) (value >>> 16));
        messageDigest.update((byte) (value >>> 8));
        messageDigest.update((byte) value);
    }

    private static String toLowerHex(final byte[] digest) {
        final StringBuilder builder = new StringBuilder(digest.length * 2);
        for (byte item : digest) {
            builder.append(Character.forDigit((item >>> 4) & 0x0F, 16)).append(Character.forDigit(item & 0x0F, 16));
        }
        return builder.toString();
    }

    /**
     * Internal helper that materializes serialized trie data.
     *
     * <p>
     * Moving reader complexity into this helper keeps the public-facing class from
     * accumulating excessive class-level cyclomatic complexity while preserving the
     * same binary compatibility contract.
     * </p>
     */
    private static final class CompiledTrieReader {

        private static <V> FrequencyTrie<V> read(final InputStream inputStream, final IntFunction<V[]> arrayFactory,
                final MetadataValueStreamReader<V> valueReader, final int maxExpandedIndex) throws IOException {
            Objects.requireNonNull(inputStream, "inputStream");
            Objects.requireNonNull(arrayFactory, "arrayFactory");
            Objects.requireNonNull(valueReader, "valueReader");
            if (maxExpandedIndex < -1) {
                throw new IllegalArgumentException("maxExpandedIndex must be >= -1.");
            }

            final DataInputStream dataInput = wrapInputStream(inputStream);
            final int magic = dataInput.readInt();
            if (magic != STREAM_MAGIC) {
                throw new IOException("Unsupported trie stream header: " + Integer.toHexString(magic));
            }

            final int version = dataInput.readInt();
            if (version < MIN_STREAM_VERSION || version > STREAM_VERSION) {
                throw new IOException("Unsupported trie stream version: " + version);
            }

            final int nodeCount = dataInput.readInt();
            if (nodeCount < 0) {
                throw new IOException("Negative node count: " + nodeCount);
            }

            final int rootNodeId = dataInput.readInt();
            if (rootNodeId < 0 || rootNodeId >= nodeCount) {
                throw new IOException("Invalid root node id: " + rootNodeId);
            }

            final TrieMetadata sourceMetadata = readMetadata(dataInput, version);
            final V[] valueTable = version >= VALUE_TABLE_VERSION
                    ? readValueTable(dataInput, arrayFactory, valueReader, sourceMetadata)
                    : null;
            final int effectiveMaxExpandedIndex = maxExpandedIndex >= 0 ? maxExpandedIndex : DEFAULT_MAX_EXPANDED_INDEX;
            final CompiledNode<V>[] nodes = readNodes(dataInput, arrayFactory, valueReader, sourceMetadata, valueTable,
                    nodeCount, effectiveMaxExpandedIndex, version);
            final CompiledNode<V> rootNode = nodes[rootNodeId];

            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.log(Level.FINE, "Read compiled trie with {0} canonical nodes.", nodeCount);
            }

            return new FrequencyTrie<>(arrayFactory, rootNode, sourceMetadata);
        }

        /**
         * Reads the temporary stream-local value table.
         *
         * <p>
         * Each serialized value is decoded exactly once. The returned array is used
         * only while materializing node value arrays and is not retained by the
         * resulting trie.
         * </p>
         *
         * @param dataInput    input stream
         * @param arrayFactory typed-array factory
         * @param valueReader  metadata-aware value reader
         * @param metadata     parsed trie metadata
         * @param <V>          value type
         * @return decoded values in table-index order
         * @throws IOException if the count is negative or value decoding fails
         */
        private static <V> V[] readValueTable(final DataInputStream dataInput, final IntFunction<V[]> arrayFactory,
                final MetadataValueStreamReader<V> valueReader, final TrieMetadata metadata) throws IOException {
            final int distinctValueCount = dataInput.readInt();
            if (distinctValueCount < 0) {
                throw new IOException("Negative distinct value count: " + distinctValueCount);
            }

            final V[] valueTable = arrayFactory.apply(distinctValueCount);
            for (int valueIndex = 0; valueIndex < distinctValueCount; valueIndex++) {
                valueTable[valueIndex] = valueReader.read(dataInput, metadata);
            }
            return valueTable;
        }

        private static DataInputStream wrapInputStream(final InputStream inputStream) {
            return inputStream instanceof DataInputStream ? (DataInputStream) inputStream
                    : new DataInputStream(inputStream);
        }

        private static TrieMetadata readMetadata(final DataInputStream dataInput, final int version)
                throws IOException {
            if (version >= TEXT_METADATA_VERSION) {
                return readTextMetadata(dataInput, version);
            }

            final WordTraversalDirection traversalDirection = readTraversalDirection(dataInput, version);
            if (version < REDUCTION_VERSION) {
                return TrieMetadata.legacy(version, traversalDirection);
            }

            final ReductionSettings reductionSettings = readReductionSettings(dataInput);
            final DiacriticProcessingMode diacriticProcessingMode = readEnumByOrdinal(dataInput,
                    DiacriticProcessingMode.values(), "diacritic processing mode");
            final CaseProcessingMode caseProcessingMode = version >= CASE_VERSION ? readCaseProcessingMode(dataInput)
                    : CaseProcessingMode.LOWERCASE_WITH_LOCALE_ROOT;
            return new TrieMetadata(version, traversalDirection, reductionSettings, diacriticProcessingMode,
                    caseProcessingMode);
        }

        private static TrieMetadata readTextMetadata(final DataInputStream dataInput, final int version)
                throws IOException {
            try {
                return TrieMetadata.fromTextBlock(version, dataInput.readUTF());
            } catch (IllegalArgumentException exception) {
                throw new IOException("Invalid metadata block.", exception);
            }
        }

        private static WordTraversalDirection readTraversalDirection(final DataInputStream dataInput, final int version)
                throws IOException {
            if (version < TRAVERSAL_VERSION) {
                return WordTraversalDirection.BACKWARD;
            }
            return readEnumByOrdinal(dataInput, WordTraversalDirection.values(), "traversal direction");
        }

        private static ReductionSettings readReductionSettings(final DataInputStream dataInput) throws IOException {
            final ReductionMode reductionMode = readEnumByOrdinal(dataInput, ReductionMode.values(), "reduction mode");
            final int dominantWinnerMinPercent = dataInput.readInt();
            final int dominantWinnerOverSecondRatio = dataInput.readInt(); // NOPMD
            return new ReductionSettings(reductionMode, dominantWinnerMinPercent, dominantWinnerOverSecondRatio);
        }

        private static CaseProcessingMode readCaseProcessingMode(final DataInputStream dataInput) throws IOException {
            return readEnumByOrdinal(dataInput, CaseProcessingMode.values(), "case processing mode");
        }

        private static <E extends Enum<E>> E readEnumByOrdinal(final DataInputStream dataInput, final E[] values,
                final String name) throws IOException {
            final int ordinal = dataInput.readInt();
            if (ordinal < 0 || ordinal >= values.length) {
                throw new IOException("Invalid " + name + " ordinal: " + ordinal);
            }
            return values[ordinal];
        }

        private static <V> CompiledNode<V>[] readNodes(final DataInputStream dataInput,
                final IntFunction<V[]> arrayFactory, final MetadataValueStreamReader<V> valueReader,
                final TrieMetadata metadata, final V[] valueTable, final int nodeCount, final int maxExpandedIndex,
                final int version) throws IOException {
            final char[][] edgeLabelsByNode = new char[nodeCount][];
            final int[][] childNodeIdsByNode = new int[nodeCount][];
            @SuppressWarnings("unchecked")
            final V[][] orderedValuesByNode = (V[][]) new Object[nodeCount][];
            final int[][] orderedCountsByNode = new int[nodeCount][];
            final boolean[] acceptsRemainingInputByNode = new boolean[nodeCount];

            for (int nodeIndex = 0; nodeIndex < nodeCount; nodeIndex++) {
                if (version >= ACCEPTING_NODE_VERSION) {
                    acceptsRemainingInputByNode[nodeIndex] = dataInput.readBoolean();
                }

                final int edgeCount = dataInput.readInt();
                if (edgeCount < 0) {
                    throw new IOException("Negative edge count at node " + nodeIndex + ": " + edgeCount);
                }

                edgeLabelsByNode[nodeIndex] = new char[edgeCount];
                childNodeIdsByNode[nodeIndex] = new int[edgeCount];

                for (int edgeIndex = 0; edgeIndex < edgeCount; edgeIndex++) {
                    edgeLabelsByNode[nodeIndex][edgeIndex] = dataInput.readChar();
                    childNodeIdsByNode[nodeIndex][edgeIndex] = dataInput.readInt();
                }

                validateSerializedEdges(nodeIndex, edgeLabelsByNode[nodeIndex]);

                final int valueCount = dataInput.readInt();
                if (valueCount < 0) {
                    throw new IOException("Negative value count at node " + nodeIndex + ": " + valueCount);
                }
                // An accepting node may also carry child edges: under LookupMode.FIRST
                // the accept short-circuits descent (children are inert), while
                // LookupMode.LAST/ALL follow the deeper edges. Such nodes arise when a
                // custom pair is added through a contracted generalization (see
                // FrequencyTrieBuilders / the Python TrieBuilder).
                if (acceptsRemainingInputByNode[nodeIndex] && valueCount == 0) {
                    throw new IOException("Accepting node " + nodeIndex + " must store at least one value.");
                }

                orderedValuesByNode[nodeIndex] = arrayFactory.apply(valueCount);
                orderedCountsByNode[nodeIndex] = new int[valueCount];

                for (int valueIndex = 0; valueIndex < valueCount; valueIndex++) {
                    if (version >= VALUE_TABLE_VERSION) {
                        final int valueTableIndex = dataInput.readInt();
                        if (valueTableIndex < 0 || valueTableIndex >= valueTable.length) {
                            throw new IOException("Invalid value table index at node " + nodeIndex + ", local value "
                                    + valueIndex + ": " + valueTableIndex + "; table size is " + valueTable.length
                                    + '.');
                        }
                        orderedValuesByNode[nodeIndex][valueIndex] = valueTable[valueTableIndex];
                    } else {
                        orderedValuesByNode[nodeIndex][valueIndex] = valueReader.read(dataInput, metadata);
                    }
                    orderedCountsByNode[nodeIndex][valueIndex] = dataInput.readInt();
                    if (orderedCountsByNode[nodeIndex][valueIndex] <= 0) {
                        throw new IOException("Non-positive stored count at node " + nodeIndex + ", value index "
                                + valueIndex + ": " + orderedCountsByNode[nodeIndex][valueIndex]);
                    }
                }
            }

            @SuppressWarnings("unchecked")
            final CompiledNode<V>[] nodes = new CompiledNode[nodeCount];
            final boolean[] inProgress = new boolean[nodeCount];

            for (int nodeIndex = 0; nodeIndex < nodeCount; nodeIndex++) {
                nodes[nodeIndex] = resolveNode(nodeIndex, edgeLabelsByNode, childNodeIdsByNode, orderedValuesByNode,
                        orderedCountsByNode, acceptsRemainingInputByNode, nodes, inProgress, maxExpandedIndex);
            }

            return nodes;
        }

        private static <V> CompiledNode<V> resolveNode(final int nodeIndex, final char[][] edgeLabelsByNode,
                final int[][] childNodeIdsByNode, final V[][] orderedValuesByNode, final int[][] orderedCountsByNode,
                final boolean[] acceptsRemainingInputByNode, final CompiledNode<V>[] nodes,
                final boolean[] inProgress, final int maxExpandedIndex) throws IOException {
            final CompiledNode<V> cachedNode = nodes[nodeIndex];
            if (cachedNode != null) {
                return cachedNode;
            }

            if (inProgress[nodeIndex]) {
                throw new IOException(
                        "Invalid serialized node graph: cyclic reference detected at node " + nodeIndex + '.');
            }
            inProgress[nodeIndex] = true;
            try {
                final char[] edgeLabels = edgeLabelsByNode[nodeIndex];
                final int[] childNodeIds = childNodeIdsByNode[nodeIndex];
                final int edgeCount = childNodeIds.length;
                @SuppressWarnings("unchecked")
                final CompiledNode<V>[] children = new CompiledNode[edgeCount];

                for (int edgeIndex = 0; edgeIndex < edgeCount; edgeIndex++) {
                    final int childNodeId = childNodeIds[edgeIndex];
                    if (childNodeId < 0 || childNodeId >= edgeLabelsByNode.length) {
                        throw new IOException("Invalid child node id at node " + nodeIndex + ", edge index " + edgeIndex
                                + ": " + childNodeId);
                    }
                    children[edgeIndex] = resolveNode(childNodeId, edgeLabelsByNode, childNodeIdsByNode,
                            orderedValuesByNode, orderedCountsByNode, acceptsRemainingInputByNode, nodes, inProgress,
                            maxExpandedIndex);
                }

                final CompiledNode<V> node = new CompiledNode<>(edgeLabels, children, orderedValuesByNode[nodeIndex],
                        acceptsRemainingInputByNode[nodeIndex], maxExpandedIndex, orderedCountsByNode[nodeIndex]);
                nodes[nodeIndex] = node;
                return node;
            } finally {
                inProgress[nodeIndex] = false;
            }
        }

        private static void validateSerializedEdges(final int nodeIndex, final char... edgeLabels) throws IOException {
            for (int edgeIndex = 1; edgeIndex < edgeLabels.length; edgeIndex++) {
                if (edgeLabels[edgeIndex - 1] >= edgeLabels[edgeIndex]) {
                    throw new IOException(
                            "Edge labels must be strictly ascending at node " + nodeIndex + ", edge index " + edgeIndex
                                    + ": '" + edgeLabels[edgeIndex - 1] + "' then '" + edgeLabels[edgeIndex] + "'.");
                }
            }
        }
    }

    /**
     * Locates the compiled node for the supplied key.
     *
     * @param key already-normalized key to resolve
     * @return compiled node, or {@code null} if the path does not exist
     */
    private CompiledNode<V> findNode(final String key) {
        CompiledNode<V> current = this.root;
        if (this.lookupTraversalDirection == WordTraversalDirection.BACKWARD) {
            for (int traversalOffset = key.length() - 1; traversalOffset >= 0; traversalOffset--) {
                if (current.acceptsRemainingInput()) {
                    return current;
                }
                current = current.findChild(key.charAt(traversalOffset));
                if (current == null) {
                    return null;
                }
            }
            return current;
        }

        for (int traversalOffset = 0; traversalOffset < key.length(); traversalOffset++) {
            if (current.acceptsRemainingInput()) {
                return current;
            }
            current = current.findChild(key.charAt(traversalOffset));
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    /**
     * Locates the compiled node for the supplied key.
     *
     * @param key already-normalized key to resolve
     * @return compiled node, or {@code null} if the path does not exist
     */
    private CompiledNode<V> findNode(final CharSequence key) {
        CompiledNode<V> current = this.root;
        if (this.lookupTraversalDirection == WordTraversalDirection.BACKWARD) {
            for (int traversalOffset = key.length() - 1; traversalOffset >= 0; traversalOffset--) {
                if (current.acceptsRemainingInput()) {
                    return current;
                }
                current = current.findChild(key.charAt(traversalOffset));
                if (current == null) {
                    return null;
                }
            }
            return current;
        }

        for (int traversalOffset = 0; traversalOffset < key.length(); traversalOffset++) {
            if (current.acceptsRemainingInput()) {
                return current;
            }
            current = current.findChild(key.charAt(traversalOffset));
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    /**
     * Locates the compiled node for the supplied key slice.
     *
     * @param key    already-normalized key storage
     * @param offset first character offset
     * @param length number of characters to read
     * @return compiled node, or {@code null} if the path does not exist
     */
    private CompiledNode<V> findNode(final char[] key, final int offset, final int length) {
        CompiledNode<V> current = this.root;
        if (this.lookupTraversalDirection == WordTraversalDirection.BACKWARD) {
            for (int traversalOffset = offset + length - 1; traversalOffset >= offset; traversalOffset--) {
                if (current.acceptsRemainingInput()) {
                    return current;
                }
                current = current.findChild(key[traversalOffset]);
                if (current == null) {
                    return null;
                }
            }
            return current;
        }

        final int endExclusive = offset + length;
        for (int traversalOffset = offset; traversalOffset < endExclusive; traversalOffset++) {
            if (current.acceptsRemainingInput()) {
                return current;
            }
            current = current.findChild(key[traversalOffset]);
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    /**
     * Visits node-local values without allocating result containers.
     *
     * @param node       resolved node, or {@code null}
     * @param sink       value sink
     * @param maxResults maximum values to visit
     * @return number of visited values
     */
    private int visitNode(final CompiledNode<V> node, final EntrySink<? super V> sink, final int maxResults) {
        if (node == null) {
            return 0;
        }

        final V[] orderedValues = node.orderedValues();
        final int valueCount = Math.min(orderedValues.length, maxResults);
        if (valueCount == 0) {
            return 0;
        }

        final int[] orderedCounts = node.orderedCounts();
        int visited = 0;
        for (int rank = 0; rank < valueCount; rank++) {
            visited++;
            if (!sink.accept(orderedValues[rank], orderedCounts[rank], rank)) {
                break;
            }
        }
        return visited;
    }

    /**
     * Validates visitor maximum result count.
     *
     * @param maxResults maximum result count
     */
    /* default */ static void validateMaxResults(final int maxResults) {
        if (maxResults < 0) {
            throw new IllegalArgumentException("maxResults must be non-negative.");
        }
    }

    /**
     * Applies lookup-time case normalization according to persisted metadata.
     *
     * @param key lookup key
     * @return normalized key for trie traversal
     */
    private String normalizeLookupKey(final String key) {
        return normalizeLookupKey((CharSequence) key).toString();
    }

    /**
     * Applies lookup-time normalization according to persisted metadata.
     *
     * @param key lookup key
     * @return normalized key for trie traversal
     */
    private CharSequence normalizeLookupKey(final CharSequence key) {
        if (!this.lowercasesLookupKeys && !this.removeDiacritics) {
            return key;
        }

        String normalized = key.toString();
        if (this.lowercasesLookupKeys) {
            normalized = normalized.toLowerCase(Locale.ROOT);
        }
        if (this.removeDiacritics) {
            normalized = DiacriticStripper.strip(normalized);
        } else if (this.metadata.diacriticProcessingMode() == DiacriticProcessingMode.AS_IS_AND_STRIPPED_FALLBACK) {
            throw new UnsupportedOperationException(
                    "Diacritic processing mode AS_IS_AND_STRIPPED_FALLBACK is not supported yet.");
        }

        return normalized;
    }

    /**
     * Builder of {@link FrequencyTrie}.
     *
     * <p>
     * The builder is intentionally mutable and optimized for repeated
     * {@link #put(String, Object)} calls. The final trie is created by
     * {@link #build()}, which performs bottom-up subtree reduction and converts the
     * structure to a compact immutable representation optimized for read
     * operations.
     * </p>
     *
     * <p>
     * A builder is mutable and not thread-safe. Callers must externally serialize
     * all access. Each call to {@link #build()} creates an immutable snapshot;
     * subsequent builder updates do not affect previously built tries.
     * </p>
     *
     * <p>
     * Update operations compose in invocation order. For example, the following
     * sequence starts with two candidates, promotes one without losing the other,
     * removes the former candidate, and then replaces the remaining value:
     * </p>
     *
     * <pre>{@code
     * FrequencyTrie.Builder<String> builder =
     *         new FrequencyTrie.Builder<>(String[]::new,
     *                 ReductionMode.MERGE_SUBTREES_WITH_EQUIVALENT_RANKED_GET_ALL_RESULTS);
     * builder.put("token", "legacy", 3)
     *         .put("token", "alternate")
     *         .putDominant("token", "alternate")
     *         .remove("token", "legacy")
     *         .set("token", "curated");
     *
     * FrequencyTrie<String> snapshot = builder.build();
     * // snapshot.get("token") returns "curated" and getAll contains no alternatives.
     * }</pre>
     *
     * <p>
     * {@link #putIfAbsent(String, Object)} is a no-op while a node has any local
     * value. {@link #remove(String)} and {@link #remove(String, Object)} are no-ops
     * for missing targets. An empty key is valid and addresses the root node. When
     * modifying a reconstructed contracted trie, exact-node removal does not remove
     * a shorter generalization; add a specific rule and use {@link LookupMode#LAST}
     * when the more-specific rule must win.
     * </p>
     *
     * @param <V> value type
     */
    public static final class Builder<V> {

        /**
         * Logger of this class.
         */
        private static final Logger LOGGER = Logger.getLogger(Builder.class.getName());

        /**
         * Factory used to create typed arrays.
         */
        private final IntFunction<V[]> arrayFactory;

        /**
         * Reduction configuration.
         */
        private final ReductionSettings reductionSettings;

        /**
         * Logical key traversal direction used by this builder.
         */
        private final WordTraversalDirection traversalDirection;

        /**
         * Dictionary case processing mode associated with this builder.
         */
        private final CaseProcessingMode caseProcessingMode;

        /**
         * Dictionary diacritic processing mode associated with this builder.
         */
        private final DiacriticProcessingMode diacriticProcessingMode;

        /**
         * Dense edge lookup span threshold.
         * <p>
         * This value controls a speed/memory trade-off during freezing: dense child
         * lookup tables are allocated only for nodes whose child labels fit in this
         * span.
         * </p>
         */
        private final int maxExpandedIndex;

        /**
         * Mutable root node.
         */
        private final MutableNode<V> root;

        /**
         * Source compiled-node identity for each mutable node expanded by
         * {@link FrequencyTrieBuilders#copyOf}.
         */
        private final Map<MutableNode<V>, Object> compiledSources;

        /**
         * Unique reduction discriminator for each locally modified reconstructed
         * node.
         */
        private final Map<MutableNode<V>, Object> mergeDiscriminators;

        /**
         * Creates a new builder with the provided settings.
         *
         * <p>
         * This constructor preserves the historical Egothor behavior and therefore
         * traverses logical keys from their end toward their beginning.
         * </p>
         *
         * @param arrayFactory      array factory
         * @param reductionSettings reduction configuration
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionSettings reductionSettings) {
            this(arrayFactory, reductionSettings, WordTraversalDirection.BACKWARD);
        }

        /**
         * Creates a new builder with the provided settings and explicit traversal
         * direction.
         *
         * @param arrayFactory       array factory
         * @param reductionSettings  reduction configuration
         * @param traversalDirection logical key traversal direction
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionSettings reductionSettings,
                final WordTraversalDirection traversalDirection) {
            this(arrayFactory, reductionSettings, traversalDirection, CaseProcessingMode.LOWERCASE_WITH_LOCALE_ROOT);
        }

        /**
         * Creates a new builder with the provided settings, explicit traversal
         * direction, and explicit case processing mode.
         *
         * @param arrayFactory       array factory
         * @param reductionSettings  reduction configuration
         * @param traversalDirection logical key traversal direction
         * @param caseProcessingMode dictionary case processing mode
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionSettings reductionSettings,
                final WordTraversalDirection traversalDirection, final CaseProcessingMode caseProcessingMode) {
            this(arrayFactory, reductionSettings, traversalDirection, caseProcessingMode,
                    DiacriticProcessingMode.AS_IS);
        }

        /**
         * Creates a new builder with the provided settings, explicit traversal
         * direction, explicit case processing mode, and explicit diacritic processing
         * mode.
         *
         * @param arrayFactory            array factory
         * @param reductionSettings       reduction configuration
         * @param traversalDirection      logical key traversal direction
         * @param caseProcessingMode      dictionary case processing mode
         * @param diacriticProcessingMode dictionary diacritic processing mode
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionSettings reductionSettings,
                final WordTraversalDirection traversalDirection, final CaseProcessingMode caseProcessingMode,
                final DiacriticProcessingMode diacriticProcessingMode) {
            this(arrayFactory, reductionSettings, traversalDirection, caseProcessingMode, diacriticProcessingMode,
                    CompiledNode.DEFAULT_MAX_EXPANDED_INDEX);
        }

        /**
         * Creates a new builder with the provided settings, explicit traversal
         * direction, explicit case processing mode, explicit diacritic processing mode,
         * and an explicit dense child lookup threshold.
         *
         * @param arrayFactory            array factory
         * @param reductionSettings       reduction configuration
         * @param traversalDirection      logical key traversal direction
         * @param caseProcessingMode      dictionary case processing mode
         * @param diacriticProcessingMode dictionary diacritic processing mode
         * @param maxExpandedIndex        dense lookup span override; zero disables
         *                                dense lookup. Larger values increase direct
         *                                indexing opportunities while potentially
         *                                increasing materialization memory in nodes
         *                                whose edge label span is within the limit.
         * @throws NullPointerException if any argument is {@code null}
         * @throws IllegalArgumentException if {@code maxExpandedIndex} is negative
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionSettings reductionSettings,
                final WordTraversalDirection traversalDirection, final CaseProcessingMode caseProcessingMode,
                final DiacriticProcessingMode diacriticProcessingMode, final int maxExpandedIndex) {
            this.arrayFactory = Objects.requireNonNull(arrayFactory, "arrayFactory");
            this.reductionSettings = Objects.requireNonNull(reductionSettings, "reductionSettings");
            this.traversalDirection = Objects.requireNonNull(traversalDirection, "traversalDirection");
            this.caseProcessingMode = Objects.requireNonNull(caseProcessingMode, "caseProcessingMode");
            this.diacriticProcessingMode = Objects.requireNonNull(diacriticProcessingMode, "diacriticProcessingMode");
            if (maxExpandedIndex < 0) {
                throw new IllegalArgumentException("maxExpandedIndex must be non-negative.");
            }
            this.maxExpandedIndex = maxExpandedIndex;
            this.root = new MutableNode<>();
            this.compiledSources = new IdentityHashMap<>();
            this.mergeDiscriminators = new IdentityHashMap<>();
        }

        /**
         * Creates a new builder using default thresholds for the supplied reduction
         * mode.
         *
         * <p>
         * This constructor preserves the historical Egothor behavior and therefore
         * traverses logical keys from their end toward their beginning.
         * </p>
         *
         * @param arrayFactory  array factory
         * @param reductionMode reduction mode
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionMode reductionMode) {
            this(arrayFactory, ReductionSettings.withDefaults(reductionMode), WordTraversalDirection.BACKWARD);
        }

        /**
         * Creates a new builder using default thresholds for the supplied reduction
         * mode and explicit traversal direction.
         *
         * @param arrayFactory       array factory
         * @param reductionMode      reduction mode
         * @param traversalDirection logical key traversal direction
         * @throws NullPointerException if any argument is {@code null}
         */
        public Builder(final IntFunction<V[]> arrayFactory, final ReductionMode reductionMode,
                final WordTraversalDirection traversalDirection) {
            this(arrayFactory, ReductionSettings.withDefaults(reductionMode), traversalDirection);
        }

        /**
         * Stores a value for the supplied key and increments its local frequency.
         *
         * <p>
         * Values are stored at the node addressed by the full key. Since trie values
         * may also appear on internal nodes, an empty key is valid and stores a value
         * directly at the root.
         *
         * @param key   key
         * @param value value
         * @return this builder
         * @throws NullPointerException if {@code key} or {@code value} is {@code null}
         */
        public Builder<V> put(final String key, final V value) {
            return put(key, value, 1);
        }

        /**
         * Builds a compiled read-only trie.
         *
         * @return compiled trie
         * @throws ArithmeticException if reduction would aggregate a local value
         *                             count beyond {@link Integer#MAX_VALUE}
         */
        public FrequencyTrie<V> build() {
            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.log(Level.FINE, "Starting trie compilation with reduction mode {0}.",
                        this.reductionSettings.reductionMode());
            }

            final ReductionContext<V> reductionContext = new ReductionContext<>(this.reductionSettings);
            final ReducedNode<V> reducedRoot = reduce(this.root, reductionContext);
            final CompiledNode<V> compiledRoot = freeze(reducedRoot, new IdentityHashMap<>());

            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.log(Level.FINE, "Trie compilation finished. Canonical node count: {0}.",
                        reductionContext.canonicalNodeCount());
            }

            final TrieMetadata metadata = TrieMetadata.forCompilation(this.traversalDirection, this.reductionSettings,
                    this.diacriticProcessingMode, this.caseProcessingMode);
            return new FrequencyTrie<>(this.arrayFactory, compiledRoot, metadata);
        }

        /**
         * Stores a value for the supplied key and increments its local frequency by the
         * specified positive count.
         *
         * <p>
         * Values are stored at the node addressed by the full key. Since trie values
         * may also appear on internal nodes, an empty key is valid and stores a value
         * directly at the root.
         *
         * <p>
         * This method is functionally equivalent to calling
         * {@link #put(String, Object)} repeatedly {@code count} times, but it avoids
         * unnecessary repeated map updates and is therefore preferable for bulk
         * reconstruction from compiled tries or other aggregated sources.
         *
         * @param key   key
         * @param value value
         * @param count positive frequency increment
         * @return this builder
         * @throws NullPointerException     if {@code key} or {@code value} is
         *                                  {@code null}
         * @throws IllegalArgumentException if {@code count} is less than {@code 1}
         * @throws ArithmeticException      if the accumulated count would exceed
         *                                  {@link Integer#MAX_VALUE}
         */
        public Builder<V> put(final String key, final V value, final int count) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(value, "value");

            if (count < 1) { // NOPMD
                throw new IllegalArgumentException("count must be at least 1.");
            }

            final MutableNode<V> current = navigateToNode(normalizeDictionaryKey(key));
            final Integer previous = current.valueCounts().get(value);
            final int updatedCount = previous == null ? count : Math.addExact(previous, count);
            markModified(current);
            current.valueCounts().put(value, updatedCount);
            return this;
        }

        /**
         * Makes {@code value} the dominant (highest-frequency) local value at the node
         * addressed by {@code key}, keeping any other values as lower-ranked
         * alternatives.
         *
         * <p>
         * The value's count is set to one more than the highest count among the other
         * values at that node, so {@link FrequencyTrie#get(String)} returns it while
         * {@link FrequencyTrie#getAll(String)} still lists the alternatives. Use this
         * to override a rule for one key without discarding the prior candidates.
         *
         * <p>
         * This differs from {@link #put(String, Object, int)}, which adds a raw
         * frequency that may or may not dominate, and from {@link #set(String, Object)},
         * which discards the other values entirely.
         *
         * @param key   key
         * @param value value to make dominant
         * @return this builder
         * @throws NullPointerException if {@code key} or {@code value} is {@code null}
         * @throws ArithmeticException  if another value already has a count of
         *                              {@link Integer#MAX_VALUE}
         */
        public Builder<V> putDominant(final String key, final V value) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(value, "value");

            final MutableNode<V> node = navigateToNode(normalizeDictionaryKey(key));
            final Map<V, Integer> counts = node.valueCounts();
            int maxOther = 0;
            for (final Map.Entry<V, Integer> entry : counts.entrySet()) {
                if (!entry.getKey().equals(value)) {
                    maxOther = Math.max(maxOther, entry.getValue());
                }
            }
            if (maxOther == Integer.MAX_VALUE) {
                throw new ArithmeticException(
                        "Cannot make value dominant because another value already has Integer.MAX_VALUE count.");
            }
            markModified(node);
            counts.put(value, maxOther + 1);
            return this;
        }

        /**
         * Replaces every local value at the node addressed by {@code key} with the
         * single {@code value} (count 1), making it the sole and therefore dominant
         * value there. Any prior values at that node are discarded.
         *
         * <p>
         * This differs from {@link #put(String, Object, int)} (which accumulates) and
         * {@link #putDominant(String, Object)} (which dominates but keeps the
         * alternatives).
         *
         * @param key   key
         * @param value replacement value
         * @return this builder
         * @throws NullPointerException if {@code key} or {@code value} is {@code null}
         */
        public Builder<V> set(final String key, final V value) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(value, "value");

            final MutableNode<V> node = navigateToNode(normalizeDictionaryKey(key));
            markModified(node);
            final Map<V, Integer> counts = node.valueCounts();
            counts.clear();
            counts.put(value, 1);
            return this;
        }

        /**
         * Stores {@code value} (count 1) at the node addressed by {@code key} only when
         * that node currently has no local value; otherwise the builder is unchanged.
         * Use this to fill gaps without overwriting curated entries.
         *
         * @param key   key
         * @param value value to store when absent
         * @return this builder
         * @throws NullPointerException if {@code key} or {@code value} is {@code null}
         */
        public Builder<V> putIfAbsent(final String key, final V value) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(value, "value");

            final MutableNode<V> node = navigateToNode(normalizeDictionaryKey(key));
            final Map<V, Integer> counts = node.valueCounts();
            if (counts.isEmpty()) {
                markModified(node);
                counts.put(value, 1);
            }
            return this;
        }

        /**
         * Removes every local value at the node addressed by {@code key}. The node
         * structure is retained but stores no value, so {@link FrequencyTrie#get(String)}
         * returns {@code null} for that exact key. A key whose path does not exist is a
         * no-op; the trie structure is not pruned.
         *
         * <p>
         * <strong>This targets the exact node for {@code key} only.</strong> A key that
         * resolves through a shorter contracted generalization does not have a value at
         * its own full-length node — reduction may have collapsed its rule into a higher
         * suffix node — so removing the full key does not change how it resolves. To
         * suppress or re-map such a key, add a specific rule instead
         * ({@link #set(String, Object)} or {@link #putDominant(String, Object)}) and read
         * with {@link LookupMode#LAST}, or remove the shorter generalization key (which
         * affects every key it covers).
         *
         * @param key key whose local values are removed
         * @return this builder
         * @throws NullPointerException if {@code key} is {@code null}
         */
        public Builder<V> remove(final String key) {
            Objects.requireNonNull(key, ARG_KEY);

            final MutableNode<V> node = findMutableNode(normalizeDictionaryKey(key));
            if (node != null && !node.valueCounts().isEmpty()) {
                markModified(node);
                node.valueCounts().clear();
                node.clearAcceptsRemainingInput();
            }
            return this;
        }

        /**
         * Removes a single {@code value} from the node addressed by {@code key},
         * keeping any other values there. A missing key or value is a no-op.
         *
         * @param key   key
         * @param value value to remove
         * @return this builder
         * @throws NullPointerException if {@code key} or {@code value} is {@code null}
         */
        public Builder<V> remove(final String key, final V value) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(value, "value");

            final MutableNode<V> node = findMutableNode(normalizeDictionaryKey(key));
            if (node != null && node.valueCounts().containsKey(value)) {
                markModified(node);
                node.valueCounts().remove(value);
                if (node.valueCounts().isEmpty()) {
                    node.clearAcceptsRemainingInput();
                }
            }
            return this;
        }

        /**
         * Navigates to the mutable node addressed by an already-normalized key without
         * creating missing nodes.
         *
         * @param normalizedKey already-normalized key
         * @return addressed node, or {@code null} if the path does not exist
         */
        private MutableNode<V> findMutableNode(final String normalizedKey) {
            MutableNode<V> current = this.root;
            for (int traversalOffset = 0; traversalOffset < normalizedKey.length(); traversalOffset++) {
                final Character edge = normalizedKey
                        .charAt(this.traversalDirection.logicalIndex(normalizedKey.length(), traversalOffset));
                current = current.children().get(edge);
                if (current == null) {
                    return null;
                }
            }
            return current;
        }

        /**
         * Navigates to (creating as needed) the mutable node addressed by an
         * already-normalized key, consuming characters in traversal-direction order.
         *
         * @param normalizedKey already-normalized dictionary key
         * @return addressed mutable node
         */
        private MutableNode<V> navigateToNode(final String normalizedKey) {
            MutableNode<V> current = this.root;
            for (int traversalOffset = 0; traversalOffset < normalizedKey.length(); traversalOffset++) {
                final Character edge = normalizedKey
                        .charAt(this.traversalDirection.logicalIndex(normalizedKey.length(), traversalOffset));
                MutableNode<V> child = current.children().get(edge);
                if (child == null) {
                    child = new MutableNode<>(); // NOPMD
                    current.children().put(edge, child);
                }
                current = child;
            }
            return current;
        }

        /**
         * Marks the node addressed by {@code key} as accepting any remaining input,
         * so reduction preserves a compiled trie's contracted generalization. The
         * node can later acquire children when a more-specific override is added.
         * Used by {@link FrequencyTrieBuilders#copyOf} when reconstructing a writable
         * builder from a compiled trie.
         *
         * @param key logical key of the accepting node
         * @return this builder
         * @throws NullPointerException if {@code key} is {@code null}
         */
        /* default */ Builder<V> markAcceptsRemainingInput(final String key) {
            Objects.requireNonNull(key, ARG_KEY);
            navigateToNode(normalizeDictionaryKey(key)).markAcceptsRemainingInput();
            return this;
        }

        /**
         * Associates the mutable node at {@code key} with its source compiled DAG
         * node.
         *
         * <p>
         * The association prevents already-aggregated counts from being multiplied
         * when shared compiled nodes are expanded to logical paths and then reduced
         * again. This reconstruction-only operation must be invoked after copying
         * the source node's values and accepting state.
         * </p>
         *
         * @param key            logical key of the expanded node
         * @param sourceIdentity non-null source compiled-node identity
         * @return this builder
         * @throws NullPointerException if either argument is {@code null}
         * @throws IllegalStateException if the addressed mutable node was already
         *                               associated with a different compiled node
         */
        /* default */ Builder<V> recordCompiledSource(final String key, final Object sourceIdentity) {
            Objects.requireNonNull(key, ARG_KEY);
            Objects.requireNonNull(sourceIdentity, "sourceIdentity");
            final MutableNode<V> node = navigateToNode(normalizeDictionaryKey(key));
            final Object previous = this.compiledSources.putIfAbsent(node, sourceIdentity);
            if (previous != null && previous != sourceIdentity) { // NOPMD - graph identity is intentional
                throw new IllegalStateException(
                        "Mutable node is already associated with another compiled source node.");
            }
            return this;
        }

        /**
         * Establishes a copy-on-write reduction boundary after a reconstructed
         * node's local state changes.
         *
         * <p>
         * Nodes created by ordinary insertion need no discriminator and continue to
         * use the configured semantic subtree reduction. For a reconstructed node,
         * the first successful update installs one stable identity token so it can
         * no longer merge back into unchanged logical paths expanded from the same
         * compiled DAG node.
         * </p>
         *
         * @param node successfully modified mutable node
         */
        private void markModified(final MutableNode<V> node) {
            if (this.compiledSources.containsKey(node)) {
                this.mergeDiscriminators.computeIfAbsent(node, ignored -> new Object());
            }
        }

        /**
         * Applies build-time dictionary-key normalization according to the builder
         * configuration.
         *
         * @param key dictionary key
         * @return normalized key for trie insertion
         */
        private String normalizeDictionaryKey(final String key) {
            String normalized = key;

            if (this.caseProcessingMode == CaseProcessingMode.LOWERCASE_WITH_LOCALE_ROOT) {
                normalized = normalized.toLowerCase(Locale.ROOT);
            }

            if (this.diacriticProcessingMode == DiacriticProcessingMode.REMOVE) {
                normalized = DiacriticStripper.strip(normalized);
            } else if (this.diacriticProcessingMode == DiacriticProcessingMode.AS_IS_AND_STRIPPED_FALLBACK) {
                throw new UnsupportedOperationException(
                        "Diacritic processing mode AS_IS_AND_STRIPPED_FALLBACK is not supported yet.");
            }

            return normalized;
        }

        /**
         * Returns the number of mutable build-time nodes currently reachable from the
         * builder root.
         *
         * <p>
         * This metric is intended mainly for diagnostics and tests that compare the
         * unreduced build-time structure with the final reduced compiled trie.
         *
         * @return number of mutable build-time nodes
         */
        /* default */ int buildTimeSize() {
            return countMutableNodes(this.root);
        }

        /**
         * Returns the logical key traversal direction used by this builder.
         *
         * @return logical key traversal direction
         */
        /* default */ WordTraversalDirection traversalDirection() {
            return this.traversalDirection;
        }

        /**
         * Counts mutable nodes recursively.
         *
         * @param node current node
         * @return reachable mutable node count
         */
        private int countMutableNodes(final MutableNode<V> node) {
            int count = 1;
            for (MutableNode<V> child : node.children().values()) {
                count += countMutableNodes(child);
            }
            return count;
        }

        /**
         * Reduces a mutable node to a canonical reduced node.
         *
         * @param source  source mutable node
         * @param context reduction context
         * @return canonical reduced node
         */
        private ReducedNode<V> reduce(final MutableNode<V> source, final ReductionContext<V> context) {
            Map<Character, ReducedNode<V>> reducedChildren = new LinkedHashMap<>();

            for (Map.Entry<Character, MutableNode<V>> childEntry : source.children().entrySet()) {
                final ReducedNode<V> reducedChild = reduce(childEntry.getValue(), context);
                reducedChildren.put(childEntry.getKey(), reducedChild);
            }

            Map<V, Integer> localCounts = copyCounts(source.valueCounts());
            boolean acceptsRemainingInput = false;
            if (source.acceptsRemainingInput()) {
                // Preserved from a compiled trie's contracted accepting leaf (see
                // FrequencyTrieBuilders.copyOf). The generalization is kept verbatim;
                // any child edges added afterwards are retained so LookupMode.LAST/ALL
                // can follow a more specific override under the same accepting node.
                acceptsRemainingInput = true;
            } else if (context.settings().contractUniformSubtrees()) {
                final Map<V, Integer> contractedCounts = contractUniformSubtree(localCounts, reducedChildren);
                if (!contractedCounts.isEmpty()) {
                    localCounts = contractedCounts;
                    reducedChildren = Collections.emptyMap();
                    acceptsRemainingInput = true;
                }
            }

            final LocalValueSummary<V> localSummary = LocalValueSummary.of(localCounts, this.arrayFactory);
            final ReductionSignature<V> signature = ReductionSignature.create(localSummary, reducedChildren,
                    context.settings(), acceptsRemainingInput, this.mergeDiscriminators.get(source));
            final Object compiledSource = this.compiledSources.get(source);

            ReducedNode<V> canonical = context.lookup(signature);
            if (canonical == null) {
                canonical = new ReducedNode<>(signature, localCounts, reducedChildren, acceptsRemainingInput);
                context.register(signature, canonical);
                if (compiledSource != null) {
                    context.recordCompiledSourceContribution(canonical, compiledSource);
                }
                return canonical;
            }

            if (compiledSource == null
                    || context.recordCompiledSourceContribution(canonical, compiledSource)) {
                canonical.mergeLocalCounts(localCounts);
            }
            canonical.mergeChildren(reducedChildren);

            return canonical;
        }

        /**
         * Returns aggregated local counts when the supplied internal subtree contains
         * one uniform value, otherwise {@code null}.
         *
         * @param localCounts     local counts at the current node
         * @param reducedChildren already reduced children
         * @return single-value aggregate for a uniform non-leaf subtree, otherwise an
         *         empty map
         */
        private Map<V, Integer> contractUniformSubtree(final Map<V, Integer> localCounts,
                final Map<Character, ReducedNode<V>> reducedChildren) {
            if (reducedChildren.isEmpty()) {
                return Collections.emptyMap();
            }

            V uniformValue = null;
            boolean valueSeen = false;

            if (!localCounts.isEmpty()) {
                if (localCounts.size() != SINGLE_VALUE_COUNT) {
                    return Collections.emptyMap();
                }
                final Map.Entry<V, Integer> localEntry = localCounts.entrySet().iterator().next();
                uniformValue = localEntry.getKey();
                valueSeen = true;
            }

            for (ReducedNode<V> child : reducedChildren.values()) {
                if (!isSingleValueLeaf(child)) {
                    return Collections.emptyMap();
                }
                final Map.Entry<V, Integer> childEntry = child.localCounts().entrySet().iterator().next();
                if (valueSeen && !Objects.equals(uniformValue, childEntry.getKey())) {
                    return Collections.emptyMap();
                }
                uniformValue = childEntry.getKey();
                valueSeen = true;
            }

            if (!valueSeen) {
                return Collections.emptyMap();
            }

            final Map<V, Integer> contractedCounts = new LinkedHashMap<>(SINGLE_VALUE_COUNT);
            contractedCounts.put(uniformValue, SINGLE_VALUE_COUNT);
            return contractedCounts;
        }

        /**
         * Returns whether the reduced node is a leaf with exactly one stored value.
         *
         * @param node node to inspect
         * @return {@code true} when the node can participate in uniform contraction
         */
        private boolean isSingleValueLeaf(final ReducedNode<V> node) {
            return node.children().isEmpty() && node.localCounts().size() == SINGLE_VALUE_COUNT;
        }

        /**
         * Freezes a reduced node into an immutable compiled node.
         *
         * @param reducedNode reduced node
         * @param cache       already frozen nodes
         * @return immutable compiled node
         */
        private CompiledNode<V> freeze(final ReducedNode<V> reducedNode,
                final Map<ReducedNode<V>, CompiledNode<V>> cache) {
            final CompiledNode<V> existing = cache.get(reducedNode);
            if (existing != null) {
                return existing;
            }

            final LocalValueSummary<V> localSummary = LocalValueSummary.of(reducedNode.localCounts(),
                    this.arrayFactory);

            final List<Map.Entry<Character, ReducedNode<V>>> childEntries = new ArrayList<>(
                    reducedNode.children().entrySet());
            childEntries.sort(Map.Entry.comparingByKey());

            final char[] edges = new char[childEntries.size()];
            @SuppressWarnings("unchecked")
            final CompiledNode<V>[] childNodes = new CompiledNode[childEntries.size()];

            for (int index = 0; index < childEntries.size(); index++) {
                final Map.Entry<Character, ReducedNode<V>> entry = childEntries.get(index);
                edges[index] = entry.getKey();
                childNodes[index] = freeze(entry.getValue(), cache);
            }

            final CompiledNode<V> frozen = new CompiledNode<>(edges, childNodes, localSummary.orderedValues(),
                    reducedNode.acceptsRemainingInput(), this.maxExpandedIndex, localSummary.orderedCounts());
            cache.put(reducedNode, frozen);
            return frozen;
        }

        /**
         * Creates a shallow frequency copy preserving deterministic insertion order of
         * first occurrence.
         *
         * @param source source counts
         * @return copied counts
         */
        private Map<V, Integer> copyCounts(final Map<V, Integer> source) {
            return new LinkedHashMap<>(source);
        }
    }

    /**
     * Reads one final trie value using metadata parsed from the same binary stream.
     *
     * <p>
     * Implementations are invoked only during deserialization and are not retained
     * by the resulting trie. Returned values are stored directly in final compiled
     * node arrays.
     * </p>
     *
     * @param <V> final value type
     */
    /* default */
    @FunctionalInterface
    interface MetadataValueStreamReader<V> {

        /**
         * Reads and materializes one final value.
         *
         * @param dataInput source data input
         * @param metadata  already parsed trie metadata
         * @return final value to store directly in compiled nodes
         * @throws IOException if reading or materialization fails
         */
        V read(DataInputStream dataInput, TrieMetadata metadata) throws IOException;
    }

    /**
     * Codec used to persist values stored in the trie.
     *
     * @param <V> value type
     */
    public interface ValueStreamCodec<V> {

        /**
         * Writes one value to the supplied data output.
         *
         * @param dataOutput target data output
         * @param value      value to write
         * @throws IOException if writing fails
         */
        void write(DataOutputStream dataOutput, V value) throws IOException;

        /**
         * Reads one value from the supplied data input.
         *
         * @param dataInput source data input
         * @return read value
         * @throws IOException if reading fails
         */
        V read(DataInputStream dataInput) throws IOException;
    }

}
