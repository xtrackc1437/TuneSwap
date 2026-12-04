package com.tuneswap.library;

import java.util.ArrayList;
import java.util.List;

/**
 * A node of the left hand category tree.
 */
public final class TrackCategory {
	private final String id;
	private final String translationKey;
	private final String iconKey;
	private final List<LibraryTrack> tracks = new ArrayList<>();

	public TrackCategory(String id, String translationKey, String iconKey) {
		this.id = id;
		this.translationKey = translationKey;
		this.iconKey = iconKey;
	}

	public String id() {
		return id;
	}

	public String translationKey() {
		return translationKey;
	}

	public String iconKey() {
		return iconKey;
	}

	public List<LibraryTrack> tracks() {
		return tracks;
	}

	public void add(LibraryTrack track) {
		tracks.add(track);
	}

	public void addAll(java.util.Collection<LibraryTrack> other) {
		tracks.addAll(other);
	}

	public void sort() {
		tracks.sort((a, b) -> {
			int byWeight = Integer.compare(b.weight(), a.weight());
			if (byWeight != 0) {
				return byWeight;
			}
			return a.soundLocation().toString().compareTo(b.soundLocation().toString());
		});
	}

	public int size() {
		return tracks.size();
	}
}
