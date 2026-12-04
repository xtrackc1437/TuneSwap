package com.tuneswap.hud;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.NowPlaying;
import com.tuneswap.audio.PlaybackController;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;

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
	 * Vanilla tracks get the jukebox block icon. The stack is built lazily: constructing an
	 * {@link ItemStack} requires the item's data components to be bound, and they are not yet
	 * bound when the client entrypoint runs (that is a hard crash at startup:
	 * {@code NullPointerException: Components not bound yet} from {@code Holder.Reference}). By
	 * the time a HUD element is drawn the registries are up, so first use is safe.
	 */
	private ItemStack jukeboxStack;
	private boolean jukeboxBroken;

	private ItemStack jukebox() {
		if (jukeboxStack == null && !jukeboxBroken) {
			try {
				jukeboxStack = new ItemStack(Items.JUKEBOX);
			} catch (Exception e) {
				jukeboxBroken = true;
				TuneSwap.LOG.warn("Cannot create the jukebox icon stack", e);
			}
		}
		return jukeboxStack;
	}

	private String lastKey = "";
	private String lastConfigSignature = "";
	private long changedAt;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		TuneSwapConfig.Hud config = TuneSwapClient.CONFIG.hud;
		long now = Util.getMillis();

		// Re-arm the ON_CHANGE timer whenever the presentation changes. Without this, switching
		// "on" while a track is already playing left the card hidden until the next track change,
		// which reads as "the switch does nothing".
		String signature = config.enabled + "|" + config.style + "|" + config.visibility + "|"
				+ config.anchor + "|" + config.scale + "|" + config.opacity;
		if (!signature.equals(lastConfigSignature)) {
			lastConfigSignature = signature;
			changedAt = now;
		}

		if (!config.enabled) {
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
		if (!info.hasTrack() && info.hint() == null) {
			// AUTO / OFF / nothing queued: draw nothing instead of an empty card.
			// Only the SYSTEM idle hint keeps the footprint (PLAN §5.14.6).
			return;
		}
		String key = info.hasTrack() ? info.key().asString() : (info.origin() + "|" + info.hint());
		if (!key.equals(lastKey)) {
			lastKey = key;
			changedAt = now;
		}

		long age = now - changedAt;
		float alpha = 1.0F;
		String visibility = config.visibility == null ? "ON_CHANGE" : config.visibility.toUpperCase(Locale.ROOT);
		switch (visibility) {
			case "HIDDEN" -> {
				return;
			}
			case "ON_CHANGE" -> {
				int holdMs = 5000;
				int fadeMs = Math.max(1, config.fade_ms);
				if (age > holdMs + fadeMs) {
					return;
				}
				if (age > holdMs) {
					alpha = 1.0F - (age - holdMs) / (float) fadeMs;
				}
			}
			default -> {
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
		boolean right = config.anchor == null || config.anchor.toUpperCase(Locale.ROOT).endsWith("RIGHT");
		boolean bottom = config.anchor != null && config.anchor.toUpperCase(Locale.ROOT).startsWith("BOTTOM");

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
			String hint = Component.translatable(info.hint()).getString();
			int textY = y + (height - minecraft.font.lineHeight) / 2;
			graphics.text(minecraft.font, ellipsize(minecraft, hint, width - 16), x + 10, textY, subtleColor);
			if (scaled) {
				graphics.pose().popMatrix();
			}
			return;
		}

		switch (style) {
			case MINIMAL -> {
				String line = info.artist().isBlank() ? info.title() : info.artist() + " - " + info.title();
				int textY = y + (height - minecraft.font.lineHeight) / 2;
				graphics.fill(x + 5, y + 5, x + 7, y + 11, multiplyAlpha(COLOR_ACCENT, alpha));
				graphics.fill(x + 8, y + 3, x + 10, y + 11, multiplyAlpha(COLOR_ACCENT, alpha));
				graphics.text(minecraft.font, ellipsize(minecraft, line, width - 18), x + 13, textY, textColor);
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
						String time = TrackMeta.formatTime(info.positionSec()) + " / " + TrackMeta.formatTime(info.durationSec());
						graphics.text(minecraft.font, time, textX, y + 24, subtleColor);
					}
					drawProgress(graphics, info, textX, y + height - 4, textWidth, alpha);
				}
			}
		}

		if (scaled) {
			graphics.pose().popMatrix();
		}
	}

	private String subtitle(NowPlaying info, TuneSwapConfig.Hud config) {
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
		return builder.toString();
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
		// Vanilla tracks: show the jukebox block in the artwork slot. It reads as "a record player
		// is the source" far better than the abstract equaliser glyph it used to fall back to.
		if (info.key() != null && info.key().isVanilla()) {
			covers.release();
			if (drawJukebox(graphics, x, y, size)) {
				return;
			}
			// fall through to the placeholder when the icon cannot be built
		}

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

	/** Draws a 16x16 item icon scaled into a {@code size} square. Returns false if it cannot. */
	private boolean drawJukebox(GuiGraphicsExtractor graphics, int x, int y, int size) {
		ItemStack stack = jukebox();
		if (stack == null) {
			return false;
		}
		try {
			graphics.pose().pushMatrix();
			graphics.pose().translate(x, y);
			graphics.pose().scale(size / 16.0F, size / 16.0F);
			graphics.item(stack, 0, 0);
			graphics.pose().popMatrix();
			return true;
		} catch (Exception e) {
			jukeboxBroken = true;
			TuneSwap.LOG.warn("Cannot render the jukebox icon", e);
			return false;
		}
	}

	private String ellipsize(Minecraft minecraft, String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (maxWidth <= 0 || minecraft.font.width(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "...";
		int ellipsisWidth = minecraft.font.width(ellipsis);
		StringBuilder builder = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (minecraft.font.width(builder.toString() + c) + ellipsisWidth > maxWidth) {
				break;
			}
			builder.append(c);
		}
		return builder + ellipsis;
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
