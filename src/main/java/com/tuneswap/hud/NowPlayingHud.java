package com.tuneswap.hud;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.NowPlaying;
import com.tuneswap.audio.PlaybackController;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.metadata.TrackMeta;
import com.tuneswap.system.SourceCapability;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;
import java.util.Objects;

/**
 * The floating now-playing window (PLAN §5.9). Registered through Fabric's
 * {@code HudElementRegistry}, so it needs no mixin and hides together with F1.
 */
public final class NowPlayingHud implements HudElement {
	private static final int COLOR_TEXT = 0xFFFFFFFF;
	private static final int COLOR_SUBTLE = 0xFFB0B0B0;
	private static final int COLOR_ACCENT = 0xFF5CC8FF;

	private final CoverArtProvider covers = new CoverArtProvider();

	/**
	 * Fallback artwork when a track has no embedded cover: vanilla tracks show the jukebox block,
	 * local files a disc. The item list is a plain array of {@link Item}s - that is safe at class
	 * load, unlike {@link ItemStack}, whose data components are only bound after the client
	 * entrypoint (see {@link #iconFor}).
	 */
	private static final Item[] DISCS = {
			Items.MUSIC_DISC_13, Items.MUSIC_DISC_CAT, Items.MUSIC_DISC_BLOCKS, Items.MUSIC_DISC_CHIRP,
			Items.MUSIC_DISC_FAR, Items.MUSIC_DISC_MALL, Items.MUSIC_DISC_MELLOHI, Items.MUSIC_DISC_STAL,
			Items.MUSIC_DISC_STRAD, Items.MUSIC_DISC_WARD, Items.MUSIC_DISC_11, Items.MUSIC_DISC_WAIT,
			Items.MUSIC_DISC_OTHERSIDE, Items.MUSIC_DISC_PIGSTEP, Items.MUSIC_DISC_5, Items.MUSIC_DISC_RELIC,
			Items.MUSIC_DISC_CREATOR, Items.MUSIC_DISC_CREATOR_MUSIC_BOX, Items.MUSIC_DISC_PRECIPICE,
			Items.MUSIC_DISC_BOUNCE, Items.MUSIC_DISC_LAVA_CHICKEN, Items.MUSIC_DISC_TEARS,
	};

	private ItemStack cachedIcon;
	private TrackKey cachedIconKey;
	private boolean iconBroken;
	private TrackKey lastTrackKey;
	private String lastHint;
	private String lastOrigin = "";
	private String lastSystemTitle;
	private String lastSystemArtist;
	private long changedAt;

	/**
	 * The card is redrawn every frame, so anything below is written to avoid per-frame allocations:
	 * presentation changes are detected by comparing fields (not by building a signature string), the
	 * track change by comparing the {@link TrackKey} record, and every laid out string is cached.
	 */
	private boolean lastEnabled;
	private String lastStyleRef;
	private String lastVisibilityRef;
	private String lastAnchorRef;
	private float lastScale = Float.NaN;
	private float lastOpacity = Float.NaN;
	private boolean anchorRight = true;
	private boolean anchorBottom;
	private String anchorRef;

	private static final int TEXT_CACHE = 8;
	private final String[] textCacheKeys = new String[TEXT_CACHE];
	private final int[] textCacheWidths = new int[TEXT_CACHE];
	private final String[] textCacheValues = new String[TEXT_CACHE];
	private int textCacheCursor;

	private String cachedSubtitle = "";
	private String cachedSubtitleArtist;
	private String cachedSubtitleAlbum;
	private boolean cachedSubtitleShowAlbum;

	private String cachedTime = "";
	private int cachedTimePosition = -1;
	private int cachedTimeDuration = -1;

	private String cachedMiniLine = "";
	private String cachedMiniArtist;
	private String cachedMiniTitle;
	private String cachedHint;
	private String cachedHintText = "";

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		TuneSwapConfig.Hud config = TuneSwapClient.CONFIG.hud;
		long now = Util.getMillis();

