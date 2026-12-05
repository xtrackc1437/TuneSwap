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
import net.minecraft.network.chat.Component;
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
	/** How long a track may look idle before we call it dead even though the duration says otherwise. */
	private static final long STALL_TIMEOUT_MS = 5000L;
	/**
	 * A dead sound engine (the old 24-bit WAV failure left every channel broken) used to make the
	 * watchdog skip through the whole queue, one track every five seconds, with nothing audible.
	 * After this many consecutive failures playback stops and says so.
	 */
	private static final int MAX_CONSECUTIVE_STALLS = 3;

	private final VirtualTrackRegistry registry = new VirtualTrackRegistry();
	private final QueueState queue = new QueueState();
	private final List<Identifier> musicEventCache = new ArrayList<>();

	private PlaybackMode mode = PlaybackMode.AUTO;
	private TrackKey current;
	private Music currentMusic;
	private long startedAtMs;
	private long expectedEndMs;
	private long lastActiveAtMs;
	private boolean pausedByPriority;
	private float duckTarget = 1.0F;
	private float duckCurrent = 1.0F;
	private int revision;
	private int consecutiveStalls;
	/** Set by {@link #stop()}: the queue is parked, so the watchdog must not pull the next track. */
	private boolean stopped;
	/** When > 0, the current track is re-checked after a dimension change (see onLevelChanged). */
	private long resumeAtMs;
	/** One automatic restart per track before the watchdog gives up on it. */
	private boolean restartAttempted;

	/** One-entry caches for the per-frame reads from the HUD; reset whenever the track changes. */
	private TrackKey cachedMetaKey;
	private TrackMeta cachedMeta = TrackMeta.EMPTY;
	private TrackKey cachedFallbackKey;
	private String cachedFallback = "";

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
		applyMode(newMode, true);
	}

	/**
	 * @param resumeQueue when true and the new mode is LOCKED, playback restarts from the queue
	 *                    cursor (that is what {@code /ts lock} should do). Callers that are about
	 *                    to start a specific track pass false, otherwise the queue head is started
	 *                    and immediately replaced - an audible double start.
	 */
	private void applyMode(PlaybackMode newMode, boolean resumeQueue) {
		if (newMode == null || newMode == mode) {
			return;
		}
		PlaybackMode previous = mode;
		killAllMusic();
		mode = newMode;
		current = null;
		currentMusic = null;
		startedAtMs = 0L;
		expectedEndMs = 0L;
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

		if (mode == PlaybackMode.LOCKED && resumeQueue) {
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

	/** Plays one specific track right away (used by commands and single selections). */
	public boolean playTrack(TrackKey key) {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
		if (key == null) {
			return false;
		}
		if (!ensureLocked()) {
			return false;
		}
		// The queue is the single source of truth for "what is playing": without an entry here
		// tick() would treat the track as already finished one second after it started.
		List<TrackKey> single = new ArrayList<>(1);
		single.add(key);
		queue.setEntries(single);
		queue.select(0);
		startTrack(key);
		return current != null;
	}

	/**
	 * Plays {@code keys} starting at {@code index} - used by the GUI so that clicking a row also
	 * enqueues the rest of the visible list instead of a one-off track.
	 */
	public boolean playListFrom(List<TrackKey> keys, int index) {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
		if (keys == null || keys.isEmpty() || index < 0 || index >= keys.size()) {
			return false;
		}
		if (!ensureLocked()) {
			return false;
		}
		queue.setEntries(new ArrayList<>(keys));
		TrackKey first = queue.select(index);
		if (first == null) {
			return false;
		}
		startTrack(first);
		revision++;
		return current != null;
	}

	private boolean ensureLocked() {
		if (mode == PlaybackMode.LOCKED) {
			return true;
		}
		// Do not let the mode switch start the queue head: the caller starts a specific track
		// right after this (previously that produced two startPlaying calls per click).
		applyMode(PlaybackMode.LOCKED, false);
		return mode == PlaybackMode.LOCKED;
	}

	/**
	 * Inserts {@code key} right after the current track ("play next"). When nothing is playing the
	 * track starts immediately, so the menu entry always has an audible effect.
	 */
	public boolean playNext(TrackKey key) {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
		if (key == null) {
			return false;
		}
		int insertion = queue.cursor() < 0 ? 0 : queue.cursor() + 1;
		queue.addNext(key);
		revision++;
		if (current == null) {
			TrackKey first = queue.select(insertion);
			if (first == null) {
				return false;
			}
			ensureLocked();
			startTrack(first);
		}
		return true;
	}

	/** Starts the queue at {@code index} without touching its contents (queue view). */
	public boolean playQueueIndex(int index) {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
		TrackKey key = queue.select(index);
		if (key == null) {
			return false;
		}
		ensureLocked();
		startTrack(key);
		revision++;
		return current != null;
	}

	/** Loads a list of tracks into the queue and starts playing from the top. */
	public boolean playQueueOf(List<TrackKey> keys, String originName) {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
		if (keys == null || keys.isEmpty()) {
			return false;
		}
		if (mode != PlaybackMode.LOCKED) {
			applyMode(PlaybackMode.LOCKED, false);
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
		// killAllMusic stops the instance we started as well (see its javadoc); a streaming sound
		// outlives the level / mode that started it unless it is stopped explicitly.
		killAllMusic();
		stopped = true;
		current = null;
		currentMusic = null;
		startedAtMs = 0L;
		expectedEndMs = 0L;
		lastActiveAtMs = 0L;
		pausedByPriority = false;
		cachedMetaKey = null;
		cachedFallbackKey = null;
		revision++;
	}

	/**
	 * Called when the client level object changes (dimension change, respawn, joining). The sound
	 * engine drops streaming channels that belong to the old level, so the current track is checked
	 * again shortly afterwards and restarted if it did not survive.
	 */
	public void onLevelChanged() {
		if (mode == PlaybackMode.LOCKED && current != null) {
			resumeAtMs = System.currentTimeMillis() + 1500L;
		}
	}

	public void next() {
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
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
		consecutiveStalls = 0; // an explicit play attempt clears the stall guard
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
		stopped = false;
		restartAttempted = false;
		resumeAtMs = 0L;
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

		Minecraft client = Minecraft.getInstance();
		SoundInstance instance = ((MusicManagerAccessor) manager).tuneswap$getCurrentMusic();
		boolean activeNow = instance != null && client.getSoundManager() != null
				&& client.getSoundManager().isActive(instance);
		String resolved = instance == null ? "none"
				: instance.getIdentifier() + " -> " + (instance.getSound() == null ? "?" : instance.getSound().getLocation());
		TuneSwap.LOG.info("Playback started: {} instance={} active={}",
				key.asString(), resolved, activeNow);

		cachedMetaKey = null;
		cachedFallbackKey = null;
		current = key;
		currentMusic = music;
		startedAtMs = System.currentTimeMillis();
		lastActiveAtMs = startedAtMs;
		pausedByPriority = false;
		// Metadata duration is the only trustworthy "when does this end" signal: the sound engine
		// reports a track as inactive while a stream is still opening, which used to look like
		// "finished" one second after the click.
		TrackMeta meta = metadataFor(key);
		Integer duration = meta.durationSec();
		expectedEndMs = duration != null && duration > 0 ? startedAtMs + duration * 1000L : 0L;
		revision++;
	}

	// ------------------------------------------------------------------ tick

	public void tick() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || minecraft.getMusicManager() == null) {
			return;
		}

		updateDuck();

		if (mode != PlaybackMode.LOCKED || stopped) {
			return;
		}

		MusicManager manager = minecraft.getMusicManager();
		SoundManager soundManager = minecraft.getSoundManager();
		SoundInstance playing = ((MusicManagerAccessor) manager).tuneswap$getCurrentMusic();
		boolean active = playing != null && soundManager != null && soundManager.isActive(playing);

		long now = System.currentTimeMillis();
		if (active) {
			lastActiveAtMs = now;
			consecutiveStalls = 0;
			resumeAtMs = 0L;
			return;
		}
		if (resumeAtMs > 0L && now >= resumeAtMs) {
			resumeAtMs = 0L;
			if (current != null) {
				// The level swap killed the stream: restart the same track instead of skipping it.
				TuneSwap.LOG.info("Resuming {} after a level change", current.asString());
				startTrack(current);
				return;
			}
		}
		long silentFor = now - lastActiveAtMs;
		if (silentFor < START_GRACE_MS) {
			return;
		}

		// "Not active" only means "finished" when the metadata says the track should be over.
		// Opening a stream (or the first few ticks after a click) also reports inactive.
		boolean shouldStillBePlaying = expectedEndMs > 0L && now < expectedEndMs - 1000L;
		// A track that never became active even once also counts as a failure, even without a known
		// duration - otherwise a queue of unplayable files is skipped through silently.
		boolean neverStarted = startedAtMs > 0L && lastActiveAtMs == startedAtMs;
		if ((shouldStillBePlaying || neverStarted) && silentFor < STALL_TIMEOUT_MS) {
			return;
		}
		if (shouldStillBePlaying || neverStarted) {
			if (!restartAttempted && current != null) {
				// One retry per track: a transient stall (level change, engine hiccup) should not
				// cost the listener the track.
				TuneSwap.LOG.info("Restarting {} after it went silent", current.asString());
				startTrack(current);
				restartAttempted = true; // startTrack resets it, this retry must not reset the guard
				return;
			}
			consecutiveStalls++;
			TuneSwap.LOG.warn("Track {} went silent {} ms after start (expected {} ms): the sound engine "
							+ "did not start it, advancing",
					current == null ? "?" : current.asString(), now - startedAtMs, expectedEndMs - startedAtMs);
			if (consecutiveStalls >= MAX_CONSECUTIVE_STALLS) {
				TuneSwap.LOG.error("The sound engine refused {} tracks in a row; stopping instead of "
						+ "skipping through the rest of the queue", consecutiveStalls);
				consecutiveStalls = 0;
				current = null;
				currentMusic = null;
				startedAtMs = 0L;
				expectedEndMs = 0L;
				lastActiveAtMs = 0L;
				cachedMetaKey = null;
				cachedFallbackKey = null;
				revision++;
				Minecraft client = Minecraft.getInstance();
				if (client != null && client.player != null) {
					client.player.sendOverlayMessage(
							Component.translatable("tuneswap.error.stalled", MAX_CONSECUTIVE_STALLS));
				}
				return;
			}
		}

		// The current track finished (stream exhausted) - move on.
		TrackKey nextKey = queue.moveNext(true);
		if (nextKey == null) {
			current = null;
			currentMusic = null;
			startedAtMs = 0L;
			expectedEndMs = 0L;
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

	/**
	 * Stops every MUSIC-source sound so that only one BGM can ever exist (PLAN §5.6).
	 * <p>
	 * The vanilla music event ids are not enough: our own tracks are streamed under
	 * {@code tuneswap:custom/...}, which no {@code music.*} sweep will ever match. The instance has
	 * to be taken from {@link MusicManager} <b>before</b> {@code stopPlaying()} clears it, otherwise
	 * the channel keeps streaming - that is why switching to SYSTEM mode (or leaving the world) left
	 * the previous track audible.
	 */
	public void killAllMusic() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null) {
			return;
		}
		MusicManager manager = minecraft.getMusicManager();
		SoundManager soundManager = minecraft.getSoundManager();
		SoundInstance playing = manager == null ? null : ((MusicManagerAccessor) manager).tuneswap$getCurrentMusic();
		if (manager != null) {
			manager.stopPlaying();
		}
		if (soundManager == null) {
			return;
		}
		if (playing != null) {
			try {
				soundManager.stop(playing);
			} catch (Exception e) {
				TuneSwap.LOG.debug("Cannot stop the current music instance", e);
			}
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
				return text == null ? original : escape(text);
			}
			return original;
		}
		// Queued and local tracks play through a synthetic music event whose id is
		// "tuneswap.custom.<hash>"; without this the vanilla toast printed exactly that id.
		if (current != null) {
			NowPlaying info = snapshot();
			if (info.hasTrack() && !info.title().isBlank()) {
				return escape(info.artist().isBlank() ? info.title() : info.title() + " - " + info.artist());
			}
		}
		return original;
	}

	/**
	 * The toast renders this string with {@code Component.translatable(...)}, so it is a translation
	 * key in practice: a literal '%' would be read as a format specifier.
	 */
	private static String escape(String text) {
		return text.replace("%", "\uFF05");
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

	/**
	 * Metadata lookup with a one-entry cache. The HUD asks for this every frame, and the local
	 * library used to be searched with a linear scan while the vanilla path parsed an
	 * {@link Identifier} per call.
	 */
	public TrackMeta metadataFor(TrackKey key) {
		if (key == null) {
			return TrackMeta.EMPTY;
		}
		if (key.equals(cachedMetaKey)) {
			return cachedMeta;
		}
		TrackMeta meta = lookupMetadata(key);
		cachedMetaKey = key;
		cachedMeta = meta;
		return meta;
	}

	private TrackMeta lookupMetadata(TrackKey key) {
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
		if (key.equals(cachedFallbackKey)) {
			return cachedFallback;
		}
		String fallback = lookupFallback(key);
		cachedFallbackKey = key;
		cachedFallback = fallback;
		return fallback;
	}

	private String lookupFallback(TrackKey key) {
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
