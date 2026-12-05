package com.tuneswap;

import com.mojang.blaze3d.platform.InputConstants;
import com.tuneswap.audio.PlaybackController;
import com.tuneswap.audio.PlaybackMode;
import com.tuneswap.command.TuneSwapCommand;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.hud.NowPlayingHud;
import com.tuneswap.library.JukeboxLibrary;
import com.tuneswap.library.MusicLibrary;
import com.tuneswap.local.LocalMusicService;
import com.tuneswap.metadata.MetadataStore;
import com.tuneswap.playlist.PlaylistStore;
import com.tuneswap.priority.PriorityEngine;
import com.tuneswap.system.SystemMediaService;
import com.tuneswap.ui.TuneSwapScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.Random;

/**
 * Client entry point: wires the subsystems together and pumps their tick loops.
 */
public final class TuneSwapClient implements ClientModInitializer {
	public static TuneSwapConfig CONFIG;
	public static MetadataStore METADATA;
	public static MusicLibrary LIBRARY;
	public static JukeboxLibrary JUKEBOX;
	public static PlaylistStore PLAYLISTS;
	public static PlaybackController CONTROLLER;
	public static PriorityEngine PRIORITY;
	public static SystemMediaService SYSTEM;
	public static LocalMusicService LOCAL;
	public static NowPlayingHud HUD;

	private static KeyMapping openKey;
	private static KeyMapping hudKey;
	private static Object lastLevel;
	private static boolean priorityInstalled;
	private static boolean localRestored;
	private static boolean inWorld;

	@Override
	public void onInitializeClient() {
		CONFIG = TuneSwapConfig.load();
		if (CONFIG.playlists.shuffle_seed == 0L) {
			CONFIG.playlists.shuffle_seed = new Random().nextLong();
		}

		METADATA = new MetadataStore();
		METADATA.load();

		LIBRARY = new MusicLibrary();
		JUKEBOX = new JukeboxLibrary();
		PLAYLISTS = new PlaylistStore();
		PLAYLISTS.load();

		CONTROLLER = new PlaybackController();
		CONTROLLER.init();

		PRIORITY = new PriorityEngine();
		SYSTEM = new SystemMediaService();
		LOCAL = new LocalMusicService();

		HUD = new NowPlayingHud();
		HudElementRegistry.addLast(TuneSwap.id("now_playing"), HUD);

		KeyMapping.Category category = KeyMapping.Category.register(TuneSwap.id("keys"));
		openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.tuneswap.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, category));
		hudKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.tuneswap.hud", InputConstants.Type.KEYBOARD, InputConstants.KEY_H, category));

		ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown());
		TuneSwapCommand.register();

		TuneSwap.LOG.info("TuneSwap initialised ({} tracks indexed lazily)", LIBRARY.trackCount());
	}

	private void onEndTick(Minecraft minecraft) {
		boolean inWorldNow = minecraft.player != null && minecraft.level != null;
		if (!inWorldNow) {
			if (inWorld) {
				inWorld = false;
				// Leaving a world hands control back to vanilla: the BGM is a streaming sound
				// instance owned by the sound engine, so it would otherwise keep playing over the
				// main menu, and the next world would still be "locked" by us.
				CONTROLLER.setMode(PlaybackMode.AUTO);
				SYSTEM.stop();
				PRIORITY.uninstall();
				priorityInstalled = false;
				TuneSwap.LOG.info("Left the world - switched back to AUTO and stopped playback");
			}
			lastLevel = null;
			return;
		}
		inWorld = true;

		if (minecraft.level != lastLevel) {
			lastLevel = minecraft.level;
			JUKEBOX.markDirty();
			// A dimension change swaps the level and takes the streaming channel with it; the
			// controller restarts the current track shortly after.
			CONTROLLER.onLevelChanged();
			TuneSwap.LOG.debug("Level changed, jukebox registry will be re-read");
		}

		if (!priorityInstalled) {
			PRIORITY.install();
			priorityInstalled = PRIORITY.isInstalled();
		}

		if (!localRestored) {
			// Index the folder from the last session once, without starting playback: otherwise the
			// local category is empty until the player re-picks the same folder every launch.
			localRestored = true;
			String lastFolder = CONFIG.local.last_folder;
			if (lastFolder != null && !lastFolder.isBlank() && LOCAL.tracks().isEmpty()) {
				LOCAL.loadFolder(java.nio.file.Path.of(lastFolder), false);
			}
		}

		while (openKey != null && openKey.consumeClick()) {
			minecraft.gui.setScreen(new TuneSwapScreen());
		}
		while (hudKey != null && hudKey.consumeClick()) {
			// H is a quick on/off switch, not the three-state cycle the GUI button offers: if the
			// window is hidden, show it permanently; otherwise hide it. Turning it on always means
			// "always", because a quick toggle that faded out after five seconds looked broken.
			TuneSwapConfig.Hud hud = CONFIG.hud;
			hud.enabled = !hud.enabled;
			if (hud.enabled) {
				hud.visibility = "ALWAYS";
			}
			CONFIG.save();
		}

		CONTROLLER.tick();
		PRIORITY.tick();

		if (CONTROLLER.mode() == PlaybackMode.SYSTEM) {
			SYSTEM.start();
		}
	}

	private void shutdown() {
		try {
			PLAYLISTS.saveQueue(CONTROLLER.queue());
			CONFIG.playlists.shuffle_seed = CONTROLLER.queue().shuffleSeed();
			CONFIG.save();
		} catch (Exception e) {
			TuneSwap.LOG.warn("Failed to persist session state", e);
		}
		SYSTEM.stop();
		PRIORITY.uninstall();
		LOCAL.shutdown();
		if (HUD != null) {
			HUD.shutdown(); // releases the cached cover textures
		}
		TuneSwap.LOG.info("TuneSwap stopped");
	}
}
