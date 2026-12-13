/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

final class UnfilteredV8Stemmer extends V8Stemmer {

    private final V8Graph graph;

    UnfilteredV8Stemmer(final V8Graph graph) {
        this.graph = graph;
    }

    @Override
    String stem(final String word) {
        final int action = this.graph.action(word);
        if (action == V8Graph.RETURN_ORIGINAL) {
            return word;
        }
        final String result = this.graph.apply(action, word);
        return result.isEmpty() ? word : result;
    }
}
