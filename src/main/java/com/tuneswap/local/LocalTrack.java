package com.tuneswap.local;

import com.tuneswap.audio.TrackKey;
import com.tuneswap.local.audio.AudioFormatKind;

/**
 * One file of a folder playlist.
 */
public record LocalTrack(
		TrackKey key,
		String path,
		AudioFormatKind kind,
		String title,
		String artist,
		String album,
		Integer trackNo,
		Integer durationSec,
		boolean playable) {

	public String displayTitle() {
		if (title != null && !title.isBlank()) {
			return title;
		}
		String name = fileName();
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}

	public String fileName() {
		int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
		return slash >= 0 ? path.substring(slash + 1) : path;
	}

	public String displayArtist() {
		return artist != null && !artist.isBlank() ? artist : "-";
	}

	public String displayAlbum() {
		return album != null && !album.isBlank() ? album : "-";
	}
}
