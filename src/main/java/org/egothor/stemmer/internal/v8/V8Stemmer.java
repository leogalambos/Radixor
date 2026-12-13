/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.internal.v8;

abstract sealed class V8Stemmer permits UnfilteredV8Stemmer, FilteredV8Stemmer {
    abstract String stem(String word);
}
