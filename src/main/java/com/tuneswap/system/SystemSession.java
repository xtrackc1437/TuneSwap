package com.tuneswap.system;

/**
 * Snapshot of the OS media session (SMTC) at one point in time.
 */
public record SystemSession(
		String app,
		String title,
		String artist,
		String album,
		boolean playing,
		Integer durationSec,
		Integer positionSec,
		long positionAtMs,
		double rate,
		String artHash,
		byte[] art) {

	public boolean hasContent() {
		return title != null && !title.isBlank();
	}

	public String displayLine() {
		if (!hasContent()) {
			return null;
		}
		if (artist == null || artist.isBlank()) {
			return title;
		}
		return artist + " - " + title;
	}

	/** Extrapolates the playback position without extra polling (PLAN §5.14.3). */
	public Integer currentPositionSec() {
		if (positionSec == null || durationSec == null || durationSec <= 0) {
			return null;
		}
		if (!playing || rate <= 0.0) {
			return positionSec;
		}
		long elapsed = System.currentTimeMillis() - positionAtMs;
		long projected = positionSec + (long) (elapsed / 1000.0 * rate);
		return (int) Math.max(0L, Math.min(durationSec, projected));
	}
}
