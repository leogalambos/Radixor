/*
 * Copyright (C) 2026, Leo Galambos
 * SPDX-License-Identifier: BSD-3-Clause
 */
package org.egothor.stemmer.snowball.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SymbolicPatchTest {
    @Test
    void verifiesRealPrivateUseLiteralsIndependentlyOfSyntheticRepresentatives() {
        final SymbolicPatch patch = new SymbolicPatch();
        assertEquals(new TerminalAction.Patch("R\ue000"),
                patch.action(new CharSet[] {CharSet.ALL}, new int[] {0xe000}));
    }

    @Test
    void representsWholeDeletionAsReturnOriginal() {
        final SymbolicPatch patch = new SymbolicPatch();
        assertEquals(TerminalAction.Original.RETURN_ORIGINAL,
                patch.action(new CharSet[] {CharSet.ALL}, new int[0]));
        assertEquals(new TerminalAction.Patch("Na"),
                patch.action(new CharSet[] {CharSet.ALL}, new int[] {Machine.INPUT}));
    }

    @Test
    void rejectsARepeatedUnknownSourceUnit() {
        final SymbolicPatch patch = new SymbolicPatch();
        assertThrows(SymbolicPatch.UnrepresentablePatchException.class,
                () -> patch.action(new CharSet[] {CharSet.ALL}, new int[] {Machine.INPUT, Machine.INPUT}));
    }
}
