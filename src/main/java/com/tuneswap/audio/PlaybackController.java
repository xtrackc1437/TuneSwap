package com.tuneswap.audio;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.library.JukeboxLibrary;
import com.tuneswap.library.LibraryTrack;
import com.tuneswap.library.MusicLibrary;
import com.tuneswap.metadata.TrackMeta;
import com.tuneswap.mixin.MusicManagerAccessor;
import com.tuneswap.playlist.QueueState;
import com.tuneswap.playlist.RepeatMode;
import com.tuneswap.system.SystemSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundSource;

import java.util.ArrayList;
import java.util.List;

/**
 * Owns the four state machine of PLAN §5.2 and drives all music switching through the vanilla
 * {@link MusicManager}, so fades, the MUSIC channel gain and the now-playing toast stay intact.
 */
public final class PlaybackController {
	private static final long START_GRACE_MS = 1000L;

	private final VirtualTrackRegistry registry = new VirtualTrackRegistry();
	private final QueueState queue = new QueueState();
	private final List<Identifier> musicEventCache = new ArrayList<>();

	private PlaybackMode mode = PlaybackMode.AUTO;
	private TrackKey current;
	private Music currentMusic;
	private long startedAtMs;
	private long lastActiveAtMs;
	private boolean pausedByPriority;
	private float duckTarget = 1.0F;
	private float duckCurrent = 1.0F;
	private int revision;

	public QueueState queue() {
		return queue;
	}

	public PlaybackMode mode() {
		return mode;
	}

	public TrackKey currentTrack() {
		return current;
	}

	public VirtualTrackRegistry registry() {
		return registry;
	}

	public int revision() {
		return revision;
	}

	public void init() {
		TuneSwapConfig config = TuneSwapClient.CONFIG;
		mode = PlaybackMode.byName(config.mode, PlaybackMode.AUTO);
		queue.setRepeat(RepeatMode.byName(config.playlists.repeat, RepeatMode.OFF));
		queue.setShuffle(config.playlists.shuffle, config.playlists.shuffle_seed);
		if (config.playlists.restore_queue_on_launch) {
			TuneSwapClient.PLAYLISTS.loadQueue(queue);
		}
		TuneSwap.LOG.info("Playback controller ready (mode={}, queue={})", mode, queue.size());
	}

	// ------------------------------------------------------------------ mode

	public void setMode(PlaybackMode newMode) {
		if (newMode == null || newMode == mode) {
			return;
		}
		PlaybackMode previous = mode;
		killAllMusic();
		mode = newMode;
		current = null;
		currentMusic = null;
		pausedByPriority = false;
		duckTarget = 1.0F;
		duckCurrent = 1.0F;
		TuneSwapClient.CONFIG.mode = mode.name();
		TuneSwapClient.CONFIG.save();
		revision++;

		if (mode == PlaybackMode.SYSTEM) {
			TuneSwapClient.SYSTEM.start();
		} else if (previous == PlaybackMode.SYSTEM) {
			TuneSwapClient.SYSTEM.stop();
		}

		if (mode == PlaybackMode.LOCKED) {
			TrackKey next = queue.current();
			if (next == null) {
				next = queue.moveNext(false);
			}
			if (next != null) {
				startTrack(next);
			}
		}
		TuneSwap.LOG.info("Playback mode {} -> {}", previous, mode);
	}

	public void toggleLocked() {
		setMode(mode == PlaybackMode.LOCKED ? PlaybackMode.AUTO : PlaybackMode.LOCKED);
	}

	// ------------------------------------------------------------------ playback

	/** Plays one specific track right away (used by the GUI / commands for preview). */
	public boolean playTrack(TrackKey key) {
		if (key == null) {
			return false;
		}
		if (mode != PlaybackMode.LOCKED) {
			setMode(PlaybackMode.LOCKED);
			if (mode != PlaybackMode.LOCKED) {
				return false;
			}
		}
		startTrack(key);
		return current != null;
	}

	/** Loads a list of tracks into the queue and starts playing from the top. */
	public boolean playQueueOf(List<TrackKey> keys, String originName) {
		if (keys == null || keys.isEmpty()) {
			return false;
		}
		if (mode != PlaybackMode.LOCKED) {
			setMode(PlaybackMode.LOCKED);
		}
		queue.setEntries(new ArrayList<>(keys));
		TrackKey first = queue.select(0);
		if (first == null) {
			return false;
		}
		startTrack(first);
		TuneSwap.LOG.info("Loaded {} tracks into the queue ({})", keys.size(), originName);
		return true;
	}

