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
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.xpfarm.timberblast.config.TbConfig;
import org.xpfarm.timberblast.tree.BlockPos;
import org.xpfarm.timberblast.tree.BlockQuery;
import org.xpfarm.timberblast.tree.TreeScan;
import org.xpfarm.timberblast.tree.TreeScanner;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Runs a fell: check fuel, scan, break, consume, detonate, kick, wear the axe -- spread over
 * as many ticks as {@code fell.blocks-per-tick} requires, so a mega-tree never stalls a tick.
 *
 * <p>The class is split into a Bukkit-facing {@link #fell(Player, Block)}, which does
 * nothing but build the two adapters, and {@link #run}, which holds every decision and
 * takes only ports. That split is deliberate -- {@code run} is what the tests drive, so the
 * origin-vs-rest drop, the protection-plugin veto, and the fuel accounting are pinned
 * without a server.
 */
public final class FellExecutor implements FellAction {

    private static final Logger LOG = Logger.getLogger(FellExecutor.class.getName());

    private final Supplier<TbConfig> config;
    private final TreeScanner scanner;
    private final BlockTypes types;
    private final BlastGuard guard;
    private final TickDriver driver;

    /** In-flight fells, oldest first. Main thread only. */
    private final List<FellJob> active = new ArrayList<>();

    /** Every position some in-flight fell has collected; a second fell skips them. */
    private final Set<BlockPos> claimed = new HashSet<>();

    /**
     * Builds an executor that finishes every fell on the calling thread, with no per-tick
     * budget. Production passes a real {@link TickDriver}; see the four-argument form.
     */
    public FellExecutor(Supplier<TbConfig> config, TreeScanner scanner, BlockTypes types) {
        this(config, scanner, types, TickDriver.INLINE);
    }

    /**
     * @param config a supplier rather than a snapshot so {@code /timberblast reload} takes
     *               effect without re-registering listeners
     * @param types  log/leaf classification; production passes {@link BlockTypes#SERVER_TAGS}
     * @param driver runs pending fell work once per tick while there is any
     */
    public FellExecutor(Supplier<TbConfig> config, TreeScanner scanner, BlockTypes types,
                        TickDriver driver) {
        this.config = Objects.requireNonNull(config, "config");
        this.scanner = Objects.requireNonNull(scanner, "scanner");
        this.types = Objects.requireNonNull(types, "types");
        this.driver = Objects.requireNonNull(driver, "driver");
        this.guard = new BlastGuard();
    }

    /**
     * The guard this executor arms around its own explosions.
     *
     * <p>The executor owns it rather than receiving it, and {@code WielderDamageListener} is
     * built <em>from</em> the executor, so there is no way to wire the two halves to
     * different guards.
     *
     * @return the one guard both halves of the damage suppression share
     */
    public BlastGuard guard() {
        return guard;
    }

    @Override
    public void fell(Player wielder, Block struck) {
        BlockPos origin = new BlockPos(struck.getX(), struck.getY(), struck.getZ());
        run(origin,
                new WorldBlockQuery(struck.getWorld(), types),
                new BukkitFellWorld(struck.getWorld(), wielder),
                new BukkitWielder(wielder),
                wielder.getUniqueId());
    }

    /**
     * Starts a fell, in terms of ports only.
     *
     * <p>The work itself -- scan, break, blast -- runs under {@code fell.blocks-per-tick} on
     * the {@link TickDriver}; with the inline driver it completes before this returns.
     *
     * @return {@code false} when the swing bailed out (no fuel, a fell already running for
     *         this player, a block another fell owns, or -- once complete -- nothing came
     *         down); {@code true} when the fell went ahead or is still in flight
     */
    boolean run(BlockPos origin, BlockQuery query, FellWorld world, Wielder wielder, UUID wielderId) {
        TbConfig cfg = config.get();

        // Defence in depth only: ConfigValidator substitutes a default for an unresolvable
        // fuel material, so on a validated config this is unreachable. Silently treating
        // "no such material" as "the player has infinite fuel" would be worse.
        Material fuel = Material.matchMaterial(cfg.fuel().material());
        if (fuel == null) {
            LOG.warning("fuel.material '" + cfg.fuel().material()
                    + "' is not a known material; no fell will run until it is corrected");
            return false;
        }
        if (!wielder.hasFuel(fuel, cfg.fuel().amount())) {
            return false;
        }
        // One fell per player at a time, and never a block another fell already owns: a
        // second swing at a half-felled tree must not start a second fell of the same tree.
        if (isFelling(wielderId) || claimed.contains(origin)) {
            return false;
        }

        int leafCap = cfg.fell().dropLeaves() ? cfg.fell().maxLeaves() : 0;
        TreeScan scan = scanner.start(origin, query, cfg.fell().maxBlocks(), leafCap,
                cfg.fell().maxRadius(), cfg.fell().maxHeight(), claimed::add);
        FellJob job = new FellJob(cfg, origin, query, world, wielder, wielderId, fuel,
                coalDrop(cfg), guard, scan);
        active.add(job);
        driver.ensureRunning(this::tick);
        return !job.isDone() || job.succeeded();
    }

    /** Whether {@code wielderId} has a fell in flight. */
    boolean isFelling(UUID wielderId) {
        for (FellJob job : active) {
            if (job.wielderId().equals(wielderId)) {
                return true;
            }
        }
        return false;
    }

    /** How many fells are in flight. */
    int activeFells() {
        return active.size();
    }

    /**
     * One tick of fell work: {@code fell.blocks-per-tick} units shared evenly between every
     * in-flight fell.
     *
     * @return whether any fell is still in flight, i.e. whether the driver should keep going
     */
    boolean tick() {
        if (active.isEmpty()) {
            return false;
        }
        int budget = config.get().fell().blocksPerTick();
        int share = Math.max(1, budget / active.size());
        // Copy: a job's BlockBreakEvent could, in principle, re-enter run().
        for (FellJob job : List.copyOf(active)) {
            try {
                job.step(share);
            } finally {
                if (job.isDone()) {
                    active.remove(job);
                    claimed.removeAll(job.claimed());
                }
            }
        }
        return !active.isEmpty();
    }

    /**
     * The material the struck log chars into, or {@code null} for its vanilla drop.
     *
     * <p>Unlike the fuel material, an unresolvable coal material does not abort the fell --
     * the tree still comes down, the origin just drops its log. That asymmetry is deliberate
     * (a cosmetic reward is not worth denying the feature over) but it is not silent.
     */
    private static Material coalDrop(TbConfig cfg) {
        if (!cfg.coal().enabled()) {
            return null;
        }
        Material coal = Material.matchMaterial(cfg.coal().material());
        if (coal == null) {
            LOG.warning("coal.material '" + cfg.coal().material()
                    + "' is not a known material; the struck log will drop naturally instead");
        }
        return coal;
    }
}
