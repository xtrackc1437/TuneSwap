package com.tuneswap.hud;

/**
 * HUD layouts, ordered from simplest to richest so capability degradation can be expressed as
 * {@code min(requested, maxSupported)} (PLAN §5.9 / §5.14.5).
 */
public enum HudStyle {
	MINIMAL,
	BAR,
	CARD;

	public static HudStyle byName(String name, HudStyle fallback) {
		if (name == null) {
			return fallback;
		}
		for (HudStyle style : values()) {
			if (style.name().equalsIgnoreCase(name)) {
				return style;
			}
		}
		return fallback;
	}
}