	public void stop() {
		killAllMusic();
		current = null;
		currentMusic = null;
		startedAtMs = 0L;
		revision++;
	}

	public void next() {
		if (mode != PlaybackMode.LOCKED) {
			return;
		}
		TrackKey key = queue.moveNext(false);
		if (key == null) {
			stop();
			return;
		}
		startTrack(key);
	}

	public void previous() {
		if (mode != PlaybackMode.LOCKED) {
			return;
		}
		TrackKey key = queue.movePrevious();
		if (key == null) {
			return;
		}
		startTrack(key);
	}

	public void setRepeat(RepeatMode repeat) {
		queue.setRepeat(repeat);
		TuneSwapClient.CONFIG.playlists.repeat = repeat.name();
		TuneSwapClient.CONFIG.save();
		revision++;
	}

	public void setShuffle(boolean shuffle) {
		long seed = shuffle ? System.nanoTime() : TuneSwapClient.CONFIG.playlists.shuffle_seed;
		queue.setShuffle(shuffle, seed);
		TuneSwapClient.CONFIG.playlists.shuffle = shuffle;
		TuneSwapClient.CONFIG.playlists.shuffle_seed = seed;
		TuneSwapClient.CONFIG.save();
		revision++;
	}

	private void startTrack(TrackKey key) {
		Music music = registry.musicFor(key, TuneSwapClient.CONFIG.playback.min_delay_ticks,
				TuneSwapClient.CONFIG.playback.max_delay_ticks, true);
		if (music == null) {
			TuneSwap.LOG.warn("Cannot build a virtual music event for {}", key.asString());
			current = null;
			currentMusic = null;
			lastActiveAtMs = System.currentTimeMillis();
			return;
		}

		MusicManager manager = Minecraft.getInstance().getMusicManager();
		if (manager == null) {
			return;
		}
		manager.stopPlaying();
		manager.startPlaying(music);

		current = key;
		currentMusic = music;
		startedAtMs = System.currentTimeMillis();
		lastActiveAtMs = startedAtMs;
		pausedByPriority = false;
		revision++;
	}

	// ------------------------------------------------------------------ tick

