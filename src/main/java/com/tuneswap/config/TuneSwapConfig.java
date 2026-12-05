package com.tuneswap.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.tuneswap.TuneSwap;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * JSON configuration (PLAN §5.13). Fields are intentionally public and mutable so that Gson
 * can round-trip them and the GUI can edit them directly.
 */
public final class TuneSwapConfig {
	public static final int SCHEMA_VERSION = 3;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

	public int schema_version = SCHEMA_VERSION;
	public String mode = "AUTO";

	public Playback playback = new Playback();
	public Playlists playlists = new Playlists();
	public Priority priority = new Priority();
	public Hud hud = new Hud();
	public Ui ui = new Ui();
	public Metadata metadata = new Metadata();
	public System system = new System();
	public Local local = new Local();
	public Net net = new Net();

	public static final class Playback {
		public int min_delay_ticks = 1200;
		public int max_delay_ticks = 24000;
		public int fade_in_ms = 500;
		public int fade_out_ms = 300;
	}

	public static final class Playlists {
		public String repeat = "OFF";
		public boolean shuffle = false;
		public long shuffle_seed = 0L;
		public boolean restore_queue_on_launch = true;
		public int max_playlists = 64;
		public String default_view = "QUEUE";
	}

	public static final class Priority {
		public Rule disc = new Rule("PAUSE", 0.0F, 300, 0);
		public Rule noteblock = new Rule("IGNORE", 0.7F, 150, 500);
	}

	public static final class Rule {
		public String mode;
		public float duck_level;
		public int fade_ms;
		public int min_hold_ms;

		public Rule(String mode, float duckLevel, int fadeMs, int minHoldMs) {
			this.mode = mode;
			this.duck_level = duckLevel;
			this.fade_ms = fadeMs;
			this.min_hold_ms = minHoldMs;
		}
	}

	public static final class Hud {
		public boolean enabled = true;
		public String style = "CARD";
		public String anchor = "TOP_RIGHT";
		public int offset_x = 8;
		public int offset_y = 8;
		public float scale = 1.0F;
		public float opacity = 0.9F;
		public String visibility = "ON_CHANGE";
		public int fade_ms = 400;
		public boolean show_progress = true;
		public boolean show_album = true;
		public boolean auto_degrade = true;
	}

	public static final class Ui {
		public boolean remember_last_category = true;
		public boolean show_duration = true;
		public boolean album_view = true;
		public String last_category = "all";
	}

	public static final class Metadata {
		public boolean prefer_wiki_duration = true;
		public boolean warn_on_missing = true;
	}

	public static final class System {
		public boolean enabled = true;
		public int poll_ms = 1000;
		public String backend = "auto";
		public String external_command = "";
		public String idle_behavior = "HINT";
		public int idle_exit_after_ms = 0;
		public boolean keep_game_music_off_when_paused = true;
		public boolean send_art = true;
		public int max_art_kb = 1024;
	}

	public static final class Local {
		public String last_folder = "";
		public boolean recursive = true;
		public java.util.List<String> extensions = new java.util.ArrayList<>(java.util.List.of("ogg", "wav", "mp3"));
		public boolean filename_fallback = true;
		public int max_files = 5000;
		public boolean mp3_enabled = true;
	}

	public static final class Net {
		public boolean enabled = false;
		public String provider = "none";
		public String endpoint = "";
		public int cache_mb = 512;
	}

	// ------------------------------------------------------------------

	public static Path configDir() {
		// Escape hatch so the folder index / metadata code can be exercised outside a Fabric launch
		// (the probe tools set this); normal runs never define it.
		String override = java.lang.System.getProperty("tuneswap.configDir");
		if (override != null && !override.isBlank()) {
			return Path.of(override).resolve(TuneSwap.MOD_ID);
		}
		return FabricLoader.getInstance().getConfigDir().resolve(TuneSwap.MOD_ID);
	}

	public static Path configFile() {
		return configDir().resolve("tuneswap.json");
	}

	public static TuneSwapConfig load() {
		Path file = configFile();
		if (!Files.isRegularFile(file)) {
			TuneSwapConfig fresh = new TuneSwapConfig();
			fresh.save();
			return fresh;
		}

		try {
			String json = Files.readString(file, StandardCharsets.UTF_8);
			TuneSwapConfig loaded = GSON.fromJson(json, TuneSwapConfig.class);
			if (loaded == null) {
				throw new JsonSyntaxException("configuration root is null");
			}
			loaded.normalize();
			return loaded;
		} catch (IOException | JsonSyntaxException e) {
			TuneSwap.LOG.warn("Failed to read config, using defaults", e);
			return new TuneSwapConfig();
		}
	}

	public void save() {
		Path file = configFile();
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling("tuneswap.json.tmp");
			Files.writeString(tmp, GSON.toJson(this), StandardCharsets.UTF_8);
			try {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicUnsupported) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			TuneSwap.LOG.warn("Failed to save config", e);
		}
	}

	/** Fills in fields that older / hand edited files may be missing and clamps ranges. */
	public void normalize() {
		if (playback == null) {
			playback = new Playback();
		}
		if (playlists == null) {
			playlists = new Playlists();
		}
		if (priority == null) {
			priority = new Priority();
		}
		if (priority.disc == null) {
			priority.disc = new Rule("PAUSE", 0.0F, 300, 0);
		}
		if (priority.noteblock == null) {
			priority.noteblock = new Rule("IGNORE", 0.7F, 150, 500);
		}
		if (hud == null) {
			hud = new Hud();
		}
		if (ui == null) {
			ui = new Ui();
		}
		if (metadata == null) {
			metadata = new Metadata();
		}
		if (system == null) {
			system = new System();
		}
		if (local == null) {
			local = new Local();
		}
		if (net == null) {
			net = new Net();
		}
		if (local.extensions == null || local.extensions.isEmpty()) {
			local.extensions = new java.util.ArrayList<>(java.util.List.of("ogg", "wav", "mp3"));
		}

		playback.min_delay_ticks = Math.max(20, playback.min_delay_ticks);
		playback.max_delay_ticks = Math.max(playback.min_delay_ticks, playback.max_delay_ticks);
		hud.scale = Math.max(0.75F, Math.min(1.5F, hud.scale));
		hud.opacity = Math.max(0.1F, Math.min(1.0F, hud.opacity));
		system.poll_ms = Math.max(250, Math.min(5000, system.poll_ms));
		// 256 KB was too small for real thumbnails (Wallpaper Engine and most Electron players
		// ship 300-800 KB JPEGs), which silently disabled SYSTEM artwork. Only the old default is
		// migrated; a value the user picked on purpose is left alone.
		if (schema_version < 3 && system.max_art_kb == 256) {
			system.max_art_kb = 1024;
		}
		local.max_files = Math.max(1, local.max_files);
		schema_version = SCHEMA_VERSION;
	}
}
