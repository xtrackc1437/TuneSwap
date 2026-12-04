package com.tuneswap.playlist;

public enum RepeatMode {
	OFF,
	ALL,
	ONE;

	public static RepeatMode byName(String name, RepeatMode fallback) {
		if (name == null) {
			return fallback;
		}
		for (RepeatMode mode : values()) {
			if (mode.name().equalsIgnoreCase(name)) {
				return mode;
			}
		}
		return fallback;
	}

	public RepeatMode cycled() {
		return switch (this) {
			case OFF -> ALL;
			case ALL -> ONE;
			case ONE -> OFF;
		};
	}
}
