/*
 * TimberBlast - a gunpowder-fuelled axe that fells a whole tree in one swing.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.timberblast.tree;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TreeScanTest {

    private static MapBlockQuery leafyTrunk() {
        MapBlockQuery world = new MapBlockQuery().trunk(0, 0, 0, 10);
        for (int y = 0; y < 10; y++) {
            world.put(1, y, 0, BlockKind.LEAF).put(-1, y, 0, BlockKind.LEAF)
                    .put(0, y, 1, BlockKind.LEAF).put(0, y, -1, BlockKind.LEAF);
        }
        return world;
    }

    @Test
    void stepExpandsNoMoreLogsThanAsked() {
        TreeScan scan = new TreeScan(new BlockPos(0, 0, 0), leafyTrunk(), 256, 256, 8, 32, p -> true);

        assertEquals(3, scan.step(3));
        assertFalse(scan.isDone(), "a ten-log trunk is not finished after three expansions");

        while (!scan.isDone()) {
            scan.step(3);
        }
        assertEquals(10, scan.logs().size());
        assertEquals(40, scan.leaves().size());
    }

    @Test
    void steppedScanFindsTheSameTreeAsTheOneShotScan() {
        ScanResult oneShot = new TreeScanner().scan(new BlockPos(0, 0, 0), leafyTrunk(), 256, 8, 32);
        TreeScan stepped = new TreeScan(new BlockPos(0, 0, 0), leafyTrunk(), 256,
                Integer.MAX_VALUE, 8, 32, p -> true);
        while (!stepped.isDone()) {
            stepped.step(1);
        }
        assertEquals(oneShot, stepped.result());
    }

    @Test
    void leavesAreCappedAsTheyAreDiscovered() {
        TreeScan scan = new TreeScan(new BlockPos(0, 0, 0), leafyTrunk(), 256, 5, 8, 32, p -> true);
        while (!scan.isDone()) {
            scan.step(100);
        }
        assertEquals(5, scan.leaves().size(), "no leaf past the cap is ever remembered");
        assertEquals(10, scan.logs().size(), "the leaf cap does not shorten the trunk");
    }

    @Test
    void positionsAnotherFellOwnsAreSkipped() {
        Set<BlockPos> owned = new HashSet<>(Set.of(new BlockPos(0, 5, 0)));
        TreeScan scan = new TreeScan(new BlockPos(0, 0, 0), new MapBlockQuery().trunk(0, 0, 0, 10),
                256, 0, 8, 32, owned::add);
        while (!scan.isDone()) {
            scan.step(100);
        }
        assertEquals(5, scan.logs().size(), "the walk stops at the block someone else owns");
        assertTrue(owned.contains(new BlockPos(0, 4, 0)), "and claims what it collected");
    }

    @Test
    void anOwnedOriginYieldsAnEmptyFinishedScan() {
        TreeScan scan = new TreeScan(new BlockPos(0, 0, 0), new MapBlockQuery().trunk(0, 0, 0, 3),
                256, 0, 8, 32, p -> false);
        assertTrue(scan.isDone());
        assertTrue(scan.logs().isEmpty());
    }
}