		// Re-arm the ON_CHANGE timer whenever the presentation changes. Without this, switching
		// "on" while a track is already playing left the card hidden until the next track change,
		// which reads as "the switch does nothing".
		if (config.enabled != lastEnabled || config.style != lastStyleRef
				|| config.visibility != lastVisibilityRef || config.anchor != lastAnchorRef
				|| config.scale != lastScale || config.opacity != lastOpacity) {
			lastEnabled = config.enabled;
			lastStyleRef = config.style;
			lastVisibilityRef = config.visibility;
			lastAnchorRef = config.anchor;
			lastScale = config.scale;
			lastOpacity = config.opacity;
			changedAt = now;
		}

		if (!config.enabled) {
			covers.cancel();
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.gui == null || minecraft.gui.hud.isHidden() || minecraft.player == null) {
			return;
		}

		PlaybackController controller = TuneSwapClient.CONTROLLER;
		if (controller == null) {
			return;
		}

		NowPlaying info = controller.snapshot();
		// Nothing at all: AUTO / OFF / stopped playback. SYSTEM mode is different - it has no
		// TrackKey (the OS owns the track), so "no key" must not be mistaken for "nothing to show":
		// that early return is why the card vanished as soon as SYSTEM mode was selected.
		if (!info.hasTrack() && info.hint() == null && info.title().isBlank()) {
			covers.cancel(); // stop waiting for a cover while nothing is playing
			return;
		}
		boolean trackChanged;
		if (info.hasTrack()) {
			trackChanged = !info.key().equals(lastTrackKey);
			lastTrackKey = info.key();
			lastHint = null;
			lastSystemTitle = null;
			lastSystemArtist = null;
		} else {
			trackChanged = !Objects.equals(info.hint(), lastHint)
					|| !info.origin().equals(lastOrigin)
					|| !info.title().equals(lastSystemTitle)
					|| !info.artist().equals(lastSystemArtist);
			lastHint = info.hint();
			lastOrigin = info.origin();
			lastSystemTitle = info.title();
			lastSystemArtist = info.artist();
			lastTrackKey = null; // so the same track re-arms the timer after an idle hint
		}
		if (trackChanged) {
			changedAt = now;
		}

		long age = now - changedAt;
		float alpha = 1.0F;
		String visibility = config.visibility;
		if ("HIDDEN".equalsIgnoreCase(visibility)) {
			return;
		}
		if (visibility == null || "ON_CHANGE".equalsIgnoreCase(visibility)) {
			int holdMs = 5000;
			int fadeMs = Math.max(1, config.fade_ms);
			if (age > holdMs + fadeMs) {
				return;
			}
			if (age > holdMs) {
				alpha = 1.0F - (age - holdMs) / (float) fadeMs;
			}
		}
		alpha = Math.max(0.0F, Math.min(1.0F, alpha * config.opacity));
		if (alpha <= 0.02F) {
			return;
		}

		HudStyle style = HudStyle.byName(config.style, HudStyle.CARD);
		if ("system".equals(info.origin()) && config.auto_degrade) {
			style = SourceCapability.of(TuneSwapClient.SYSTEM.session()).effective(style, true);
		}

