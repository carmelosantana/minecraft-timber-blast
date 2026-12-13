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

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * The live-server {@link TickDriver}: a 1-tick repeating task that exists only while a fell
 * is in flight. Main thread only, like every other caller of the executor.
 */
public final class BukkitTickDriver implements TickDriver {

    private final Plugin plugin;
    private BukkitTask task;

    public BukkitTickDriver(Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    @Override
    public void ensureRunning(BooleanSupplier step) {
        if (task != null && !task.isCancelled()) {
            return;
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (!step.getAsBoolean()) {
                task.cancel();
                task = null;
            }
        }, 1L, 1L);
    }
}
