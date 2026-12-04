package com.tuneswap.local;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.metadata.TrackMeta;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns the "local folder playlist" feature (PLAN §5.15): picking a folder, scanning it in the
 * background and exposing the result as a read-only playlist.
 */
public final class LocalMusicService {
	private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "TuneSwap-LocalScan");
		thread.setDaemon(true);
		return thread;
	});
	private final AtomicBoolean cancelRequested = new AtomicBoolean();

	private volatile List<LocalTrack> tracks = List.of();
	private volatile boolean scanning;
	private volatile String statusLine = "";
	private volatile String rootPath = "";

	public List<LocalTrack> tracks() {
		return tracks;
	}

	public boolean isScanning() {
		return scanning;
	}

	public String statusLine() {
		return statusLine;
	}

	public String rootPath() {
		return rootPath;
	}

	public void pickAndLoad() {
		FolderPicker.pickFolder((folder, error) -> {
			if (error != null) {
				statusLine = "error: " + error;
				TuneSwap.LOG.warn("Folder picker error: {}", error);
				return;
			}
			if (folder == null) {
				statusLine = "cancelled";
				return;
			}
			loadFolder(folder, true);
		});
	}

	public void loadFolder(Path folder, boolean playAfterScan) {
		if (scanning) {
			statusLine = "already scanning";
			return;
		}
		TuneSwapConfig config = TuneSwapClient.CONFIG;
		config.local.last_folder = folder.toAbsolutePath().toString();
		config.save();

		rootPath = folder.toAbsolutePath().toString();
		scanning = true;
		cancelRequested.set(false);
		statusLine = "scanning";

		executor.execute(() -> {
			long started = System.currentTimeMillis();
			FolderIndex.Result result = FolderIndex.scan(
					folder,
					config.local.recursive,
					new ArrayList<>(config.local.extensions),
					config.local.max_files,
					config.local.filename_fallback,
					cancelRequested::get);

			List<LocalTrack> scanned = result.tracks();
			tracks = scanned;
			scanning = false;
			statusLine = String.format("%d tracks (%d skipped, %d denied, %d ms)%s",
					scanned.size(), result.skipped(), result.denied(),
					System.currentTimeMillis() - started, result.capped() ? " [capped]" : "");
			TuneSwap.LOG.info("Folder scan finished: {}", statusLine);

			if (playAfterScan && !scanned.isEmpty()) {
				Minecraft.getInstance().execute(() -> {
					List<TrackKey> keys = new ArrayList<>();
					for (LocalTrack track : scanned) {
						if (track.playable()) {
							keys.add(track.key());
						}
					}
					if (!keys.isEmpty()) {
						TuneSwapClient.CONTROLLER.playQueueOf(keys, "folder:" + folder.getFileName());
					}
				});
			}
		});
	}

	public void cancel() {
		cancelRequested.set(true);
	}

	public LocalTrack find(String absolutePath) {
		for (LocalTrack track : tracks) {
			if (track.path().equals(absolutePath)) {
				return track;
			}
		}
		return null;
	}

	public TrackMeta metaFor(TrackKey key) {
		if (key == null || !key.isFile()) {
			return TrackMeta.EMPTY;
		}
		LocalTrack track = find(key.id());
		if (track == null) {
			return TrackMeta.EMPTY;
		}
		return new TrackMeta(track.title(), track.artist(), track.album(), track.trackNo(), track.durationSec());
	}

	public List<TrackKey> playableKeys() {
		List<TrackKey> keys = new ArrayList<>();
		for (LocalTrack track : tracks) {
			if (track.playable()) {
				keys.add(track.key());
			}
		}
		return keys;
	}

	public void shutdown() {
		cancel();
		executor.shutdownNow();
	}
}
