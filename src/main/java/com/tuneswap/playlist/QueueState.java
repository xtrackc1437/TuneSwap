package com.tuneswap.playlist;

import com.tuneswap.audio.TrackKey;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Session level playback queue (PLAN §5.8): the ordered list actually being played plus a cursor,
 * repeat mode and a seeded shuffle order so that "previous" stays deterministic across restarts.
 */
public final class QueueState {
	private final List<TrackKey> entries = new ArrayList<>();
	private final List<Integer> shuffleOrder = new ArrayList<>();

	private int cursor = -1;
	private int shufflePos = -1;
	private RepeatMode repeat = RepeatMode.OFF;
	private boolean shuffle;
	private long shuffleSeed;

	public List<TrackKey> entries() {
		return entries;
	}

	public int cursor() {
		return cursor;
	}

	public RepeatMode repeat() {
		return repeat;
	}

	public void setRepeat(RepeatMode mode) {
		this.repeat = mode == null ? RepeatMode.OFF : mode;
	}

	public boolean shuffle() {
		return shuffle;
	}

	public long shuffleSeed() {
		return shuffleSeed;
	}

	public void setShuffle(boolean enabled, long seed) {
		this.shuffle = enabled;
		this.shuffleSeed = seed;
		rebuildShuffleOrder();
	}

	public boolean isEmpty() {
		return entries.isEmpty();
	}

	public int size() {
		return entries.size();
	}

	public TrackKey current() {
		if (cursor < 0 || cursor >= entries.size()) {
			return null;
		}
		return entries.get(cursor);
	}

	public void setEntries(List<TrackKey> newEntries) {
		entries.clear();
		if (newEntries != null) {
			entries.addAll(newEntries);
		}
		if (cursor >= entries.size()) {
			cursor = entries.isEmpty() ? -1 : entries.size() - 1;
		}
		rebuildShuffleOrder();
	}

	public void addLast(TrackKey key) {
		if (key == null) {
			return;
		}
		entries.add(key);
		rebuildShuffleOrder();
	}

	public void addNext(TrackKey key) {
		if (key == null) {
			return;
		}
		int insertAt = cursor < 0 ? 0 : Math.min(cursor + 1, entries.size());
		entries.add(insertAt, key);
		rebuildShuffleOrder();
	}

	public TrackKey remove(int index) {
		if (index < 0 || index >= entries.size()) {
			return null;
		}
		TrackKey removed = entries.remove(index);
		if (index < cursor) {
			cursor--;
		} else if (index == cursor) {
			cursor = Math.min(cursor, entries.size() - 1);
		}
		rebuildShuffleOrder();
		return removed;
	}

	public void clear() {
		entries.clear();
		shuffleOrder.clear();
		cursor = -1;
		shufflePos = -1;
	}

	public boolean move(int from, int to) {
		if (from < 0 || from >= entries.size() || to < 0 || to >= entries.size() || from == to) {
			return false;
		}
		TrackKey key = entries.remove(from);
		entries.add(to, key);
		if (cursor == from) {
			cursor = to;
		} else if (from < cursor && to >= cursor) {
			cursor--;
		} else if (from > cursor && to <= cursor) {
			cursor++;
		}
		rebuildShuffleOrder();
		return true;
	}

	/** Explicit selection from the UI. */
	public TrackKey select(int index) {
		if (index < 0 || index >= entries.size()) {
			return null;
		}
		cursor = index;
		syncShufflePosToCursor();
		return current();
	}

	/** Restores a persisted cursor without playing anything. */
	public void setCursor(int index) {
		if (index < -1 || index >= entries.size()) {
			return;
		}
		cursor = index;
		syncShufflePosToCursor();
	}

	/**
	 * Moves the cursor forward.
	 *
	 * @param autoAdvance true when the previous track simply ended (honours {@link RepeatMode#ONE})
	 * @return the track to play, or null when the queue is exhausted
	 */
	public TrackKey moveNext(boolean autoAdvance) {
		if (entries.isEmpty()) {
			return null;
		}
		if (autoAdvance && repeat == RepeatMode.ONE && current() != null) {
			return current();
		}
		if (cursor < 0) {
			cursor = shuffle ? Math.max(0, firstShuffleIndex()) : 0;
			syncShufflePosToCursor();
			return current();
		}

		if (shuffle) {
			if (shuffleOrder.isEmpty()) {
				rebuildShuffleOrder();
			}
			if (shufflePos + 1 >= shuffleOrder.size()) {
				if (repeat == RepeatMode.ALL) {
					rebuildShuffleOrder();
					shufflePos = 0;
				} else {
					return null;
				}
			} else {
				shufflePos++;
			}
			cursor = shuffleOrder.get(shufflePos);
		} else {
			if (cursor + 1 >= entries.size()) {
				if (repeat == RepeatMode.ALL || (autoAdvance && repeat == RepeatMode.ONE)) {
					cursor = 0;
				} else {
					return null;
				}
			} else {
				cursor++;
			}
		}
		return current();
	}

	public TrackKey movePrevious() {
		if (entries.isEmpty()) {
			return null;
		}
		if (cursor < 0) {
			cursor = 0;
			syncShufflePosToCursor();
			return current();
		}

		if (shuffle) {
			if (shuffleOrder.isEmpty()) {
				rebuildShuffleOrder();
			}
			if (shufflePos - 1 < 0) {
				if (repeat == RepeatMode.ALL) {
					shufflePos = shuffleOrder.size() - 1;
				} else {
					return current();
				}
			} else {
				shufflePos--;
			}
			cursor = shuffleOrder.get(shufflePos);
		} else {
			if (cursor - 1 < 0) {
				if (repeat == RepeatMode.ALL) {
					cursor = entries.size() - 1;
				} else {
					cursor = 0;
				}
			} else {
				cursor--;
			}
		}
		return current();
	}

	public void rebuildShuffleOrder() {
		shuffleOrder.clear();
		for (int i = 0; i < entries.size(); i++) {
			shuffleOrder.add(i);
		}
		if (shuffle) {
			Collections.shuffle(shuffleOrder, new Random(shuffleSeed));
		}
		syncShufflePosToCursor();
	}

	private void syncShufflePosToCursor() {
		shufflePos = shuffleOrder.indexOf(cursor);
	}

	private int firstShuffleIndex() {
		return shuffleOrder.isEmpty() ? 0 : shuffleOrder.get(0);
	}
}
