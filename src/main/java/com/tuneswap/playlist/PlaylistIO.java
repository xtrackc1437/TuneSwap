package com.tuneswap.playlist;

import com.tuneswap.TuneSwap;
import com.tuneswap.audio.TrackKey;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * M3U8 import / export (PLAN §5.8 M6). Vanilla and local entries are written as {@code #TS:} comment
 * lines carrying the {@link TrackKey}, so a round trip is lossless; plain paths are accepted on
 * import for interoperability with ordinary playlist files.
 */
public final class PlaylistIO {
	private static final String TAG = "#TS:";

	private PlaylistIO() {
	}

	public static Path exportM3U8(Playlist playlist, Path directory) throws IOException {
		Files.createDirectories(directory);
		Path target = directory.resolve(sanitize(playlist.name()) + ".m3u8");

		StringBuilder builder = new StringBuilder();
		builder.append("#EXTM3U\n");
		builder.append("#PLAYLIST:").append(playlist.name()).append('\n');
		for (TrackKey key : playlist.entries()) {
			builder.append(TAG).append(key.asString()).append('\n');
			builder.append(key.id()).append('\n');
		}
		Files.writeString(target, builder.toString(), StandardCharsets.UTF_8);
		return target;
	}

	public static List<TrackKey> importM3U8(Path file) throws IOException {
		List<TrackKey> keys = new ArrayList<>();
		for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			String line = raw.trim();
			if (line.isEmpty()) {
				continue;
			}
			if (line.startsWith(TAG)) {
				TrackKey key = TrackKey.parse(line.substring(TAG.length()));
				if (key != null) {
					keys.add(key);
				}
				continue;
			}
			if (line.startsWith("#")) {
				continue;
			}
			keys.add(TrackKey.file(line));
		}
		TuneSwap.LOG.info("Imported {} entries from {}", keys.size(), file);
		return keys;
	}

	private static String sanitize(String name) {
		String cleaned = name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
		return cleaned.isEmpty() ? "playlist" : cleaned;
	}
}
