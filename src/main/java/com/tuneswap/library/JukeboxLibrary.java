package com.tuneswap.library;

import com.tuneswap.TuneSwap;
import com.tuneswap.audio.TrackKey;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.JukeboxSong;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Reads the {@code jukebox_song} registry (PLAN §5.3). Requires a loaded level because client
 * registries only exist once a world is joined.
 */
public final class JukeboxLibrary {
	public record DiscEntry(TrackKey key, Identifier songId, Component description, int lengthSeconds, Identifier soundLocation) {
	}

	private final List<DiscEntry> entries = new ArrayList<>();
	private boolean dirty = true;
	private boolean ready;

	public void markDirty() {
		dirty = true;
	}

	public void ensureBuilt() {
		if (dirty) {
			rebuild();
		}
	}

	public boolean isReady() {
		return ready;
	}

	public List<DiscEntry> entries() {
		ensureBuilt();
		return entries;
	}

	public DiscEntry findBySound(String soundLocation) {
		ensureBuilt();
		for (DiscEntry entry : entries) {
			if (entry.soundLocation().toString().equals(soundLocation)) {
				return entry;
			}
		}
		return null;
	}

	private void rebuild() {
		entries.clear();
		ready = false;

		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null) {
			return;
		}

		try {
			Registry<JukeboxSong> registry = minecraft.level.registryAccess().lookupOrThrow(Registries.JUKEBOX_SONG);
			for (Map.Entry<ResourceKey<JukeboxSong>, JukeboxSong> entry : registry.entrySet()) {
				JukeboxSong song = entry.getValue();
				Identifier songId = entry.getKey().identifier();
				Identifier eventId = song.soundEvent().value().location();
				Identifier soundLocation = MusicLibrary.resolveFirstSoundLocation(eventId);
				if (soundLocation == null) {
					continue;
				}
				entries.add(new DiscEntry(
						TrackKey.vanilla(soundLocation.toString()),
						songId,
						song.description(),
						Math.round(song.lengthInSeconds()),
						soundLocation));
			}
			entries.sort(Comparator.comparing(e -> e.songId().toString()));
			ready = true;
			TuneSwap.LOG.info("Jukebox library built: {} discs", entries.size());
		} catch (Exception e) {
			TuneSwap.LOG.warn("Failed to read the jukebox_song registry", e);
		}
		dirty = false;
	}
}
