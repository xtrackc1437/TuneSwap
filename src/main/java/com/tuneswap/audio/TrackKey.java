package com.tuneswap.audio;

/**
 * Immutable reference to a single track.
 * <p>
 * {@code kind} is one of {@code vanilla}, {@code file} or {@code net}; {@code id} is the
 * vanilla sound location (e.g. {@code minecraft:music/game/calm1}), an absolute file path,
 * or a provider specific track id.
 */
public record TrackKey(String kind, String id) {
	public static final String KIND_VANILLA = "vanilla";
	public static final String KIND_FILE = "file";
	public static final String KIND_NET = "net";

	public static TrackKey vanilla(String soundLocation) {
		return new TrackKey(KIND_VANILLA, soundLocation);
	}

	public static TrackKey file(String absolutePath) {
		return new TrackKey(KIND_FILE, absolutePath);
	}

	public static TrackKey net(String providerAndId) {
		return new TrackKey(KIND_NET, providerAndId);
	}

	public boolean isVanilla() {
		return KIND_VANILLA.equals(kind);
	}

	public boolean isFile() {
		return KIND_FILE.equals(kind);
	}

	public boolean isNet() {
		return KIND_NET.equals(kind);
	}

	public String asString() {
		return kind + ":" + id;
	}

	public static TrackKey parse(String value) {
		if (value == null || value.isEmpty()) {
			return null;
		}

		int split = value.indexOf(':');
		if (split <= 0 || split == value.length() - 1) {
			return null;
		}

		String kind = value.substring(0, split);
		String id = value.substring(split + 1);
		if (!KIND_VANILLA.equals(kind) && !KIND_FILE.equals(kind) && !KIND_NET.equals(kind)) {
			return null;
		}
		return new TrackKey(kind, id);
	}
}
