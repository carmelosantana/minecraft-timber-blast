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
import org.junit.jupiter.api.Test;
import org.xpfarm.timberblast.config.CoalSettings;
import org.xpfarm.timberblast.config.ExplosionSettings;
import org.xpfarm.timberblast.config.FellSettings;
import org.xpfarm.timberblast.config.FuelSettings;
import org.xpfarm.timberblast.config.TbConfig;
import org.xpfarm.timberblast.tree.BlockKind;
import org.xpfarm.timberblast.tree.BlockPos;
import org.xpfarm.timberblast.tree.BlockQuery;
import org.xpfarm.timberblast.tree.TreeScanner;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The per-tick work budget: a big fell is spread across ticks, stays one fell from the
 * player's side, and cannot be double-felled or break a block that changed mid-fell.
 */
class BudgetedFellTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-0000000a11ce");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000b0b");
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    /** Captures the tick step instead of scheduling it, so the test is the server clock. */
    private static final class ManualDriver implements TickDriver {
        BooleanSupplier step;
        int starts;

        @Override
        public void ensureRunning(BooleanSupplier step) {
            if (this.step == null) {
                starts++;
            }
            this.step = step;
        }

        /** Runs one tick; returns whether more work remains (and forgets the step if not). */
        boolean tick() {
            boolean more = step.getAsBoolean();
            if (!more) {
                step = null;
            }
            return more;
        }
    }

    private final Map<BlockPos, BlockKind> blocks = new HashMap<>();
    private final BlockQuery query = pos -> blocks.getOrDefault(pos, BlockKind.OTHER);
    private final ManualDriver driver = new ManualDriver();

    private void trunk(int height) {
        for (int i = 0; i < height; i++) {
            blocks.put(new BlockPos(0, 64 + i, 0), BlockKind.LOG);
        }
    }

    private FellExecutor executor(int blocksPerTick) {
        TbConfig cfg = new TbConfig(new FellSettings(256, 256, 8, 64, true, blocksPerTick),
                new FuelSettings("GUNPOWDER", 1), new ExplosionSettings(2.0, false, 1.0),
                new CoalSettings(false, "COAL"));
        return new FellExecutor(() -> cfg, new TreeScanner(), BlockTypes.SERVER_TAGS, driver);
    }

    private static RecordingWielder wielder() {
        return new RecordingWielder(Material.GUNPOWDER, 64, new Vector(0.5, 64.5, 5.5));
    }

    private static long offers(RecordingFellWorld world) {
        return world.calls.stream().filter(c -> c.startsWith("requestBreak")).count();
    }

    @Test
    void aBigTreeIsSpreadAcrossTicksWithinTheBudget() {
        trunk(40);
        FellExecutor executor = executor(8);
        RecordingFellWorld world = new RecordingFellWorld();
        RecordingWielder wielder = wielder();

        assertTrue(executor.run(ORIGIN, query, world, wielder, ALICE), "the fell is in flight");
        assertEquals(0, offers(world), "nothing happens until the first tick");

        long previous = 0;
        int ticks = 0;
        boolean more = true;
        while (more) {
            more = driver.tick();
            ticks++;
            long now = offers(world);
            assertTrue(now - previous <= 8, "never more than blocks-per-tick offers in one tick");
            previous = now;
        }

        assertEquals(40, world.broken().size(), "the whole trunk comes down eventually");
        assertTrue(ticks >= 10, "40 scan steps + 40 offers at 8 per tick take at least 10 ticks");
        assertEquals(List.of("GUNPOWDER x1"), wielder.consumed, "fuel is charged once");
        assertEquals(1, world.calls.stream().filter(c -> c.startsWith("explode")).count(),
                "and the blast fires once");
        assertEquals("explode 0,64,0 power=2.0 blockDamage=false",
                world.calls.get(world.calls.size() - 1), "after the last block");
        assertNotNull(wielder.velocity);
        assertEquals(1, wielder.toolDamage);
        assertEquals(0, executor.activeFells());
    }

    @Test
    void theDriverStopsAsSoonAsNothingIsInFlight() {
        trunk(3);
        FellExecutor executor = executor(256);
        executor.run(ORIGIN, query, new RecordingFellWorld(), wielder(), ALICE);

        assertFalse(driver.tick(), "a small tree finishes in one tick and the timer stops");
        assertFalse(executor.tick(), "an idle executor reports no work");
    }

    @Test
    void aSecondSwingAtATreeStillComingDownDoesNothing() {
        trunk(40);
        FellExecutor executor = executor(8);
        RecordingFellWorld world = new RecordingFellWorld();
        executor.run(ORIGIN, query, world, wielder(), ALICE);
        driver.tick();
        driver.tick();

        RecordingFellWorld second = new RecordingFellWorld();
        assertFalse(executor.run(new BlockPos(0, 70, 0), query, second, wielder(), BOB),
                "another player's swing at a log this fell already owns starts nothing");
        assertFalse(executor.run(new BlockPos(5, 64, 5), query, second, wielder(), ALICE),
                "and one player runs one fell at a time");
        while (driver.tick()) {
            // finish
        }
        assertTrue(second.calls.isEmpty());
        assertEquals(40, world.broken().size(), "each log is broken exactly once");
        assertEquals(40, world.broken().stream().distinct().count());
    }

    @Test
    void aBlockMinedMidFellIsSkippedNotBrokenAgain() {
        trunk(40);
        FellExecutor executor = executor(8);
        RecordingFellWorld world = new RecordingFellWorld();
        executor.run(ORIGIN, query, world, wielder(), ALICE);
        while (executor.activeFells() > 0 && offers(world) == 0) {
            driver.tick();
        }
        // Someone mines the top of the trunk and puts dirt there while the fell runs.
        BlockPos top = new BlockPos(0, 103, 0);
        blocks.put(top, BlockKind.OTHER);
        while (driver.tick()) {
            // finish
        }
        assertFalse(world.calls.stream().anyMatch(c -> c.contains("0,103,0")),
                "a block that is no longer a log is neither offered nor broken");
        assertEquals(39, world.broken().size());
    }

    @Test
    void aWielderWhoLeavesMidFellStopsTheFellWithoutABlast() {
        trunk(40);
        FellExecutor executor = executor(8);
        RecordingFellWorld world = new RecordingFellWorld();
        RecordingWielder wielder = wielder();
        executor.run(ORIGIN, query, world, wielder, ALICE);
        while (offers(world) == 0) {
            driver.tick();
        }
        wielder.online = false;
        while (driver.tick()) {
            // finish
        }
        assertTrue(world.broken().size() < 40, "no block is broken for a player who left");
        assertFalse(world.calls.stream().anyMatch(c -> c.startsWith("explode")));
        assertNull(wielder.velocity);
        assertEquals(0, executor.activeFells(), "and the fell is released");
    }

    @Test
    void theBudgetIsSharedBetweenConcurrentFells() {
        trunk(40);
        for (int i = 0; i < 40; i++) {
            blocks.put(new BlockPos(20, 64 + i, 0), BlockKind.LOG);
        }
        FellExecutor executor = executor(8);
        RecordingFellWorld world = new RecordingFellWorld();
        executor.run(ORIGIN, query, world, wielder(), ALICE);
        executor.run(new BlockPos(20, 64, 0), query, world, wielder(), BOB);
        assertEquals(1, driver.starts, "one timer serves every fell");

        long previous = 0;
        while (driver.tick()) {
            long now = offers(world);
            assertTrue(now - previous <= 8, "two fells together still stay within one budget");
            previous = now;
        }
        assertEquals(80, world.broken().size());
    }
}
