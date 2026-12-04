package com.tuneswap.metadata;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tuneswap.TuneSwap;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads the bundled {@code vanilla_tracks.json} (title / artist / album / duration) and offers a
 * three step fallback chain: data file -> language key ("Artist - Title") -> raw id.
 */
public final class MetadataStore {
	private static final String RESOURCE = "/assets/tuneswap/metadata/vanilla_tracks.json";

	private final Map<String, TrackMeta> tracks = new HashMap<>();
	private String source = "";
	private String verifiedAt = "";
	private int missingFields;

	public void load() {
		tracks.clear();
		try (InputStream in = MetadataStore.class.getResourceAsStream(RESOURCE)) {
			if (in == null) {
				TuneSwap.LOG.warn("Metadata resource {} is missing from the jar", RESOURCE);
				return;
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			source = optString(root, "source");
			verifiedAt = optString(root, "verified_at");

			JsonObject entries = root.getAsJsonObject("tracks");
			if (entries == null) {
				return;
			}
			for (Map.Entry<String, JsonElement> entry : entries.entrySet()) {
				JsonObject value = entry.getValue().getAsJsonObject();
				TrackMeta meta = new TrackMeta(
						optString(value, "title"),
						optString(value, "artist"),
						optString(value, "album"),
						optInt(value, "album_track_no"),
						optInt(value, "duration_sec"));
				if (meta.album() == null || meta.durationSec() == null) {
					missingFields++;
				}
				tracks.put(entry.getKey(), meta);
			}
			TuneSwap.LOG.info("Loaded {} track metadata entries (source={}, verified_at={}, incomplete={})",
					tracks.size(), source, verifiedAt, missingFields);
		} catch (Exception e) {
			TuneSwap.LOG.warn("Failed to load track metadata", e);
		}
	}

	/** Metadata for a vanilla background track, keyed by {@code Identifier#toShortLanguageKey()}. */
	public TrackMeta forSound(Identifier soundLocation) {
		String key = soundLocation.toShortLanguageKey();
		TrackMeta meta = tracks.get(key);
		if (meta != null && meta.title() != null) {
			return meta;
		}
		TrackMeta fromLang = fromLanguageKey(key);
		return meta == null ? fromLang : merge(meta, fromLang);
	}

	/** Metadata for a jukebox song, keyed by {@code jukebox_song.<namespace>.<path>}. */
	public TrackMeta forDisc(Identifier soundLocation, Component description, Integer lengthSeconds) {
		String key = "jukebox_song." + soundLocation.getNamespace() + "." + soundLocation.getPath().replace('/', '.');
		TrackMeta meta = tracks.get(key);
		TrackMeta fromDescription = fromArtistDashTitle(description == null ? null : description.getString());
		if (meta == null) {
			meta = fromDescription;
		} else if (meta.title() == null) {
			meta = merge(meta, fromDescription);
		}
		if (lengthSeconds != null && meta.durationSec() == null) {
			meta = meta.withDuration(lengthSeconds);
		}
		return meta;
	}

	public TrackMeta byKey(String key) {
		TrackMeta meta = tracks.get(key);
		return meta == null ? TrackMeta.EMPTY : meta;
	}

	public int size() {
		return tracks.size();
	}

	public String verifiedAt() {
		return verifiedAt;
	}

	public String source() {
		return source;
	}

	// ------------------------------------------------------------------

	private static TrackMeta fromLanguageKey(String key) {
		try {
			String text = Component.translatable(key).getString();
			if (text == null || text.equals(key)) {
				return TrackMeta.EMPTY;
			}
			return fromArtistDashTitle(text);
		} catch (Exception e) {
			return TrackMeta.EMPTY;
		}
	}

	private static TrackMeta fromArtistDashTitle(String text) {
		if (text == null || text.isBlank()) {
			return TrackMeta.EMPTY;
		}
		int dash = text.indexOf(" - ");
		if (dash > 0) {
			return new TrackMeta(text.substring(dash + 3).trim(), text.substring(0, dash).trim(), null, null, null);
		}
		return new TrackMeta(text.trim(), null, null, null, null);
	}

	private static TrackMeta merge(TrackMeta base, TrackMeta extra) {
		if (extra == null || extra.isEmpty()) {
			return base;
		}
		return new TrackMeta(
				base.title() != null ? base.title() : extra.title(),
				base.artist() != null ? base.artist() : extra.artist(),
				base.album(),
				base.albumTrackNo(),
				base.durationSec());
	}

	private static String optString(JsonObject obj, String name) {
		JsonElement element = obj.get(name);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		String value = element.getAsString();
		return value == null || value.isBlank() ? null : value;
	}

	private static Integer optInt(JsonObject obj, String name) {
		JsonElement element = obj.get(name);
		if (element == null || element.isJsonNull()) {
			return null;
		}
		try {
			int value = element.getAsInt();
			return value <= 0 ? null : value;
		} catch (Exception e) {
			return null;
		}
	}
}
