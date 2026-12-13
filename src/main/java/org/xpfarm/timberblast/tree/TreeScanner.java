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

import java.util.function.Predicate;

/**
 * Bounded breadth-first search for the tree hanging off a struck log.
 *
 * <p>Contains no Bukkit types by design -- the world arrives through
 * {@link BlockQuery}, so the whole fell decision is unit testable without a server.
 *
 * <p><b>Traversal rule:</b> the search expands through logs only. Leaves are collected
 * when adjacent to a collected log but are never expanded from; traversing leaves would
 * let a canopy that merely touches a neighbouring tree chain both trees into one fell.
 *
 * <p>Neighbours include all 26 surrounding positions rather than the 6 face-adjacent
 * ones: 2x2 jungle trunks and naturally generated diagonal branches connect only
 * diagonally, and a 6-neighbour fill leaves half of such a tree floating.
 */
public final class TreeScanner {

    /**
     * Collects the tree rooted at {@code origin}.
     *
     * <p>Bounds are relative to the origin and exclude rather than clamp: a block whose
     * horizontal or vertical distance exceeds them is neither visited nor collected, so
     * a branch reaching past the limit simply stops there.
     *
     * @param origin    the struck block; always {@code logs.get(0)} when it is a log
     * @param query     the world view
     * @param maxBlocks cap on the number of <em>logs</em>; reaching it stops the scan and
     *                  sets {@link ScanResult#truncated()}, keeping the leaves found so far.
     *                  Values below {@code 1} are treated as {@code 1}, since the origin log
     *                  is always collected and a cap of zero could not be honoured anyway
     * @param maxRadius bound on {@code |x - origin.x|} and {@code |z - origin.z|}
     * @param maxHeight bound on {@code |y - origin.y|}
     * @return the blocks to fell; empty logs and leaves if {@code origin} is not a log
     */
    public ScanResult scan(BlockPos origin, BlockQuery query, int maxBlocks, int maxRadius, int maxHeight) {
        TreeScan scan = start(origin, query, maxBlocks, Integer.MAX_VALUE, maxRadius, maxHeight, pos -> true);
        while (!scan.isDone()) {
            scan.step(Integer.MAX_VALUE);
        }
        return scan.result();
    }

    /**
     * Starts a resumable scan that the caller advances with {@link TreeScan#step}, so a big
     * tree can be walked across several ticks under a work budget.
     *
     * @param maxLeaves cap on leaves collected; leaves past it are never remembered
     * @param claim     offered every position before it is collected; {@code false} skips it
     */
    public TreeScan start(BlockPos origin, BlockQuery query, int maxBlocks, int maxLeaves,
                          int maxRadius, int maxHeight, Predicate<BlockPos> claim) {
        return new TreeScan(origin, query, maxBlocks, maxLeaves, maxRadius, maxHeight, claim);
    }
}
