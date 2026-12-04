package com.tuneswap.playlist;

import com.tuneswap.audio.TrackKey;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A named, ordered list of tracks (PLAN §5.8).
 */
public final class Playlist {
	private final String id;
	private String name;
	private final List<TrackKey> entries = new ArrayList<>();
	private long createdAt;
	private long updatedAt;

	public Playlist(String id, String name) {
		this.id = id == null ? UUID.randomUUID().toString() : id;
		this.name = name == null ? "Playlist" : name;
		this.createdAt = System.currentTimeMillis();
		this.updatedAt = this.createdAt;
	}

	public String id() {
		return id;
	}

	public String name() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
		touch();
	}

	public List<TrackKey> entries() {
		return entries;
	}

	public long createdAt() {
		return createdAt;
	}

	public void setCreatedAt(long createdAt) {
		this.createdAt = createdAt;
	}

	public long updatedAt() {
		return updatedAt;
	}

	public void setUpdatedAt(long updatedAt) {
		this.updatedAt = updatedAt;
	}

	public void touch() {
		this.updatedAt = System.currentTimeMillis();
	}

	public int size() {
		return entries.size();
	}

	public void add(TrackKey key) {
		if (key != null) {
			entries.add(key);
			touch();
		}
	}

	public boolean removeAt(int index) {
		if (index < 0 || index >= entries.size()) {
			return false;
		}
		entries.remove(index);
		touch();
		return true;
	}

	public boolean move(int from, int to) {
		if (from < 0 || from >= entries.size() || to < 0 || to >= entries.size() || from == to) {
			return false;
		}
		TrackKey key = entries.remove(from);
		entries.add(to, key);
		touch();
		return true;
	}
}
