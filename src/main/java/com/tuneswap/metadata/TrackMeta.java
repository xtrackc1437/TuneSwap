package com.tuneswap.metadata;

/**
 * Display metadata for one track. Any field may be {@code null} when the source does not
 * provide it - the UI shows a dash instead of guessing (PLAN §5.10).
 */
public record TrackMeta(String title, String artist, String album, Integer albumTrackNo, Integer durationSec) {
	public static final TrackMeta EMPTY = new TrackMeta(null, null, null, null, null);

	public TrackMeta withTitle(String newTitle) {
		return new TrackMeta(newTitle, artist, album, albumTrackNo, durationSec);
	}

	public TrackMeta withArtist(String newArtist) {
		return new TrackMeta(title, newArtist, album, albumTrackNo, durationSec);
	}

	public TrackMeta withDuration(Integer seconds) {
		return new TrackMeta(title, artist, album, albumTrackNo, seconds);
	}

	public boolean isEmpty() {
		return title == null && artist == null && album == null && durationSec == null;
	}

	public String displayTitle(String fallback) {
		return title != null && !title.isBlank() ? title : fallback;
	}

	public String displayArtist() {
		return artist != null && !artist.isBlank() ? artist : "-";
	}

	public String displayAlbum() {
		return album != null && !album.isBlank() ? album : "-";
	}

	public String displayDuration() {
		return durationSec == null || durationSec <= 0 ? "-" : formatTime(durationSec);
	}

	public static String formatTime(int totalSeconds) {
		int minutes = totalSeconds / 60;
		int seconds = totalSeconds % 60;
		return String.format("%d:%02d", minutes, seconds);
	}
}