		draw(graphics, minecraft, info, style, config, alpha);
	}

	private void draw(GuiGraphicsExtractor graphics, Minecraft minecraft, NowPlaying info,
			HudStyle style, TuneSwapConfig.Hud config, float alpha) {
		// Sizes are in GUI-scaled units. At GUI scale 4 the scaled screen is only ~544 px wide, so
		// the card is kept close to the vanilla toast width (160) instead of a third of the screen.
		int width = switch (style) {
			case MINIMAL -> 150;
			case BAR -> 150;
			case CARD -> 160;
		};
		int height = switch (style) {
			case MINIMAL -> 14;
			case BAR -> 24;
			case CARD -> 40;
		};

		int screenWidth = graphics.guiWidth();
		int screenHeight = graphics.guiHeight();
		if (config.anchor != anchorRef) {
			anchorRef = config.anchor;
			anchorRight = config.anchor == null || config.anchor.toUpperCase(Locale.ROOT).endsWith("RIGHT");
			anchorBottom = config.anchor != null && config.anchor.toUpperCase(Locale.ROOT).startsWith("BOTTOM");
		}
		boolean right = anchorRight;
		boolean bottom = anchorBottom;

		float scale = config.scale > 0.0F ? config.scale : 1.0F;
		boolean scaled = Math.abs(scale - 1.0F) > 0.001F;
		// Anchor with the *scaled* footprint, then draw in logical units: every offset below stays
		// valid at any scale. Dividing the box instead would keep the card at a fixed pixel size
		// while the 44 px cover art and the 11 px text steps would overflow it.
		int footprintWidth = scaled ? Math.round(width * scale) : width;
		int footprintHeight = scaled ? Math.round(height * scale) : height;
		int x = right ? screenWidth - footprintWidth - config.offset_x : config.offset_x;
		int y = bottom ? screenHeight - footprintHeight - config.offset_y : config.offset_y;

		if (scaled) {
			graphics.pose().pushMatrix();
			graphics.pose().translate(x, y);
			graphics.pose().scale(scale, scale);
			x = 0;
			y = 0;
		}

		int background = argb(0.55F * alpha, 0x00, 0x00, 0x00);
		int border = argb(0.75F * alpha, 0x2A, 0x2A, 0x2A);
		graphics.fill(x, y, x + width, y + height, background);
		graphics.fill(x, y, x + width, y + 1, border);
		graphics.fill(x, y + height - 1, x + width, y + height, border);
		graphics.fill(x, y, x + 1, y + height, border);
		graphics.fill(x + width - 1, y, x + width, y + height, border);

		int textColor = multiplyAlpha(COLOR_TEXT, alpha);
		int subtleColor = multiplyAlpha(COLOR_SUBTLE, alpha);

		if (info.hint() != null) {
			// SYSTEM idle: keep the same footprint, only replace the content (PLAN §5.14.6)
			int textY = y + (height - minecraft.font.lineHeight) / 2;
			graphics.text(minecraft.font, ellipsize(minecraft, hintText(info.hint()), width - 16), x + 10, textY, subtleColor);
			if (scaled) {
				graphics.pose().popMatrix();
			}
			return;
		}

		switch (style) {
			case MINIMAL -> {
				int textY = y + (height - minecraft.font.lineHeight) / 2;
				graphics.fill(x + 5, y + 5, x + 7, y + 11, multiplyAlpha(COLOR_ACCENT, alpha));
				graphics.fill(x + 8, y + 3, x + 10, y + 11, multiplyAlpha(COLOR_ACCENT, alpha));
				graphics.text(minecraft.font, ellipsize(minecraft, miniLine(info), width - 18), x + 13, textY, textColor);
			}
			case BAR -> {
				graphics.text(minecraft.font, ellipsize(minecraft, info.title(), width - 12), x + 6, y + 3, textColor);
				String subtitle = subtitle(info, config);
				if (!subtitle.isBlank()) {
					graphics.text(minecraft.font, ellipsize(minecraft, subtitle, width - 12), x + 6, y + 12, subtleColor);
				}
				if (config.show_progress) {
					drawProgress(graphics, info, x + 6, y + height - 3, width - 12, alpha);
				}
			}
			case CARD -> {
				int artSize = 28;
				int artX = x + 5;
				int artY = y + 6;
				drawCover(graphics, minecraft, info, artX, artY, artSize, alpha);

				int textX = artX + artSize + 7;
				int textWidth = width - (textX - x) - 5;
				graphics.text(minecraft.font, ellipsize(minecraft, info.title(), textWidth), textX, y + 4, textColor);

				String subtitle = subtitle(info, config);
				if (!subtitle.isBlank()) {
					graphics.text(minecraft.font, ellipsize(minecraft, subtitle, textWidth), textX, y + 14, subtleColor);
				}

				if (config.show_progress) {
					if (info.hasProgress()) {
						graphics.text(minecraft.font, timeLine(info), textX, y + 24, subtleColor);
					}
					drawProgress(graphics, info, textX, y + height - 4, textWidth, alpha);
				}
			}
		}

		if (scaled) {
			graphics.pose().popMatrix();
		}
	}

	/** Releases the cover textures; called once when the client shuts down. */
	public void shutdown() {
		covers.close();
	}

	private String subtitle(NowPlaying info, TuneSwapConfig.Hud config) {
		if (info.artist().equals(cachedSubtitleArtist) && info.album().equals(cachedSubtitleAlbum)
				&& config.show_album == cachedSubtitleShowAlbum) {
			return cachedSubtitle;
		}
		StringBuilder builder = new StringBuilder();
		if (!info.artist().isBlank()) {
			builder.append(info.artist());
		}
		if (config.show_album && !info.album().isBlank() && !info.album().equals(info.artist())) {
			if (builder.length() > 0) {
				builder.append(" · ");
			}
			builder.append(info.album());
		}
		cachedSubtitleArtist = info.artist();
		cachedSubtitleAlbum = info.album();
		cachedSubtitleShowAlbum = config.show_album;
		cachedSubtitle = builder.toString();
		return cachedSubtitle;
	}

	/** "1:23 / 4:56" - rebuilt only when the second changes, not on every frame. */
	private String timeLine(NowPlaying info) {
		int position = info.positionSec() == null ? -1 : info.positionSec();
		int duration = info.durationSec() == null ? -1 : info.durationSec();
		if (position == cachedTimePosition && duration == cachedTimeDuration) {
			return cachedTime;
		}
		cachedTimePosition = position;
		cachedTimeDuration = duration;
		cachedTime = TrackMeta.formatTime(info.positionSec()) + " / " + TrackMeta.formatTime(info.durationSec());
		return cachedTime;
	}

	private void drawProgress(GuiGraphicsExtractor graphics, NowPlaying info, int x, int y, int width, float alpha) {
		if (!info.hasProgress()) {
			return;
		}
		graphics.fill(x, y, x + width, y + 2, argb(0.30F * alpha, 0xFF, 0xFF, 0xFF));
		int filled = Math.round(width * info.progress());
		if (filled > 0) {
			graphics.fill(x, y, x + filled, y + 2, multiplyAlpha(COLOR_ACCENT, alpha));
		}
	}

	private void drawCover(GuiGraphicsExtractor graphics, Minecraft minecraft, NowPlaying info,
			int x, int y, int size, float alpha) {
		// Real artwork wins: the OS session cover in SYSTEM mode, the tag cover of a local file.
		// The jukebox / disc item is only the fallback for tracks without embedded artwork.
		Identifier texture = covers.textureFor(info);
		if (texture != null) {
			try {
				// blit(Identifier, x0, y0, x1, y1, u0, u1, v0, v1): absolute corners and
				// normalised (0..1) texture coordinates - see docs/api-26.3.md §blit
				graphics.blit(texture, x, y, x + size, y + size, 0.0F, 1.0F, 0.0F, 1.0F);
				return;
			} catch (Exception ignored) {
				// fall through to the placeholder
			}
		}
		if (covers.isLoading(info)) {
			// The cover is being read from disk; showing the disc now would flicker into the
			// artwork a few frames later, so keep the neutral placeholder instead.
			drawPlaceholder(graphics, x, y, size, alpha);
			return;
		}

		ItemStack icon = iconFor(info);
		if (icon != null && drawIcon(graphics, icon, x, y, size)) {
			return;
		}
		drawPlaceholder(graphics, x, y, size, alpha);
	}

	private void drawPlaceholder(GuiGraphicsExtractor graphics, int x, int y, int size, float alpha) {
		graphics.fill(x, y, x + size, y + size, argb(0.45F * alpha, 0x20, 0x30, 0x40));
		int barColor = multiplyAlpha(COLOR_ACCENT, alpha);
		int barWidth = 6;
		int gap = 4;
		int baseY = y + size - 12;
		int startX = x + (size - (barWidth * 3 + gap * 2)) / 2;
		graphics.fill(startX, baseY - 10, startX + barWidth, baseY, barColor);
		graphics.fill(startX + barWidth + gap, baseY - 18, startX + barWidth * 2 + gap, baseY, barColor);
		graphics.fill(startX + (barWidth + gap) * 2, baseY - 6, startX + (barWidth + gap) * 2 + barWidth, baseY, barColor);
	}

	/**
	 * Item used as the artwork fallback, or null when there is nothing sensible to draw. Only reached
	 * when {@link CoverArtProvider} reports no artwork for the track.
	 * <p>
	 * The {@link ItemStack} is built lazily and cached per track: constructing one needs the item's
	 * data components, which are not bound yet when the client entrypoint runs (building one in a
	 * static initializer crashed the game with "Components not bound yet"). By the time a HUD element
	 * is drawn the registries are up. A local file picks a disc from a hash of its path, so the icon
	 * is stable per file rather than flickering every frame.
	 */
	private ItemStack iconFor(NowPlaying info) {
		if (iconBroken || info.key() == null) {
			return null;
		}
		TrackKey key = info.key();
		if (cachedIcon != null && key.equals(cachedIconKey)) {
			return cachedIcon;
		}
		Item item = null;
		if (key.isVanilla()) {
			item = Items.JUKEBOX;
		} else if (key.isFile()) {
			// Stable per file: the hash only has to pick one of the discs, it is not a checksum.
			item = DISCS[Math.floorMod(key.id().hashCode(), DISCS.length)];
		}
		cachedIcon = null;
		cachedIconKey = key;
		if (item == null) {
			return null;
		}
		try {
			cachedIcon = new ItemStack(item);
			return cachedIcon;
		} catch (Exception e) {
			iconBroken = true;
			TuneSwap.LOG.warn("Cannot create a track icon stack", e);
			return null;
		}
	}

	/** MINIMAL line: "artist - title", rebuilt only when either side changes. */
	private String miniLine(NowPlaying info) {
		if (info.artist().isBlank()) {
			return info.title();
		}
		if (info.artist().equals(cachedMiniArtist) && info.title().equals(cachedMiniTitle)) {
			return cachedMiniLine;
		}
		cachedMiniArtist = info.artist();
		cachedMiniTitle = info.title();
		cachedMiniLine = info.artist() + " - " + info.title();
		return cachedMiniLine;
	}

	/** Localised idle hint; translating it on every frame was the last per-frame allocation. */
	private String hintText(String hint) {
		if (hint.equals(cachedHint)) {
			return cachedHintText;
		}
		cachedHint = hint;
		cachedHintText = Component.translatable(hint).getString();
		return cachedHintText;
	}

	/** Draws a 16x16 item icon scaled into a {@code size} square. Returns false if it cannot. */
	private boolean drawIcon(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, int size) {
		graphics.pose().pushMatrix();
		try {
			graphics.pose().translate(x, y);
			graphics.pose().scale(size / 16.0F, size / 16.0F);
			graphics.item(stack, 0, 0);
			return true;
		} catch (Exception e) {
			TuneSwap.LOG.warn("Cannot render a track icon", e);
			return false;
		} finally {
			// Also on the failure path: a leaked matrix would shift every later HUD element.
			graphics.pose().popMatrix();
		}
	}

	/**
	 * Truncates to {@code maxWidth} with a trailing ellipsis.
	 * <p>
	 * Runs every frame for up to three lines, so it must not allocate on the common path: a hit in
	 * the small result cache returns immediately, and a miss uses a binary search over prefixes
	 * instead of rebuilding the string character by character (which was quadratic in the text
	 * length and produced a temporary string per character).
	 */
	private String ellipsize(Minecraft minecraft, String text, int maxWidth) {
		if (text == null || maxWidth <= 0) {
			return "";
		}
		if (minecraft.font.width(text) <= maxWidth) {
			return text;
		}
		for (int i = 0; i < TEXT_CACHE; i++) {
			if (textCacheWidths[i] == maxWidth && text.equals(textCacheKeys[i])) {
				return textCacheValues[i];
			}
		}
		String ellipsis = "...";
		int budget = maxWidth - minecraft.font.width(ellipsis);
		String result;
		if (budget <= 0) {
			result = ellipsis;
		} else {
			int low = 0;
			int high = text.length();
			while (low < high) {
				int mid = (low + high + 1) >>> 1;
				if (minecraft.font.width(text.substring(0, mid)) <= budget) {
					low = mid;
				} else {
					high = mid - 1;
				}
			}
			int cut = low;
			// Never split a surrogate pair: the tail half would render as a replacement box.
			if (cut > 0 && cut < text.length() && Character.isHighSurrogate(text.charAt(cut - 1))) {
				cut--;
			}
			result = text.substring(0, cut) + ellipsis;
		}
		int slot = textCacheCursor++ % TEXT_CACHE;
		textCacheKeys[slot] = text;
		textCacheWidths[slot] = maxWidth;
		textCacheValues[slot] = result;
		return result;
	}

	private static int argb(float alpha, int red, int green, int blue) {
		int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0F)));
		return (a << 24) | (red << 16) | (green << 8) | blue;
	}

	private static int multiplyAlpha(int color, float alpha) {
		int a = (color >>> 24) & 0xFF;
		int na = Math.max(0, Math.min(255, Math.round(a * alpha)));
		return (color & 0x00FFFFFF) | (na << 24);
	}
}
