package com.tuneswap.local.audio;

/**
 * Container formats TuneSwap can recognise, and whether they can be decoded (PLAN §5.15.4 / D3).
 * Unsupported formats stay visible in the list - they are only greyed out, never hidden.
 */
public enum AudioFormatKind {
	OGG("ogg", true),
	WAV("wav", true),
	MP3("mp3", true),
	FLAC("flac", false),
	M4A("m4a", false),
	UNKNOWN("bin", false);

	private final String extension;
	private final boolean playable;

	AudioFormatKind(String extension, boolean playable) {
		this.extension = extension;
		this.playable = playable;
	}

	public String extension() {
		return extension;
	}

	public boolean playable() {
		return playable;
	}

	public String unsupportedReasonKey() {
		return playable ? null : "tuneswap.local.unsupported." + name().toLowerCase();
	}
}
