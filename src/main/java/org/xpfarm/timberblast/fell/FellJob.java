/*
 * TimberBlast - a gunpowder-fuelled axe that fells a whole tree in one swing.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.timberblast.fell;

import org.bukkit.Material;
import org.bukkit.util.Vector;
import org.xpfarm.timberblast.config.TbConfig;
import org.xpfarm.timberblast.tree.BlockKind;
import org.xpfarm.timberblast.tree.BlockPos;
import org.xpfarm.timberblast.tree.BlockQuery;
import org.xpfarm.timberblast.tree.TreeScan;

import java.util.List;
import java.util.UUID;

/**
 * One fell, advanced under a work budget: scan, break logs, break leaves, then the blast.
 *
 * <p>Ports only, like {@link FellExecutor#run}. The configuration is snapshotted when the
 * swing lands, so a reload mid-fell cannot change the rules half way through a tree.
 *
 * <p>From the player's side it is still one fell: fuel is charged once, on the first log that
 * actually comes down (so a fully vetoed fell still costs nothing), and the blast, knockback
 * and durability cost happen once, after the last block. Each block's type is re-checked just
 * before it is offered, because between ticks someone may have mined it or replaced it.
 */
final class FellJob {

    private enum Phase { SCAN, LOGS, LEAVES, DONE }

    private final TbConfig cfg;
    private final BlockPos origin;
    private final BlockQuery query;
    private final FellWorld world;
    private final Wielder wielder;
    private final UUID wielderId;
    private final Material fuel;
    private final Material coal;
    private final BlastGuard guard;
    private final TreeScan scan;

    private Phase phase = Phase.SCAN;
    private List<BlockPos> leaves = List.of();
    private int nextLog;
    private int nextLeaf;
    private boolean committed;

    FellJob(TbConfig cfg, BlockPos origin, BlockQuery query, FellWorld world, Wielder wielder,
            UUID wielderId, Material fuel, Material coal, BlastGuard guard, TreeScan scan) {
        this.cfg = cfg;
        this.origin = origin;
        this.query = query;
        this.world = world;
        this.wielder = wielder;
        this.wielderId = wielderId;
        this.fuel = fuel;
        this.coal = coal;
        this.guard = guard;
        this.scan = scan;
    }

    UUID wielderId() {
        return wielderId;
    }

    boolean isDone() {
        return phase == Phase.DONE;
    }

    /** Whether the fell went ahead: at least one log came down and fuel was paid. */
    boolean succeeded() {
        return committed;
    }

    /** Every position this job collected, for releasing its claims when it ends. */
    List<BlockPos> claimed() {
        List<BlockPos> all = new java.util.ArrayList<>(scan.logs());
        all.addAll(scan.leaves());
        return all;
    }

    /**
     * Does at most {@code budget} units of work: one per log expanded by the scan, one per
     * block offered to protection plugins.
     *
     * @return units used
     */
    int step(int budget) {
        int used = 0;
        while (phase != Phase.DONE && used < budget) {
            switch (phase) {
                case SCAN -> {
                    used += scan.step(budget - used);
                    if (scan.isDone()) {
                        phase = Phase.LOGS;
                    }
                }
                case LOGS -> used += stepLog();
                case LEAVES -> used += stepLeaf();
                case DONE -> {
                }
            }
        }
        // The last block may land exactly on the budget; the finish costs no units, so it is
        // allowed to run on the same tick rather than waiting for the next.
        if (phase == Phase.LEAVES && nextLeaf >= leaves.size()) {
            finish();
        }
        return used;
    }

    private int stepLog() {
        List<BlockPos> logs = scan.logs();
        if (nextLog >= logs.size()) {
            if (committed) {
                leaves = cfg.fell().dropLeaves() ? scan.leaves() : List.of();
                phase = Phase.LEAVES;
            } else {
                // Every log was vetoed or vanished: not a fell, and it costs nothing.
                phase = Phase.DONE;
            }
            return 0;
        }
        int index = nextLog++;
        BlockPos log = logs.get(index);
        if (query.kindAt(log) != BlockKind.LOG) {
            return 0;
        }
        if (!wielder.isOnline()) {
            phase = Phase.DONE;
            return 0;
        }
        if (!world.requestBreak(log)) {
            return 1;
        }
        if (!committed) {
            // Re-checked: the fuel may have left the inventory since the swing.
            if (!wielder.hasFuel(fuel, cfg.fuel().amount())) {
                phase = Phase.DONE;
                return 1;
            }
            wielder.consumeFuel(fuel, cfg.fuel().amount());
            committed = true;
        }
        if (index == 0 && coal != null) {
            world.breakDropping(log, coal);
        } else {
            world.breakNaturally(log);
        }
        return 1;
    }

    private int stepLeaf() {
        if (nextLeaf >= leaves.size()) {
            finish();
            return 0;
        }
        BlockPos leaf = leaves.get(nextLeaf++);
        if (query.kindAt(leaf) != BlockKind.LEAF) {
            return 0;
        }
        if (!wielder.isOnline()) {
            phase = Phase.DONE;
            return 0;
        }
        if (world.requestBreak(leaf)) {
            world.breakNaturally(leaf);
        }
        return 1;
    }

    private void finish() {
        phase = Phase.DONE;
        if (!wielder.isOnline()) {
            return;
        }
        guard.begin(wielderId);
        try {
            world.explode(origin, cfg.explosion().power(), cfg.explosion().blockDamage());
        } finally {
            guard.end(wielderId);
        }
        // This replaces whatever velocity the explosion imparted, which is the point:
        // explosion.knockback-multiplier has to be a predictable dial. It is also what keeps
        // the shove now that the wielder is the explosion's source entity, since Paper gives
        // the source no explosion knockback of its own.
        wielder.setVelocity(Knockback.away(centreOf(origin), wielder.position(),
                cfg.explosion().knockbackMultiplier()));
        wielder.damageTool(1);
    }

    private static Vector centreOf(BlockPos pos) {
        return new Vector(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5);
    }
}
