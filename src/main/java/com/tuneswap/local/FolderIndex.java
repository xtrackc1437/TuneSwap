package com.tuneswap.local;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tuneswap.TuneSwap;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.local.audio.AudioFormatKind;
import com.tuneswap.local.audio.LocalAudio;
import com.tuneswap.local.tags.TagReaders;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * Scans a folder into {@link LocalTrack}s with magic byte verification, an incremental
 * {@code (path, size, mtime)} cache and per entry error isolation (PLAN §5.15.2).
 */
public final class FolderIndex {
	/**
	 * Bumped whenever the probe changes in a way that invalidates cached values. 2 = the MP3
	 * duration fix; 3 = the Ogg Vorbis comment reader now walks pages instead of parsing the
	 * identification header, so cached Ogg titles/artists from schema 2 are stale.
	 */
	private static final int CACHE_SCHEMA = 3;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public record Result(List<LocalTrack> tracks, int denied, int skipped, boolean capped, boolean cancelled) {
	}

	private FolderIndex() {
	}

	public static Result scan(Path root, boolean recursive, List<String> extensions, int maxFiles,
			boolean filenameFallback, BooleanSupplier cancelled) {
		Map<String, CachedEntry> cache = loadCache(root);
		List<LocalTrack> tracks = new ArrayList<>();
		int denied = 0;
		int skipped = 0;
		boolean capped = false;

		int maxDepth = recursive ? Integer.MAX_VALUE : 1;
		try (Stream<Path> stream = Files.walk(root, maxDepth)) {
			var iterator = stream.iterator();
			while (iterator.hasNext()) {
				if (cancelled != null && cancelled.getAsBoolean()) {
					return new Result(tracks, denied, skipped, false, true);
				}
				Path path = iterator.next();
				if (!Files.isRegularFile(path)) {
					continue;
				}
				String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
				int dot = name.lastIndexOf('.');
				if (dot < 0 || !extensions.contains(name.substring(dot + 1))) {
					skipped++;
					continue;
				}
				if (tracks.size() >= maxFiles) {
					capped = true;
					break;
				}

				try {
					LocalTrack track = probe(path, cache, filenameFallback);
					if (track != null) {
						tracks.add(track);
					} else {
						skipped++;
					}
				} catch (AccessDeniedException deniedException) {
					denied++;
				} catch (Exception e) {
					skipped++;
				}
			}
		} catch (AccessDeniedException e) {
			denied++;
		} catch (IOException | RuntimeException e) {
			TuneSwap.LOG.warn("Folder scan failed for {}", root, e);
		}

		tracks.sort(Comparator.comparing(t -> t.path().toLowerCase(Locale.ROOT)));
		saveCache(root, tracks);
		return new Result(tracks, denied, skipped, capped, false);
	}

	private static LocalTrack probe(Path path, Map<String, CachedEntry> cache, boolean filenameFallback) throws IOException {
		BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
		String absolute = path.toAbsolutePath().toString();
		long size = attributes.size();
		long modified = attributes.lastModifiedTime().toMillis();

		CachedEntry cached = cache.get(absolute);
		if (cached != null && cached.size == size && cached.modified == modified) {
			AudioFormatKind cachedKind = AudioFormatKind.valueOf(cached.kind);
			// A playable file without a duration is a probe failure, not a property of the file:
			// re-read it so a parser fix takes effect without touching the folder.
			if (cached.durationSec != null || !cachedKind.playable()) {
				return new LocalTrack(TrackKey.file(absolute), absolute, cachedKind,
						cached.title, cached.artist, cached.album, cached.trackNo, cached.durationSec, cachedKind.playable());
			}
		}

		if (size == 0) {
			return null;
		}

		AudioFormatKind kind = LocalAudio.detect(path);
		if (kind == AudioFormatKind.UNKNOWN) {
			return null;
		}

		var tags = TagReaders.read(path, kind);
		Integer duration = LocalAudio.durationSeconds(path, kind);

		String title = tags.title();
		String artist = tags.artist();
		String album = tags.album();
		Integer trackNo = tags.albumTrackNo();

		if (title == null && filenameFallback) {
			// filename fallback, see PLAN §5.15.3
			String base = path.getFileName().toString();
			int dot = base.lastIndexOf('.');
			if (dot > 0) {
				base = base.substring(0, dot);
			}
			String[] parts = base.split(" - ", 3);
			if (parts.length == 3) {
				try {
					trackNo = trackNo != null ? trackNo : Integer.parseInt(parts[0].trim());
				} catch (NumberFormatException ignored) {
					// keep null
				}
				artist = artist != null ? artist : parts[1].trim();
				title = parts[2].trim();
			} else if (parts.length == 2) {
				artist = artist != null ? artist : parts[0].trim();
				title = parts[1].trim();
			} else {
				title = base.trim();
			}
		}

		return new LocalTrack(TrackKey.file(absolute), absolute, kind, title, artist, album, trackNo, duration, kind.playable());
	}

