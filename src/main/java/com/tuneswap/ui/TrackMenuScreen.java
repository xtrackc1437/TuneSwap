package com.tuneswap.ui;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.TrackKey;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Context menu for a single row in the library / playlist list, opened with the right mouse button.
 * <p>
 * Vanilla widgets instead of a hand drawn popup: the menu has to sit on top of an existing screen,
 * and a small modal {@link Screen} is both simpler and keyboard navigable. The three actions map
 * onto the three things a row can do - replace the queue with the visible list starting here, insert
 * after the current track, or add to a saved playlist.
 */
public final class TrackMenuScreen extends Screen {
	private static final int WIDTH = 240;

	private final TrackKey key;
	private final String trackTitle;
	private final List<TrackKey> visibleKeys;
	private final int startIndex;
	private final List<TrackKey> selectedKeys;
	private final Screen parent;

	public TrackMenuScreen(TrackKey key, String trackTitle, List<TrackKey> visibleKeys, int startIndex,
			List<TrackKey> selectedKeys, Screen parent) {
		super(Component.translatable("tuneswap.menu.title"));
		this.key = key;
		this.trackTitle = trackTitle;
		this.visibleKeys = List.copyOf(visibleKeys);
		this.startIndex = startIndex;
		this.selectedKeys = List.copyOf(selectedKeys);
		this.parent = parent;
	}

	@Override
	protected void init() {
		int x = (this.width - WIDTH) / 2;
		int y = 52;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.menu.play"), b -> {
			boolean played = !visibleKeys.isEmpty() && startIndex >= 0 && startIndex < visibleKeys.size()
					&& TuneSwapClient.CONTROLLER.playListFrom(visibleKeys, startIndex);
			if (!played) {
				played = TuneSwapClient.CONTROLLER.playTrack(key);
			}
			TuneSwap.LOG.info("Row menu: play '{}' ({})", trackTitle, played ? "started" : "failed");
			close();
		}).bounds(x, y, WIDTH, 18).build());
		y += 22;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.menu.play_next"), b -> {
			TuneSwapClient.CONTROLLER.playNext(key);
			if (this.minecraft != null && this.minecraft.player != null) {
				this.minecraft.player.sendOverlayMessage(
						Component.translatable("tuneswap.menu.queued_next", trackTitle));
			}
			TuneSwap.LOG.info("Row menu: '{}' queued as next", trackTitle);
			close();
		}).bounds(x, y, WIDTH, 18).build());
		y += 22;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.menu.add_playlist"), b -> {
			if (this.minecraft != null) {
				this.minecraft.gui.setScreen(new AddToPlaylistScreen(selectedKeys, parent));
			}
		}).bounds(x, y, WIDTH, 18).build());
		y += 22;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.cancel"), b -> close())
				.bounds(x, y, WIDTH, 18).build());
	}

	private void close() {
		if (this.minecraft != null) {
			this.minecraft.gui.setScreen(parent);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		int x = (this.width - WIDTH) / 2;
		graphics.fill(x - 10, 30, x + WIDTH + 10, this.height - 20, 0xB0000000);
		graphics.text(this.font, Component.translatable("tuneswap.menu.title"), x, 12, 0xFFFFFFFF);
		graphics.text(this.font, ellipsize(trackTitle, WIDTH), x, 26, 0xFFA0A0A0);
		graphics.text(this.font, Component.translatable("tuneswap.menu.hint", selectedKeys.size()),
				x, this.height - 34, 0xFF808080);
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	@Override
	public boolean isInGameUi() {
		return this.minecraft != null && this.minecraft.level != null;
	}

	@Override
	public void onClose() {
		close();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private String ellipsize(String text, int maxWidth) {
		if (this.font.width(text) <= maxWidth) {
			return text;
		}
		StringBuilder builder = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			if (this.font.width(builder.toString() + text.charAt(i)) + 6 > maxWidth) {
				break;
			}
			builder.append(text.charAt(i));
		}
		return builder + "..";
	}
}
