package com.tuneswap.library;

import com.tuneswap.TuneSwap;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.mixin.WeighedSoundEventsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.Weighted;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runtime index of every {@code music.*} sound event (PLAN §5.3).
 * <p>
 * Nothing is hard coded: the index is rebuilt from the sound registry, so resource packs and
 * data packs that add or replace music pools are picked up automatically.
 */
public final class MusicLibrary {
	public static final String CATEGORY_ALL = "all";
	public static final String CATEGORY_OVERWORLD = "overworld.general";
	public static final String CATEGORY_BIOME = "overworld.biome";
	public static final String CATEGORY_NETHER = "nether";
	public static final String CATEGORY_END = "end";
	public static final String CATEGORY_UNDERWATER = "underwater";
	public static final String CATEGORY_CREATIVE = "creative";
	public static final String CATEGORY_MENU = "menu";
	public static final String CATEGORY_OTHER = "other";

	private static final String[] CATEGORY_ORDER = {
			CATEGORY_OVERWORLD, CATEGORY_BIOME, CATEGORY_NETHER, CATEGORY_END,
			CATEGORY_UNDERWATER, CATEGORY_CREATIVE, CATEGORY_MENU, CATEGORY_OTHER
	};

	private final Map<String, TrackCategory> categories = new LinkedHashMap<>();
	private final Map<String, LibraryTrack> bySoundLocation = new LinkedHashMap<>();
	private final Map<String, Integer> poolToSoundCount = new LinkedHashMap<>();

	private boolean dirty = true;
	private boolean builtOnce;

	public MusicLibrary() {
		for (String id : CATEGORY_ORDER) {
			categories.put(id, new TrackCategory(id, "tuneswap.category." + id.replace('.', '_'), ""));
		}
	}

	public void markDirty() {
		dirty = true;
	}

	public boolean isBuilt() {
		return builtOnce && !dirty;
	}

	public void ensureBuilt() {
		if (dirty) {
			rebuild();
		}
	}

	public Collection<TrackCategory> categories() {
		ensureBuilt();
		return categories.values();
	}

	public TrackCategory category(String id) {
		ensureBuilt();
		if (CATEGORY_ALL.equals(id)) {
			TrackCategory all = new TrackCategory(CATEGORY_ALL, "tuneswap.category.all", "");
			all.addAll(allTracks());
			return all;
		}
		TrackCategory category = categories.get(id);
		if (category != null) {
			return category;
		}
		TrackCategory dynamic = new TrackCategory(id, "tuneswap.category." + id.replace('.', '_'), "");
		return dynamic;
	}

	public LibraryTrack bySound(String soundLocation) {
		ensureBuilt();
		return bySoundLocation.get(soundLocation);
	}

	public List<LibraryTrack> allTracks() {
		ensureBuilt();
		return new ArrayList<>(bySoundLocation.values());
	}

	public int trackCount() {
		return bySoundLocation.size();
	}

	public int poolCount() {
		return poolToSoundCount.size();
	}

	public void rebuild() {
		categories.values().forEach(category -> category.tracks().clear());
		bySoundLocation.clear();
		poolToSoundCount.clear();

		SoundManager soundManager = Minecraft.getInstance().getSoundManager();
		if (soundManager == null) {
			return;
		}

		List<Identifier> eventIds = new ArrayList<>(soundManager.getAvailableSounds());
		Collections.sort(eventIds);

		for (Identifier eventId : eventIds) {
			String path = eventId.getPath();
			if (!path.startsWith("music.")) {
				continue;
			}
			WeighedSoundEvents event = soundManager.getSoundEvent(eventId);
			if (event == null) {
				continue;
			}
			List<Weighted<Sound>> sounds = ((WeighedSoundEventsAccessor) event).tuneswap$getSounds();
			if (sounds == null || sounds.isEmpty()) {
				continue;
			}

			poolToSoundCount.put(eventId.toString(), sounds.size());
			String categoryId = categorize(eventId);
			TrackCategory category = categories.get(categoryId);
			if (category == null) {
				category = new TrackCategory(categoryId, "tuneswap.category." + categoryId.replace('.', '_'), "");
				categories.put(categoryId, category);
			}

			for (Weighted<Sound> weighted : sounds) {
				if (!(weighted instanceof Sound sound)) {
					continue;
				}
				String key = sound.getLocation().toString();
				if (bySoundLocation.containsKey(key)) {
					continue;
				}
				LibraryTrack track = new LibraryTrack(TrackKey.vanilla(key), eventId.toString(), sound.getLocation(), sound.getWeight());
				bySoundLocation.put(key, track);
				category.add(track);
			}
		}

		categories.values().forEach(TrackCategory::sort);
		dirty = false;
		builtOnce = true;
		TuneSwap.LOG.info("Music library built: {} pools, {} unique tracks", poolToSoundCount.size(), bySoundLocation.size());
	}

	/** Maps an event id onto one of the fixed category buckets. */
	public static String categorize(Identifier eventId) {
		String path = eventId.getPath();
		String namespace = eventId.getNamespace();
		if (!"minecraft".equals(namespace)) {
			return CATEGORY_OTHER;
		}
		if (path.equals("music.game")) {
			return CATEGORY_OVERWORLD;
		}
		if (path.startsWith("music.overworld.")) {
			return CATEGORY_BIOME;
		}
		if (path.startsWith("music.nether")) {
			return CATEGORY_NETHER;
		}
		if (path.equals("music.end") || path.equals("music.dragon")) {
			return CATEGORY_END;
		}
		if (path.startsWith("music.under_water")) {
			return CATEGORY_UNDERWATER;
		}
		if (path.startsWith("music.creative")) {
			return CATEGORY_CREATIVE;
		}
		if (path.startsWith("music.menu") || path.startsWith("music.credits")) {
			return CATEGORY_MENU;
		}
		return CATEGORY_OTHER;
	}

	/** Resolves the first concrete {@link Sound} location behind a sound event id, or null. */
	public static Identifier resolveFirstSoundLocation(Identifier eventId) {
		SoundManager soundManager = Minecraft.getInstance().getSoundManager();
		if (soundManager == null) {
			return null;
		}
		WeighedSoundEvents event = soundManager.getSoundEvent(eventId);
		if (event == null) {
			return null;
		}
		List<Weighted<Sound>> sounds = ((WeighedSoundEventsAccessor) event).tuneswap$getSounds();
		if (sounds == null) {
			return null;
		}
		for (Weighted<Sound> weighted : sounds) {
			if (weighted instanceof Sound sound) {
				return sound.getLocation();
			}
		}
		return null;
	}
}
