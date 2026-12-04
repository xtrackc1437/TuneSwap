package com.tuneswap.ui;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.playlist.Playlist;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Small modal shown when a track is sent to a playlist (right click in the list, or the footer
 * button). Pure vanilla widgets - the hand-drawn list in {@link TuneSwapScreen} is only used where
 * a scrollable, information dense table is needed.
 */
public final class AddToPlaylistScreen extends Screen {
	private static final int ROW_HEIGHT = 20;
	private static final int MAX_ROWS = 8;

	private final List<TrackKey> keys;
	private final Screen parent;

	public AddToPlaylistScreen(List<TrackKey> keys, Screen parent) {
		super(Component.translatable("tuneswap.add_to_playlist.title"));
		this.keys = List.copyOf(keys);
		this.parent = parent;
	}

	@Override
	protected void init() {
		List<Playlist> playlists = new ArrayList<>(TuneSwapClient.PLAYLISTS.all());
		int width = 220;
		int x = (this.width - width) / 2;
		int y = 34;
		int shown = Math.min(playlists.size(), MAX_ROWS);
		for (int i = 0; i < shown; i++) {
			Playlist playlist = playlists.get(i);
			String label = playlist.name() + "  (" + playlist.size() + ")";
			addRenderableWidget(Button.builder(Component.literal(ellipsize(label, width - 12)), b -> addTo(playlist))
					.bounds(x, y, width, 18).build());
			y += ROW_HEIGHT;
		}
		if (playlists.size() > shown) {
			y += 2;
		}

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.add_to_playlist.new"), b -> createAndAdd())
				.bounds(x, y, width, 18).build());
		y += ROW_HEIGHT;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.cancel"), b -> this.onClose())
				.bounds(x, y, width, 18).build());
	}

	private void addTo(Playlist playlist) {
		int added = 0;
		for (TrackKey key : keys) {
			if (!playlist.entries().contains(key)) {
				playlist.entries().add(key);
				added++;
			}
		}
		playlist.touch();
		TuneSwapClient.PLAYLISTS.save(playlist);
		TuneSwap.LOG.info("Added {} track(s) to playlist '{}'", added, playlist.name());
		notifyDone(added, playlist.name());
	}

	private void createAndAdd() {
		String name = Component.translatable("tuneswap.playlist.default_name",
				TuneSwapClient.PLAYLISTS.all().size() + 1).getString();
		Playlist playlist = TuneSwapClient.PLAYLISTS.create(name);
		playlist.entries().addAll(keys);
		playlist.touch();
		TuneSwapClient.PLAYLISTS.save(playlist);
		TuneSwap.LOG.info("Created playlist '{}' with {} track(s)", name, keys.size());
		notifyDone(keys.size(), name);
	}

	private void notifyDone(int added, String playlistName) {
		if (this.minecraft == null) {
			return;
		}
		if (this.minecraft.player != null) {
			this.minecraft.player.sendOverlayMessage(
					Component.translatable("tuneswap.add_to_playlist.added", added, playlistName));
		}
		this.minecraft.gui.setScreen(parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		int width = 220;
		int x = (this.width - width) / 2;
		graphics.fill(x - 8, 26, x + width + 8, this.height - 12, 0xB0000000);
		graphics.text(this.font, Component.translatable("tuneswap.add_to_playlist.title"), x, 8, 0xFFFFFFFF);
		graphics.text(this.font, Component.translatable("tuneswap.add_to_playlist.count", keys.size()),
				x, 17, 0xFFA0A0A0);
		graphics.text(this.font, Component.translatable("tuneswap.add_to_playlist.hint"),
				x, this.height - 24, 0xFF808080);
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	@Override
	public boolean isInGameUi() {
		return this.minecraft != null && this.minecraft.level != null;
	}

	@Override
	public void onClose() {
		if (this.minecraft != null) {
			this.minecraft.gui.setScreen(parent);
		}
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
