package com.tuneswap.system;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import net.minecraft.client.Minecraft;

import java.util.Base64;

/**
 * Facade over the platform media session (PLAN §5.14). Everything degrades to "unavailable" instead
 * of failing loudly: the game keeps working with vanilla music.
 */
public final class SystemMediaService {
	private final SmtcBridge bridge = new SmtcBridge(this::onMessage, this::onError);

	private volatile SystemSession session;
	private volatile String error;
	private volatile boolean started;
	private String lastKey = "";
	private String cachedArtHash;
	private byte[] cachedArt;

	public boolean isAvailable() {
		String os = System.getProperty("os.name", "").toLowerCase();
		return os.contains("win");
	}

	public boolean isRunning() {
		return started && bridge.isRunning();
	}

	public SystemSession session() {
		return session;
	}

	public String error() {
		return error;
	}

	public void start() {
		if (started) {
			return;
		}
		if (!isAvailable()) {
			error = "unsupported platform";
			return;
		}
		if (!TuneSwapClient.CONFIG.system.enabled) {
			error = "disabled in config";
			return;
		}
		error = null;
		started = true;
		bridge.start();
	}

	public void stop() {
		started = false;
		session = null;
		lastKey = "";
		cachedArtHash = null;
		cachedArt = null;
		bridge.stop();
	}

	private void onMessage(JsonObject message) {
		try {
			String title = optString(message, "title");
			String app = optString(message, "app");
			String artist = optString(message, "artist");
			String album = optString(message, "album");
			String status = optString(message, "status");
			boolean playing = status != null && status.equalsIgnoreCase("playing");

			Integer durationSec = seconds(message, "durationMs");
			Integer positionSec = seconds(message, "positionMs");
			double rate = message.has("rate") && !message.get("rate").isJsonNull() ? message.get("rate").getAsDouble() : 1.0;
			String artHash = optString(message, "artHash");
			byte[] art = decodeArt(message);

			SystemSession next = new SystemSession(app, title, artist, album, playing,
					durationSec, positionSec, System.currentTimeMillis(), rate, artHash, art);
			session = next;
			error = null;

			String key = app + "|" + title + "|" + artist;
			if (playing && !key.equals(lastKey) && !key.isBlank()) {
				lastKey = key;
				notifyTrackChange();
			}
		} catch (Exception e) {
			TuneSwap.LOG.debug("Cannot parse SMTC payload", e);
		}
	}

	private void notifyTrackChange() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		minecraft.execute(() -> {
			if (minecraft.gui == null) {
				return;
			}
			if (TuneSwapClient.CONTROLLER != null
					&& TuneSwapClient.CONTROLLER.mode() == com.tuneswap.audio.PlaybackMode.SYSTEM) {
				minecraft.gui.toastManager().showNowPlayingToast();
			}
		});
	}

	private void onError(String message) {
		error = message;
		TuneSwap.LOG.warn("System media bridge: {}", message);
	}

	/**
	 * Payloads only carry the base64 image when its hash changes (the sidecar dedupes to keep the
	 * pipe small), so a session rebuilt from a later poll would otherwise lose its artwork and the
	 * HUD would degrade to a text-only layout. One cached image is enough: only the current track's
	 * art is ever displayed.
	 */
	private byte[] decodeArt(JsonObject message) {
		if (!TuneSwapClient.CONFIG.system.send_art) {
			return null;
		}
		String hash = optString(message, "artHash");
		String encoded = optString(message, "art");
		if (encoded == null) {
			return hash != null && hash.equals(cachedArtHash) ? cachedArt : null;
		}
		try {
			byte[] decoded = Base64.getDecoder().decode(encoded);
			int maxBytes = Math.max(16, TuneSwapClient.CONFIG.system.max_art_kb) * 1024;
			if (decoded.length > maxBytes) {
				cachedArtHash = null;
				cachedArt = null;
				return null;
			}
			cachedArt = decoded;
			cachedArtHash = hash != null ? hash : String.valueOf(decoded.length);
			return decoded;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static String optString(JsonObject object, String name) {
		JsonElement element = object.get(name);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		String value = element.getAsString();
		return value == null || value.isBlank() ? null : value;
	}

	private static Integer seconds(JsonObject object, String name) {
		JsonElement element = object.get(name);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		long millis = element.getAsLong();
		if (millis <= 0) {
			return null;
		}
		return (int) (millis / 1000L);
	}

	public String describe() {
		SystemSession current = session;
		String capability = SourceCapability.of(current).describe();
		return "running=" + isRunning() + ", error=" + error + ", session="
				+ (current == null ? "none" : current.displayLine()) + ", caps={" + capability + "}";
	}
}
