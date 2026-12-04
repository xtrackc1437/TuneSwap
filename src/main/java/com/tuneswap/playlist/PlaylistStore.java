package com.tuneswap.playlist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tuneswap.TuneSwap;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Playlist persistence: one JSON file per playlist plus a queue snapshot, all written atomically with
 * a {@code .bak} of the previous revision (PLAN §5.8).
 */
public final class PlaylistStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private final Map<String, Playlist> playlists = new LinkedHashMap<>();

	public Path playlistsDir() {
		return TuneSwapConfig.configDir().resolve("playlists");
	}

	public Path queueFile() {
		return TuneSwapConfig.configDir().resolve("queue.json");
	}

	public void load() {
		playlists.clear();
		Path dir = playlistsDir();
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot create playlist directory {}", dir, e);
			return;
		}

		try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
			for (Path file : stream) {
				try {
					Playlist playlist = readPlaylist(file);
					if (playlist != null) {
						playlists.put(playlist.id(), playlist);
					}
				} catch (Exception e) {
					TuneSwap.LOG.warn("Skipping unreadable playlist {}", file, e);
				}
			}
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot list playlist directory", e);
		}
		TuneSwap.LOG.info("Loaded {} playlists", playlists.size());
	}

	public Collection<Playlist> all() {
		return playlists.values();
	}

	public Playlist byId(String id) {
		return playlists.get(id);
	}

	public Playlist create(String name) {
		Playlist playlist = new Playlist(UUID.randomUUID().toString(), name);
		playlists.put(playlist.id(), playlist);
		save(playlist);
		return playlist;
	}

	public Playlist copy(String id) {
		Playlist source = playlists.get(id);
		if (source == null) {
			return null;
		}
		Playlist copy = new Playlist(UUID.randomUUID().toString(), source.name() + " (copy)");
		copy.entries().addAll(source.entries());
		playlists.put(copy.id(), copy);
		save(copy);
		return copy;
	}

	public boolean delete(String id) {
		Playlist removed = playlists.remove(id);
		if (removed == null) {
			return false;
		}
		try {
			Files.deleteIfExists(playlistsDir().resolve(id + ".json"));
			Files.deleteIfExists(playlistsDir().resolve(id + ".json.bak"));
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot delete playlist file {}", id, e);
		}
		return true;
	}

	public void save(Playlist playlist) {
		JsonObject root = new JsonObject();
		root.addProperty("schema", 1);
		root.addProperty("id", playlist.id());
		root.addProperty("name", playlist.name());
		root.addProperty("createdAt", playlist.createdAt());
		root.addProperty("updatedAt", playlist.updatedAt());

		JsonArray entries = new JsonArray();
		for (TrackKey key : playlist.entries()) {
			entries.add(key.asString());
		}
		root.add("entries", entries);

		writeAtomically(playlistsDir().resolve(playlist.id() + ".json"), GSON.toJson(root));
	}

	public void saveQueue(QueueState queue) {
		JsonObject root = new JsonObject();
		root.addProperty("schema", 1);
		root.addProperty("cursor", queue.cursor());
		root.addProperty("repeat", queue.repeat().name());
		root.addProperty("shuffle", queue.shuffle());
		root.addProperty("seed", queue.shuffleSeed());

		JsonArray entries = new JsonArray();
		for (TrackKey key : queue.entries()) {
			entries.add(key.asString());
		}
		root.add("entries", entries);

		writeAtomically(queueFile(), GSON.toJson(root));
	}

	public boolean loadQueue(QueueState queue) {
		Path file = queueFile();
		if (!Files.isRegularFile(file)) {
			return false;
		}
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			List<TrackKey> keys = readKeys(root.getAsJsonArray("entries"));
			queue.setEntries(keys);
			queue.setRepeat(RepeatMode.byName(getString(root, "repeat"), RepeatMode.OFF));
			boolean shuffle = root.has("shuffle") && root.get("shuffle").getAsBoolean();
			long seed = root.has("seed") ? root.get("seed").getAsLong() : 0L;
			queue.setShuffle(shuffle, seed);
			queue.setCursor(root.has("cursor") ? root.get("cursor").getAsInt() : -1);
			return true;
		} catch (Exception e) {
			TuneSwap.LOG.warn("Cannot read queue snapshot, ignoring", e);
			return false;
		}
	}

	// ------------------------------------------------------------------

	private Playlist readPlaylist(Path file) throws IOException {
		JsonObject root;
		try {
			root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (Exception primary) {
			Path backup = file.resolveSibling(file.getFileName() + ".bak");
			if (!Files.isRegularFile(backup)) {
				throw primary;
			}
			TuneSwap.LOG.warn("Playlist {} is corrupt, restoring from {}", file, backup);
			root = JsonParser.parseString(Files.readString(backup, StandardCharsets.UTF_8)).getAsJsonObject();
		}

		String id = getString(root, "id");
		if (id == null) {
			id = file.getFileName().toString().replace(".json", "");
		}
		Playlist playlist = new Playlist(id, getString(root, "name"));
		playlist.setCreatedAt(root.has("createdAt") ? root.get("createdAt").getAsLong() : System.currentTimeMillis());
		playlist.setUpdatedAt(root.has("updatedAt") ? root.get("updatedAt").getAsLong() : playlist.createdAt());
		playlist.entries().addAll(readKeys(root.getAsJsonArray("entries")));
		return playlist;
	}

	private static List<TrackKey> readKeys(JsonArray array) {
		List<TrackKey> keys = new ArrayList<>();
		if (array == null) {
			return keys;
		}
		for (JsonElement element : array) {
			TrackKey key = TrackKey.parse(element.getAsString());
			if (key != null) {
				keys.add(key);
			}
		}
		return keys;
	}

	private static String getString(JsonObject root, String name) {
		if (root == null || !root.has(name) || root.get(name).isJsonNull()) {
			return null;
		}
		return root.get(name).getAsString();
	}

	private void writeAtomically(Path target, String content) {
		try {
			Files.createDirectories(target.getParent());
			if (Files.isRegularFile(target)) {
				Files.copy(target, target.resolveSibling(target.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
			}
			Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
			Files.writeString(tmp, content, StandardCharsets.UTF_8);
			try {
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicUnsupported) {
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot write {}", target, e);
		}
	}
}