	// ------------------------------------------------------------------ cache

	private static Path cacheFile(Path root) {
		String hash = Integer.toHexString(root.toAbsolutePath().toString().toLowerCase(Locale.ROOT).hashCode());
		return TuneSwapConfig.configDir().resolve("local").resolve(hash + ".json");
	}

	private static Map<String, CachedEntry> loadCache(Path root) {
		Path file = cacheFile(root);
		Map<String, CachedEntry> result = new HashMap<>();
		if (!Files.isRegularFile(file)) {
			return result;
		}
		try {
			JsonObject rootObject = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			int schema = rootObject.has("schema") ? rootObject.get("schema").getAsInt() : 0;
			if (schema < CACHE_SCHEMA) {
				TuneSwap.LOG.info("Folder index schema {} < {}, re-probing {}", schema, CACHE_SCHEMA, root);
				return result;
			}
			JsonArray entries = rootObject.getAsJsonArray("entries");
			if (entries == null) {
				return result;
			}
			for (JsonElement element : entries) {
				JsonObject entry = element.getAsJsonObject();
				CachedEntry cached = new CachedEntry();
				cached.path = entry.get("path").getAsString();
				cached.size = entry.get("size").getAsLong();
				cached.modified = entry.get("mtime").getAsLong();
				cached.kind = entry.get("kind").getAsString();
				cached.title = optString(entry, "title");
				cached.artist = optString(entry, "artist");
				cached.album = optString(entry, "album");
				cached.trackNo = entry.has("track") ? entry.get("track").getAsInt() : null;
				cached.durationSec = entry.has("duration") ? entry.get("duration").getAsInt() : null;
				result.put(cached.path, cached);
			}
		} catch (Exception e) {
			TuneSwap.LOG.warn("Ignoring corrupt folder index {}", file);
		}
		return result;
	}

	private static void saveCache(Path root, List<LocalTrack> tracks) {
		JsonObject rootObject = new JsonObject();
		rootObject.addProperty("root", root.toAbsolutePath().toString());
		rootObject.addProperty("schema", CACHE_SCHEMA);
		JsonArray entries = new JsonArray();
		for (LocalTrack track : tracks) {
			JsonObject entry = new JsonObject();
			entry.addProperty("path", track.path());
			entry.addProperty("kind", track.kind().name());
			entry.addProperty("title", track.title());
			entry.addProperty("artist", track.artist());
			entry.addProperty("album", track.album());
			if (track.trackNo() != null) {
				entry.addProperty("track", track.trackNo());
			}
			if (track.durationSec() != null) {
				entry.addProperty("duration", track.durationSec());
			}
			try {
				BasicFileAttributes attributes = Files.readAttributes(Path.of(track.path()), BasicFileAttributes.class);
				entry.addProperty("size", attributes.size());
				entry.addProperty("mtime", attributes.lastModifiedTime().toMillis());
			} catch (IOException e) {
				continue;
			}
			entries.add(entry);
		}
		rootObject.add("entries", entries);

		try {
			Path file = cacheFile(root);
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(rootObject), StandardCharsets.UTF_8);
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot write folder index", e);
		}
	}

	private static String optString(JsonObject obj, String name) {
		if (!obj.has(name) || obj.get(name).isJsonNull()) {
			return null;
		}
		return obj.get(name).getAsString();
	}

	private static final class CachedEntry {
		String path;
		long size;
		long modified;
		String kind;
		String title;
		String artist;
		String album;
		Integer trackNo;
		Integer durationSec;
	}
}
