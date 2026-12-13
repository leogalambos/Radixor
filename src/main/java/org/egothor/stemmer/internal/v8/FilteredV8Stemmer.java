/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

final class FilteredV8Stemmer extends V8Stemmer {

    private final V8Graph graph;
    private final V8RewriteFilter input;
    private final V8RewriteFilter output;

    FilteredV8Stemmer(final V8Graph graph, final V8RewriteFilter input, final V8RewriteFilter output) {
        this.graph = graph;
        this.input = input;
        this.output = output;
    }

    @Override
    String stem(final String word) {
        final String key = this.input.apply(word);
        final int action = this.graph.action(key);
        if (action == V8Graph.RETURN_ORIGINAL) {
            return word;
        }
        final String patched = this.graph.apply(action, key);
        final String result = this.output.apply(patched);
        return result.isEmpty() ? word : result;
    }
}
