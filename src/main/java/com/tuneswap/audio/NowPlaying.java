package com.tuneswap.audio;

/**
 * Immutable view of what is currently playing, shared by the HUD and the GUI.
 */
public record NowPlaying(
		TrackKey key,
		String title,
		String artist,
		String album,
		Integer durationSec,
		Integer positionSec,
		String origin,
		boolean playing,
		String hint) {

	public static final NowPlaying IDLE = new NowPlaying(null, "", "", "", null, null, "", false, null);

	public boolean hasTrack() {
		return key != null;
	}

	public boolean hasDuration() {
		return durationSec != null && durationSec > 0;
	}

	public boolean hasProgress() {
		return hasDuration() && positionSec != null && positionSec >= 0;
	}

	public float progress() {
		if (!hasProgress()) {
			return 0.0F;
		}
		return Math.max(0.0F, Math.min(1.0F, positionSec / (float) durationSec));
	}
}
