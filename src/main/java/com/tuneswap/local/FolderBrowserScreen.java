package com.tuneswap.local;

import com.tuneswap.TuneSwap;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * In-game folder browser (PLAN §5.15.1).
 * <p>
 * Two native backends were tried and both are gone now:
 * <ul>
 *   <li>SDL3 {@code SDL_ShowOpenFolderDialog} - it drives the same event loop as the game window;
 *       cancelling froze the client and picking a folder killed it a few seconds later.</li>
 *   <li>Swing {@code JFileChooser} - the client runs with {@code java.awt.headless=true}, so it
 *       threw {@code HeadlessException} and no dialog ever appeared (see the 22:47 log).</li>
 * </ul>
 * Everything here is vanilla widgets, so click routing is the exact same path the rest of the
 * game uses and no native / AWT state is involved.
 */
public final class FolderBrowserScreen extends Screen {
	private static final int COLUMNS = 3;
	private static final int ROWS = 9;
	private static final int PER_PAGE = COLUMNS * ROWS;
	private static final int ROW_STEP = 22;

	private final Screen parent;
	private final Consumer<Path> onPick;
	private final List<Path> entries = new ArrayList<>();
	private Path directory;
	private int page;

	public FolderBrowserScreen(Screen parent, Path start, Consumer<Path> onPick) {
		super(Component.translatable("tuneswap.folder.title"));
		this.parent = parent;
		this.onPick = onPick;
		this.directory = normalise(start);
	}

	private static Path normalise(Path start) {
		if (start != null && Files.isDirectory(start)) {
			return start.toAbsolutePath();
		}
		Path home = Path.of(System.getProperty("user.home", "."));
		Path music = home.resolve("Music");
		if (Files.isDirectory(music)) {
			return music.toAbsolutePath();
		}
		return home.toAbsolutePath();
	}

	@Override
	protected void init() {
		loadEntries();

		int margin = 10;
		int buttonWidth = (this.width - margin * 2 - (COLUMNS - 1) * 4) / COLUMNS;
		int startIndex = page * PER_PAGE;
		for (int i = 0; i < PER_PAGE; i++) {
			int index = startIndex + i;
			if (index >= entries.size()) {
				break;
			}
			Path entry = entries.get(index);
			int column = i % COLUMNS;
			int row = i / COLUMNS;
			int x = margin + column * (buttonWidth + 4);
			int y = 34 + row * ROW_STEP;
			addRenderableWidget(Button.builder(
							Component.literal(ellipsize(label(entry), buttonWidth - 10)),
							b -> open(entry))
					.bounds(x, y, buttonWidth, 18).build());
		}

		int footerY = this.height - 26;
		int pages = Math.max(1, (entries.size() + PER_PAGE - 1) / PER_PAGE);
		Button previous = addRenderableWidget(Button.builder(Component.literal("<<"), b -> {
			page = Math.max(0, page - 1);
			this.rebuildWidgets();
		}).bounds(margin, footerY, 26, 18).build());
		previous.active = page > 0;

		Button next = addRenderableWidget(Button.builder(Component.literal(">>"), b -> {
			page = Math.min(pages - 1, page + 1);
			this.rebuildWidgets();
		}).bounds(margin + 30, footerY, 26, 18).build());
		next.active = page < pages - 1;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.folder.up"), b -> {
			Path up = this.directory.getParent();
			if (up != null) {
				open(up);
			}
		}).bounds(margin + 62, footerY, 62, 18).build());

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.folder.pick"), b -> {
			Path chosen = this.directory;
			this.minecraft.gui.setScreen(this.parent);
			this.onPick.accept(chosen);
		}).bounds(this.width - margin - 110 - 62, footerY, 110, 18).build());

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.cancel"), b -> this.onClose())
				.bounds(this.width - margin - 58, footerY, 58, 18).build());
	}

	private void open(Path target) {
		if (target == null || !Files.isDirectory(target)) {
			return;
		}
		this.directory = target;
		this.page = 0;
		this.rebuildWidgets();
	}

	private void loadEntries() {
		entries.clear();
		try (Stream<Path> stream = Files.list(directory)) {
			stream.filter(Files::isDirectory)
					.filter(path -> !path.getFileName().toString().startsWith("."))
					.sorted(Comparator.comparing((Path path) -> label(path).toLowerCase(Locale.ROOT)))
					.forEach(entries::add);
		} catch (IOException | SecurityException e) {
			TuneSwap.LOG.debug("Cannot list {}", directory, e);
		}

		// At a drive root there is no parent, so offer the other drives instead.
		if (directory.getParent() == null) {
			for (java.io.File root : java.io.File.listRoots()) {
				Path path = root.toPath();
				if (!path.equals(directory)) {
					entries.add(0, path);
				}
			}
		}

		int pages = Math.max(1, (entries.size() + PER_PAGE - 1) / PER_PAGE);
		if (page >= pages) {
			page = pages - 1;
		}
	}

	private static String label(Path path) {
		Path name = path.getFileName();
		return name == null ? path.toString() : name.toString();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// Backdrop first, then text, then the widgets via super - otherwise the fill covers them.
		graphics.fill(0, 0, this.width, this.height, 0x80000000);
		graphics.text(this.font, ellipsize(directory.toString(), this.width - 20), 10, 8, 0xFFFFFFFF);
		graphics.text(this.font,
				Component.translatable("tuneswap.folder.count", entries.size()), 10, 20, 0xFFA0A0A0);
		if (entries.isEmpty()) {
			graphics.text(this.font, Component.translatable("tuneswap.folder.empty"), 12, 38, 0xFF909090);
		}
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	/**
	 * Keeps the screen on the plain dim-in-world background. No {@code extractBackground()} call -
	 * that is the one that must not be repeated per frame (see TuneSwapScreen for the crash).
	 */
	@Override
	public boolean isInGameUi() {
		return this.minecraft != null && this.minecraft.level != null;
	}

	@Override
	public void onClose() {
		if (this.minecraft != null) {
			this.minecraft.gui.setScreen(this.parent);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private String ellipsize(String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (maxWidth <= 0 || this.font.width(text) <= maxWidth) {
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
