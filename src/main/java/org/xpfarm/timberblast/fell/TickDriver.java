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

import java.util.function.BooleanSupplier;

/**
 * Runs {@link FellExecutor}'s pending work once per server tick, and only while there is any.
 *
 * <p>The production driver ({@code BukkitTickDriver}) starts a one-tick repeating task on
 * the first pending fell and cancels it the moment the step reports nothing left, so an idle
 * server pays nothing. {@link #INLINE} drains the work immediately; it is what tests use and
 * what an executor built without a scheduler falls back to.
 */
@FunctionalInterface
public interface TickDriver {

    /**
     * Ensures {@code step} runs once per tick until it returns {@code false}. Calling this
     * while already running must not start a second loop.
     *
     * @param step one tick of work; returns whether more work remains
     */
    void ensureRunning(BooleanSupplier step);

    /** Runs every step back to back on the calling thread: no budget across ticks. */
    TickDriver INLINE = step -> {
        while (step.getAsBoolean()) {
            // drain
        }
    };
}