	public void tick() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.getMusicManager() == null) {
			return;
		}

		updateDuck();

		if (mode != PlaybackMode.LOCKED) {
			return;
		}

		MusicManager manager = minecraft.getMusicManager();
		SoundManager soundManager = minecraft.getSoundManager();
		SoundInstance playing = ((MusicManagerAccessor) manager).tuneswap$getCurrentMusic();
		boolean active = playing != null && soundManager != null && soundManager.isActive(playing);

		long now = System.currentTimeMillis();
		if (active) {
			lastActiveAtMs = now;
			return;
		}
		if (now - lastActiveAtMs < START_GRACE_MS) {
			return;
		}

		// The current track finished (stream exhausted) - move on.
		TrackKey nextKey = queue.moveNext(true);
		if (nextKey == null) {
			current = null;
			currentMusic = null;
			startedAtMs = 0L;
			revision++;
			return;
		}
		startTrack(nextKey);
	}

	private void updateDuck() {
		float step = 0.1F;
		if (Math.abs(duckTarget - duckCurrent) < 0.01F) {
			if (duckCurrent != duckTarget) {
				duckCurrent = duckTarget;
				revision++;
			}
			return;
		}
		duckCurrent += Math.signum(duckTarget - duckCurrent) * Math.min(step, Math.abs(duckTarget - duckCurrent));
		revision++;
	}

	// ------------------------------------------------------------------ priority hooks

	public void setDuckTarget(float target) {
		duckTarget = Math.max(0.0F, Math.min(1.0F, target));
	}

	public float duckFactor() {
		return duckCurrent;
	}

	public void setPausedByPriority(boolean paused) {
		if (pausedByPriority == paused) {
			return;
		}
		pausedByPriority = paused;
		revision++;
	}

	public boolean pausedByPriority() {
		return pausedByPriority;
	}

	/** Stops every MUSIC-source sound so that only one BGM can ever exist (PLAN §5.6). */
	public void killAllMusic() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		MusicManager manager = minecraft.getMusicManager();
		if (manager != null) {
			manager.stopPlaying();
		}
		SoundManager soundManager = minecraft.getSoundManager();
		if (soundManager == null) {
			return;
		}
		if (musicEventCache.isEmpty()) {
			for (Identifier id : soundManager.getAvailableSounds()) {
				if (id.getPath().startsWith("music.")) {
					musicEventCache.add(id);
				}
			}
		}
		for (Identifier id : musicEventCache) {
			soundManager.stop(id, SoundSource.MUSIC);
		}
	}

	// ------------------------------------------------------------------ hooks for mixins

	/** Called from {@code MinecraftMixin} - null means "vanilla or silence". */
	public Music situationalMusic() {
		return switch (mode) {
			case AUTO -> null;
			case OFF, SYSTEM -> null;
			case LOCKED -> currentMusic;
		};
	}

	/** Called from {@code MusicManagerMixin} - text shown by the vanilla now-playing toast. */
	public String currentMusicTranslationKey(String original) {
		if (mode == PlaybackMode.SYSTEM) {
			SystemSession session = TuneSwapClient.SYSTEM.session();
			if (session != null) {
				String text = session.displayLine();
				return text == null ? original : text.replace("%", "\uFF05");
			}
			return original;
		}
		return original;
	}

	// ------------------------------------------------------------------ view

	public NowPlaying snapshot() {
		if (mode == PlaybackMode.SYSTEM) {
			SystemSession session = TuneSwapClient.SYSTEM.session();
			if (session == null || !session.hasContent()) {
				return new NowPlaying(null, "", "", "", null, null, "system", false, "tuneswap.hint.system_idle");
			}
			// The sidecar only reports a position sample; extrapolate it so the HUD progress
			// keeps moving between polls (PLAN §5.14.3).
			return new NowPlaying(null, session.title(), session.artist(), session.album(),
					session.durationSec(), session.currentPositionSec(), "system", session.playing(), null);
		}

		if (current == null) {
			return NowPlaying.IDLE;
		}

		TrackMeta meta = metadataFor(current);
		Integer duration = meta.durationSec();
		Integer position = null;
		if (duration != null && startedAtMs > 0L) {
			position = (int) Math.min(duration, (System.currentTimeMillis() - startedAtMs) / 1000L);
		}

		return new NowPlaying(
				current,
				meta.displayTitle(titleFallback(current)),
				meta.artist() == null ? "" : meta.artist(),
				meta.album() == null ? "" : meta.album(),
				duration,
				position,
				mode == PlaybackMode.LOCKED ? "queue" : "vanilla",
				mode == PlaybackMode.LOCKED && !pausedByPriority,
				null);
	}

	public TrackMeta metadataFor(TrackKey key) {
		if (key == null) {
			return TrackMeta.EMPTY;
		}
		if (key.isVanilla()) {
			Identifier sound = Identifier.tryParse(key.id());
			if (sound == null) {
				return TrackMeta.EMPTY;
			}
			TrackMeta meta = TuneSwapClient.METADATA.forSound(sound);
			if (meta.durationSec() == null) {
				JukeboxLibrary.DiscEntry disc = TuneSwapClient.JUKEBOX.findBySound(sound.toString());
				if (disc != null) {
					meta = TuneSwapClient.METADATA.forDisc(disc.songId(), disc.description(), disc.lengthSeconds());
				}
			}
			return meta;
		}
		return TuneSwapClient.LOCAL.metaFor(key);
	}

	public String titleFallback(TrackKey key) {
		if (key == null) {
			return "";
		}
		if (key.isVanilla()) {
			LibraryTrack track = TuneSwapClient.LIBRARY.bySound(key.id());
			if (track != null) {
				return track.soundLocation().getPath();
			}
			return key.id();
		}
		String name = key.id().replace('\\', '/');
		int slash = name.lastIndexOf('/');
		return slash >= 0 ? name.substring(slash + 1) : name;
	}

	/** Display line used by the toast mixin for local files as well. */
	public String displayLine() {
		NowPlaying info = snapshot();
		if (!info.hasTrack() && info.hint() != null) {
			return null;
		}
		if (info.artist().isBlank()) {
			return info.title();
		}
		return info.artist() + " - " + info.title();
	}

	public MusicLibrary library() {
		return TuneSwapClient.LIBRARY;
	}
}
