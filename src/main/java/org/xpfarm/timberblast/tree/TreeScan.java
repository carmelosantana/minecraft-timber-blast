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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A resumable {@link TreeScanner} search: the same breadth-first walk, advanced a bounded
 * number of logs at a time so a large tree is scanned across several ticks instead of in one.
 *
 * <p>Two additions over the one-shot scan:
 * <ul>
 *   <li>Leaves are capped <em>as they are discovered</em>: once {@code maxLeaves} have been
 *       collected no more are remembered, so the canopy never costs more memory or more break
 *       events than the configured ceiling.</li>
 *   <li>Every collected position is first offered to {@code claim}; a position another
 *       in-flight fell already owns is treated as absent. That is what stops two overlapping
 *       fells (a second swing at a half-felled tree) from breaking the same block twice.</li>
 * </ul>
 */
public final class TreeScan {

    private static final int[][] NEIGHBOUR_OFFSETS = neighbourOffsets();

    private final BlockPos origin;
    private final BlockQuery query;
    private final int logCap;
    private final int leafCap;
    private final int maxRadius;
    private final int maxHeight;
    private final Predicate<BlockPos> claim;

    private final List<BlockPos> logs = new ArrayList<>();
    private final Set<BlockPos> visitedLogs = new HashSet<>();
    private final Set<BlockPos> leaves = new LinkedHashSet<>();
    private final Deque<BlockPos> frontier = new ArrayDeque<>();
    private boolean truncated;

    /**
     * @param claim offered each position before it is collected; returns {@code false} when
     *              the position belongs to someone else and must be skipped. The origin is
     *              offered first; refusing it yields an empty, finished scan
     */
    public TreeScan(BlockPos origin, BlockQuery query, int maxBlocks, int maxLeaves,
                    int maxRadius, int maxHeight, Predicate<BlockPos> claim) {
        this.origin = Objects.requireNonNull(origin, "origin");
        this.query = Objects.requireNonNull(query, "query");
        this.logCap = Math.max(1, maxBlocks);
        this.leafCap = Math.max(0, maxLeaves);
        this.maxRadius = maxRadius;
        this.maxHeight = maxHeight;
        this.claim = Objects.requireNonNull(claim, "claim");
        if (query.kindAt(origin) == BlockKind.LOG && claim.test(origin)) {
            logs.add(origin);
            visitedLogs.add(origin);
            frontier.add(origin);
        }
    }

    /** Whether the walk has finished: frontier exhausted or the log cap reached. */
    public boolean isDone() {
        return frontier.isEmpty() || truncated;
    }

    /**
     * Expands up to {@code maxExpansions} logs (each costs up to 26 block lookups).
     *
     * @return how many logs were expanded, at least {@code 0} and at most {@code maxExpansions}
     */
    public int step(int maxExpansions) {
        int expanded = 0;
        while (expanded < maxExpansions && !isDone()) {
            expand(frontier.remove());
            expanded++;
        }
        return expanded;
    }

    private void expand(BlockPos current) {
        for (int[] offset : NEIGHBOUR_OFFSETS) {
            BlockPos neighbour = current.offset(offset[0], offset[1], offset[2]);
            if (!inBounds(neighbour) || visitedLogs.contains(neighbour) || leaves.contains(neighbour)) {
                continue;
            }
            switch (query.kindAt(neighbour)) {
                case LOG -> {
                    // Finish this block's neighbours before stopping, so the leaves around
                    // the last log we did take are still felled with it.
                    if (logs.size() >= logCap) {
                        truncated = true;
                    } else if (claim.test(neighbour)) {
                        logs.add(neighbour);
                        visitedLogs.add(neighbour);
                        frontier.add(neighbour);
                    }
                }
                case LEAF -> {
                    if (leaves.size() < leafCap && claim.test(neighbour)) {
                        leaves.add(neighbour);
                    }
                }
                case OTHER -> {
                }
            }
        }
    }

    /** Logs collected so far, breadth-first; the origin is element {@code 0}. Live, read-only. */
    public List<BlockPos> logs() {
        return Collections.unmodifiableList(logs);
    }

    /** Leaves collected so far, in discovery order, never more than {@code maxLeaves}. */
    public List<BlockPos> leaves() {
        return List.copyOf(leaves);
    }

    /** Whether the log cap stopped the walk with part of the tree left standing. */
    public boolean truncated() {
        return truncated;
    }

    /** The finished (or partial) result as an immutable snapshot. */
    public ScanResult result() {
        return new ScanResult(logs, List.copyOf(leaves), truncated);
    }

    private boolean inBounds(BlockPos pos) {
        return Math.abs(pos.x() - origin.x()) <= maxRadius
                && Math.abs(pos.z() - origin.z()) <= maxRadius
                && Math.abs(pos.y() - origin.y()) <= maxHeight;
    }

    private static int[][] neighbourOffsets() {
        int[][] offsets = new int[26][];
        int index = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx != 0 || dy != 0 || dz != 0) {
                        offsets[index++] = new int[] {dx, dy, dz};
                    }
                }
            }
        }
        return offsets;
    }
}
