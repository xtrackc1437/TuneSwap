package com.tuneswap.audio;

/**
 * Playback takeover states (PLAN §5.2).
 */
public enum PlaybackMode {
	/** Let vanilla pick situational music from the vanilla pools. */
	AUTO,
	/** Play a user chosen track / playlist queue. */
	LOCKED,
	/** Keep game music silent and mirror the OS media session. */
	SYSTEM,
	/** No background music at all. */
	OFF;

	public static PlaybackMode byName(String name, PlaybackMode fallback) {
		if (name == null) {
			return fallback;
		}
		for (PlaybackMode mode : values()) {
			if (mode.name().equalsIgnoreCase(name)) {
				return mode;
			}
		}
		return fallback;
	}

	public boolean playsGameAudio() {
		return this == AUTO || this == LOCKED;
	}
}
