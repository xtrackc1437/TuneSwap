package com.tuneswap.priority;

import com.tuneswap.TuneSwapClient;
import com.tuneswap.config.TuneSwapConfig;
import net.minecraft.client.Minecraft;

/**
 * Applies the disc / note block rule matrix of PLAN §5.7 with hysteresis, so rapid note block
 * sequences do not make the BGM volume jitter.
 */
public final class PriorityEngine {
	private static final int RELEASE_DELAY_MS = 300;

	private final RecordWatcher watcher = new RecordWatcher();
	private boolean installed;
	private PriorityMode applied = PriorityMode.IGNORE;
	private long activeSince;
	private long lastEndedAt;
	private boolean stopApplied;

	public RecordWatcher watcher() {
		return watcher;
	}

	public boolean isInstalled() {
		return installed;
	}

	public void install() {
		if (installed) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getSoundManager() == null) {
			return;
		}
		minecraft.getSoundManager().addListener(watcher);
		installed = true;
	}

	public void uninstall() {
		if (!installed) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getSoundManager() != null) {
			minecraft.getSoundManager().removeListener(watcher);
		}
		watcher.clear();
		installed = false;
	}

	public PriorityMode applied() {
		return applied;
	}

	public void tick() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getSoundManager() == null) {
			return;
		}
		watcher.prune(minecraft.getSoundManager());

		boolean disc = watcher.discActive();
		boolean note = watcher.noteBlockActive();

		TuneSwapConfig.Priority config = TuneSwapClient.CONFIG.priority;
		TuneSwapConfig.Rule rule = null;
		PriorityMode mode = PriorityMode.IGNORE;

		if (disc) {
			rule = config.disc;
			mode = PriorityMode.byName(rule.mode, PriorityMode.PAUSE);
		} else if (note) {
			rule = config.noteblock;
			mode = PriorityMode.byName(rule.mode, PriorityMode.IGNORE);
		}

		long now = System.currentTimeMillis();

		if (mode == PriorityMode.IGNORE) {
			releaseIfNeeded(now);
			return;
		}

		if (mode != applied) {
			activeSince = now;
			stopApplied = false;
			applied = mode;
		}

		int holdMs = rule != null ? rule.min_hold_ms : 0;
		if (now - activeSince < holdMs) {
			return;
		}

		float level = rule == null ? 0.0F : rule.duck_level;
		switch (mode) {
			case PAUSE -> TuneSwapClient.CONTROLLER.setDuckTarget(level);
			case DUCK -> TuneSwapClient.CONTROLLER.setDuckTarget(level);
			case STOP -> {
				if (!stopApplied) {
					TuneSwapClient.CONTROLLER.setDuckTarget(1.0F);
					TuneSwapClient.CONTROLLER.stop();
					stopApplied = true;
				}
			}
			case IGNORE -> {
			}
		}
	}

	private void releaseIfNeeded(long now) {
		if (applied == PriorityMode.IGNORE) {
			return;
		}
		if (lastEndedAt == 0L) {
			lastEndedAt = now;
			return;
		}
		if (now - lastEndedAt < RELEASE_DELAY_MS) {
			return;
		}
		TuneSwapClient.CONTROLLER.setDuckTarget(1.0F);
		applied = PriorityMode.IGNORE;
		lastEndedAt = 0L;
		stopApplied = false;
	}

	public String describe() {
		return "disc=" + TuneSwapClient.CONFIG.priority.disc.mode
				+ ", note=" + TuneSwapClient.CONFIG.priority.noteblock.mode
				+ ", active=" + applied
				+ ", records=" + watcher.activeCount()
				+ ", duck=" + String.format("%.2f", TuneSwapClient.CONTROLLER.duckFactor());
	}
}
