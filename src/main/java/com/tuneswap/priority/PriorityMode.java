package com.tuneswap.priority;

public enum PriorityMode {
	IGNORE,
	PAUSE,
	DUCK,
	STOP;

	public static PriorityMode byName(String name, PriorityMode fallback) {
		if (name == null) {
			return fallback;
		}
		for (PriorityMode mode : values()) {
			if (mode.name().equalsIgnoreCase(name)) {
				return mode;
			}
		}
		return fallback;
	}
}
