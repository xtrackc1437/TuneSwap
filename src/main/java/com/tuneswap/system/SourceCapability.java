package com.tuneswap.system;

import com.tuneswap.hud.HudStyle;

/**
 * Capability driven HUD degradation (PLAN §5.14.5):
 * {@code effectiveStyle = min(requestedStyle, maxSupported(caps))}.
 */
public final class SourceCapability {
	private final boolean title;
	private final boolean artist;
	private final boolean album;
	private final boolean art;
	private final boolean progress;

	public SourceCapability(boolean title, boolean artist, boolean album, boolean art, boolean progress) {
		this.title = title;
		this.artist = artist;
		this.album = album;
		this.art = art;
		this.progress = progress;
	}

	public static SourceCapability of(SystemSession session) {
		if (session == null || !session.hasContent()) {
			return new SourceCapability(false, false, false, false, false);
		}
		boolean art = session.art() != null && session.art().length > 0;
		boolean progress = session.durationSec() != null && session.durationSec() > 0;
		boolean album = session.album() != null && !session.album().isBlank();
		boolean artist = session.artist() != null && !session.artist().isBlank();
		return new SourceCapability(true, artist, album, art, progress);
	}

	public boolean hasTitle() {
		return title;
	}

	public boolean hasArtist() {
		return artist;
	}

	public boolean hasAlbum() {
		return album;
	}

	public boolean hasArt() {
		return art;
	}

	public boolean hasProgress() {
		return progress;
	}

	public HudStyle maxSupported() {
		if (!title) {
			return HudStyle.MINIMAL;
		}
		if (art && progress) {
			return HudStyle.CARD;
		}
		if (art || progress || artist) {
			return HudStyle.BAR;
		}
		return HudStyle.MINIMAL;
	}

	public HudStyle effective(HudStyle requested, boolean autoDegrade) {
		if (!autoDegrade) {
			return requested;
		}
		HudStyle max = maxSupported();
		return requested.ordinal() <= max.ordinal() ? requested : max;
	}

	public String describe() {
		return "title=" + title + ",artist=" + artist + ",album=" + album + ",art=" + art + ",progress=" + progress;
	}
}
