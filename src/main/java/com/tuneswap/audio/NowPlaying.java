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

	/**
	 * The HUD and the GUI read these fields every frame and call {@code isBlank()} on them without
	 * a guard, so the record guarantees the text fields are never null. This matters for SYSTEM
	 * mode: an OS media session may legitimately report no album, no artist or no title (PLAN
	 * §5.14.5), and {@link com.tuneswap.system.SystemSession} keeps that "missing" as null.
	 */
	public NowPlaying {
		title = orEmpty(title);
		artist = orEmpty(artist);
		album = orEmpty(album);
		origin = orEmpty(origin);
	}

	private static String orEmpty(String value) {
		return value == null ? "" : value;
	}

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
