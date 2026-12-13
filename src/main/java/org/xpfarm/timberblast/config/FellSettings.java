/*
 * TimberBlast - a gunpowder-fuelled axe that fells a whole tree in one swing.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.timberblast.config;

/**
 * Validated {@code fell} settings section of {@code config.yml}.
 *
 * @param maxBlocks  hard ceiling on logs felled in one swing (valid range 1-4096)
 * @param maxLeaves  hard ceiling on leaves broken in one swing (valid range 0-4096; 0 breaks
 *                   none). Separate from {@code maxBlocks} because every leaf costs a
 *                   synchronous {@code BlockBreakEvent} through every listening plugin, so
 *                   the canopy, not the trunk, is what sets a fell's real cost.
 * @param maxRadius  horizontal search radius, in blocks, from the struck log (valid range 1-64)
 * @param maxHeight  vertical search height, in blocks, above the struck log (valid range 1-256)
 * @param dropLeaves whether leaves broken along with the tree drop their items
 * @param blocksPerTick work budget per server tick shared by every in-flight fell: each log
 *                   expanded by the scan and each block offered for breaking costs one unit
 *                   (valid range 1-{@value #MAX_BLOCKS_PER_TICK}). A fell bigger than this
 *                   continues on the following ticks instead of stalling one tick
 */
public record FellSettings(int maxBlocks, int maxLeaves, int maxRadius, int maxHeight,
                           boolean dropLeaves, int blocksPerTick) {

    /** Default for {@code fell.blocks-per-tick}. */
    public static final int DEFAULT_BLOCKS_PER_TICK = 256;

    /** Hard ceiling for {@code fell.blocks-per-tick}; higher values are rejected at load. */
    public static final int MAX_BLOCKS_PER_TICK = 1024;

    /** The pre-budget shape, kept so existing callers get the default budget. */
    public FellSettings(int maxBlocks, int maxLeaves, int maxRadius, int maxHeight,
                        boolean dropLeaves) {
        this(maxBlocks, maxLeaves, maxRadius, maxHeight, dropLeaves, DEFAULT_BLOCKS_PER_TICK);
    }
}
