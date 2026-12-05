package com.tuneswap.ui;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.NowPlaying;
import com.tuneswap.audio.PlaybackController;
import com.tuneswap.audio.PlaybackMode;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.library.JukeboxLibrary;
import com.tuneswap.library.LibraryTrack;
import com.tuneswap.library.MusicLibrary;
import com.tuneswap.library.TrackCategory;
import com.tuneswap.local.LocalTrack;
import com.tuneswap.metadata.TrackMeta;
import com.tuneswap.playlist.Playlist;
import com.tuneswap.priority.PriorityMode;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Main screen: category tree on the left, track list on the right, playback controls at the bottom
 * (PLAN §5.11 - rebuilt for the 26.3 {@code GuiGraphicsExtractor} API).
 */
public final class TuneSwapScreen extends Screen {
	private enum View {
		LIBRARY, QUEUE, PLAYLISTS
	}

	private record Row(TrackKey key, String title, String artist, String album, String duration, boolean playable,
			String note, int index) {
	}

	/**
	 * 26.3 encodes mouse buttons 1-based ({@code MouseButtonInfo#button()}: 1 = left, 2 = middle,
	 * 3 = right). Proof: {@code AbstractWidget#isValidClickButton} accepts only {@code == 1} and
	 * {@code MouseHandler#onButton} maps 1/2/3 onto isLeft/isMiddle/isRightPressed. Checking
	 * {@code == 0} (the old GLFW numbering) made every row click fall through silently.
	 */
	private static final int MOUSE_LEFT = 1;
	private static final int MOUSE_RIGHT = 3;

	private static final int LEFT_WIDTH = 118;
	private static final int ROW_HEIGHT = 14;
	/**
	 * The tab row occupies y 8..26, so the header line ("n 首") needs its own stratum below it.
	 * 32 used to place both on the same 10 px band and the tabs covered the count; the list loses
	 * eight pixels of height, which costs less than a hidden row count.
	 */
	private static final int HEADER_HEIGHT = 40;
	private static final int FOOTER_HEIGHT = 56;

	private View view = View.LIBRARY;
	private String selectedCategory = MusicLibrary.CATEGORY_ALL;
	private String search = "";
	private int scroll;
	/** Row indices, ascending as inserted; multi-select via Ctrl / Shift. */
	private final java.util.LinkedHashSet<Integer> selection = new java.util.LinkedHashSet<>();
	/** Anchor row for Shift-range and for "play from here". -1 when nothing is selected. */
	private int cursor = -1;
	/** Set when a click swapped the row list under the cursor (opening a playlist). */
	private boolean swallowNextDoubleClick;
	private String selectedPlaylist;
	/** Mode cycler in the sidebar; its label is refreshed when the mode changes elsewhere. */
	private Button modeButton;
	private PlaybackMode shownMode;
	/** Sidebar category buttons by id, so the one being displayed can be disabled. */
	private final java.util.Map<String, Button> categoryButtons = new java.util.LinkedHashMap<>();
	/** Divider lines that separate mode / categories / folder picker; 0 when not drawn. */
	private int modeDividerY;
	private int pickDividerY;
	/** Cheap fingerprint of the local scan, so the list refreshes when the worker finishes. */
	private int localRowsSignature = -1;

	private EditBox searchBox;
	private final List<Row> rows = new ArrayList<>();
	/** Screen to return to (ModMenu / another mod's config screen); null means "back to the game". */
	private final Screen parent;

	public TuneSwapScreen() {
		this(null);
	}

	public TuneSwapScreen(Screen parent) {
		super(Component.translatable("tuneswap.screen.title"));
		this.parent = parent;
	}

	@Override
	public void onClose() {
		if (this.minecraft != null && this.minecraft.gui != null) {
			this.minecraft.gui.setScreen(parent);
		}
	}

	@Override
	protected void init() {
		// tabs
		int tabWidth = 70;
		int tabX = LEFT_WIDTH + 8;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.tab.library"), b -> switchView(View.LIBRARY))
				.bounds(tabX, 8, tabWidth, 18).build());
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.tab.queue"), b -> switchView(View.QUEUE))
				.bounds(tabX + tabWidth + 4, 8, tabWidth, 18).build());
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.tab.playlists"), b -> switchView(View.PLAYLISTS))
				.bounds(tabX + (tabWidth + 4) * 2, 8, tabWidth, 18).build());

		int searchWidth = Math.max(60, this.width - (tabX + (tabWidth + 4) * 3) - 18);
		searchBox = new EditBox(this.font, tabX + (tabWidth + 4) * 3, 8, searchWidth, 18,
				Component.translatable("tuneswap.search.hint"));
		searchBox.setHint(Component.translatable("tuneswap.search.hint"));
		searchBox.setMaxLength(64);
		searchBox.setValue(search);
		searchBox.setResponder(value -> {
			search = value == null ? "" : value;
			scroll = 0;
			clearSelection();
			// Without this the box accepted text but the rows were never re-filtered, which made
			// the search field look completely dead.
			rebuildRows();
		});
		addRenderableWidget(searchBox);

		buildCategoryButtons();
		buildFooter();
		rebuildRows();
	}

	private void switchView(View newView) {
		view = newView;
		scroll = 0;
		clearSelection();
		if (newView == View.PLAYLISTS) {
			// clicking the tab again leaves an opened playlist, back to the playlist list
			selectedPlaylist = null;
		}
		// Outside the library tab no category is on screen, so none of them should look active.
		refreshCategoryButtons();
		rebuildRows();
	}

	private void buildCategoryButtons() {
		// init() runs again on every resize and the widget list is rebuilt from scratch, so the
		// registry must not keep pointing at discarded buttons.
		categoryButtons.clear();
		// The sidebar is three visually separated groups:
		//   1. the mode cycler (what the mod does),
		//   2. the music categories (which rows the list shows),
		//   3. the folder picker (which files exist).
		// They used to be one continuous column of identical buttons, so the mode switch read as
		// just another category and "添加文件夹…" looked like a filter.
		int modeY = HEADER_HEIGHT + 4;
		modeButton = addRenderableWidget(Button.builder(modeLabel(), b -> {
			PlaybackController controller = TuneSwapClient.CONTROLLER;
			PlaybackMode[] cycle = {PlaybackMode.AUTO, PlaybackMode.LOCKED, PlaybackMode.SYSTEM};
			int next = 0;
			for (int i = 0; i < cycle.length; i++) {
				if (cycle[i] == controller.mode()) {
					next = (i + 1) % cycle.length;
					break;
				}
			}
			controller.setMode(cycle[next]);
			shownMode = controller.mode();
			b.setMessage(modeLabel());
			rebuildRows();
		}).bounds(6, modeY, LEFT_WIDTH - 12, 18).build());
		shownMode = TuneSwapClient.CONTROLLER.mode();

		int startY = modeY + 18 + 10;
		modeDividerY = startY - 5;

		List<TrackCategory> categories = new ArrayList<>();
		for (TrackCategory category : TuneSwapClient.LIBRARY.categories()) {
			if (category.size() > 0) {
				categories.add(category);
			}
		}

		int pickY = this.height - FOOTER_HEIGHT - 22;
		pickDividerY = pickY - 6;
		int count = categories.size() + 3; // all + discs + local
		// Shrink the rows when the window is short instead of pushing the folder button under the
		// footer; 18 px is the natural step, 11 the point where a 9 px font still fits.
		int step = Math.max(11, Math.min(18, (pickDividerY - 4 - startY) / Math.max(1, count)));
		int rowHeight = Math.max(10, step - 2);

		int y = startY;
		addCategoryButton(MusicLibrary.CATEGORY_ALL, Component.translatable("tuneswap.category.all"), y, rowHeight);
		y += step;

		for (TrackCategory category : categories) {
			String id = category.id();
			addCategoryButton(id, Component.translatable(category.translationKey()), y, rowHeight);
			y += step;
		}

		addCategoryButton("discs", Component.translatable("tuneswap.category.discs"), y, rowHeight);
		y += step;
		addCategoryButton("local", Component.translatable("tuneswap.category.local"), y, rowHeight);

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.category.local_pick"), b -> {
			TuneSwapClient.LOCAL.pickAndLoad();
		}).bounds(6, pickY, LEFT_WIDTH - 12, 18)
				.tooltip(Tooltip.create(Component.translatable("tuneswap.category.local_pick.tip"))).build());

		refreshCategoryButtons();
	}

	private void addCategoryButton(String id, Component label, int y, int height) {
		Button button = addRenderableWidget(Button.builder(label, b -> {
			if (id.equals(selectedCategory) && view == View.LIBRARY) {
				return; // already showing this category
			}
			selectCategory(id);
		}).bounds(6, y, LEFT_WIDTH - 12, height).build());
		categoryButtons.put(id, button);
	}

	/** Greys out the category that is currently in the list (the one a click would not change). */
	private void refreshCategoryButtons() {
		for (var entry : categoryButtons.entrySet()) {
			boolean showing = view == View.LIBRARY && entry.getKey().equals(selectedCategory);
			entry.getValue().active = !showing;
		}
	}

	private void buildFooter() {
		int y = this.height - FOOTER_HEIGHT + 4;
		int buttonWidth = 54;
		int x = LEFT_WIDTH + 8;

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.play"), b -> {
			PlaybackController controller = TuneSwapClient.CONTROLLER;
			if (!playSelection() && controller.mode() != com.tuneswap.audio.PlaybackMode.LOCKED) {
				controller.toggleLocked();
			}
		}).bounds(x, y, buttonWidth, 18).build());

		x += buttonWidth + 4;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.stop"), b -> TuneSwapClient.CONTROLLER.stop())
				.bounds(x, y, buttonWidth, 18).build());

		x += buttonWidth + 4;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.previous"), b -> {
			TuneSwapClient.CONTROLLER.previous();
			rebuildRows();
		}).bounds(x, y, buttonWidth, 18).build());

		x += buttonWidth + 4;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.next"), b -> {
			TuneSwapClient.CONTROLLER.next();
			rebuildRows();
		}).bounds(x, y, buttonWidth, 18).build());

		x += buttonWidth + 4;
		addRenderableWidget(Button.builder(repeatLabel(), b -> {
			TuneSwapClient.CONTROLLER.setRepeat(TuneSwapClient.CONTROLLER.queue().repeat().cycled());
			b.setMessage(repeatLabel());
		}).bounds(x, y, buttonWidth, 18).build());

		x += buttonWidth + 4;
		addRenderableWidget(Button.builder(shuffleLabel(), b -> {
			boolean next = !TuneSwapClient.CONTROLLER.queue().shuffle();
			TuneSwapClient.CONTROLLER.setShuffle(next);
			b.setMessage(shuffleLabel());
		}).bounds(x, y, buttonWidth, 18).build());

		// Second row. Widths are chosen so the whole row still fits a 544 px wide GUI (scale 4):
		// the previous layout ended at x=604 and pushed the HUD button off screen.
		int y2 = y + 22;
		x = LEFT_WIDTH + 8;
		addRenderableWidget(Button.builder(hudLabel(), b -> {
			TuneSwapConfig.Hud hud = TuneSwapClient.CONFIG.hud;
			// off -> on (fade after each change) -> always -> off
			if (!hud.enabled) {
				hud.enabled = true;
				hud.visibility = "ON_CHANGE";
			} else if ("ALWAYS".equalsIgnoreCase(hud.visibility)) {
				hud.enabled = false;
			} else {
				hud.visibility = "ALWAYS";
			}
			TuneSwapClient.CONFIG.save();
			b.setMessage(hudLabel());
		}).bounds(x, y2, 78, 18)
				.tooltip(Tooltip.create(Component.translatable("tuneswap.button.hud.tip"))).build());

		x += 82;
		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.add_playlist"),
				b -> openAddToPlaylistFromFooter()).bounds(x, y2, 78, 18).build());

		x += 82;
		addRenderableWidget(Button.builder(discRuleLabel(), b -> {
			TuneSwapConfig.Rule rule = TuneSwapClient.CONFIG.priority.disc;
			rule.mode = nextPriority(rule.mode);
			TuneSwapClient.CONFIG.save();
			b.setMessage(discRuleLabel());
		}).bounds(x, y2, 88, 18)
				.tooltip(Tooltip.create(Component.translatable("tuneswap.button.disc_rule.tip"))).build());

		x += 92;
		addRenderableWidget(Button.builder(noteRuleLabel(), b -> {
			TuneSwapConfig.Rule rule = TuneSwapClient.CONFIG.priority.noteblock;
			rule.mode = nextPriority(rule.mode);
			TuneSwapClient.CONFIG.save();
			b.setMessage(noteRuleLabel());
		}).bounds(x, y2, 88, 18)
				.tooltip(Tooltip.create(Component.translatable("tuneswap.button.note_rule.tip"))).build());

		addRenderableWidget(Button.builder(Component.translatable("tuneswap.button.close"), b -> this.onClose())
				.bounds(this.width - 58, y2, 50, 18).build());
	}

	private static String nextPriority(String current) {
		PriorityMode mode = PriorityMode.byName(current, PriorityMode.IGNORE);
		PriorityMode[] values = PriorityMode.values();
		return values[(mode.ordinal() + 1) % values.length].name();
	}

	private Component modeLabel() {
		PlaybackMode mode = TuneSwapClient.CONTROLLER.mode();
		return Component.translatable("tuneswap.button.mode",
				Component.translatable("tuneswap.mode." + mode.name().toLowerCase(Locale.ROOT)));
	}

	private Component repeatLabel() {
		return Component.translatable("tuneswap.button.repeat." + TuneSwapClient.CONTROLLER.queue().repeat().name().toLowerCase(Locale.ROOT));
	}

	private Component shuffleLabel() {
		return Component.translatable(TuneSwapClient.CONTROLLER.queue().shuffle() ? "tuneswap.button.shuffle.on" : "tuneswap.button.shuffle.off");
	}

	private Component hudLabel() {
		TuneSwapConfig.Hud hud = TuneSwapClient.CONFIG.hud;
		if (!hud.enabled) {
			return Component.translatable("tuneswap.button.hud.off");
		}
		return Component.translatable("ALWAYS".equalsIgnoreCase(hud.visibility)
				? "tuneswap.button.hud.always"
				: "tuneswap.button.hud.on");
	}

	private Component discRuleLabel() {
		return Component.translatable("tuneswap.button.disc_rule", TuneSwapClient.CONFIG.priority.disc.mode);
	}

	private Component noteRuleLabel() {
		return Component.translatable("tuneswap.button.note_rule", TuneSwapClient.CONFIG.priority.noteblock.mode);
	}

	private void selectCategory(String id) {
		selectedCategory = id;
		view = View.LIBRARY; // clicking a category from the queue tab shows that category
		scroll = 0;
		clearSelection();
		TuneSwapClient.CONFIG.ui.last_category = id;
		TuneSwapClient.CONFIG.save();
		refreshCategoryButtons();
		rebuildRows();
	}

	// ------------------------------------------------------------------ selection

	/**
	 * Single click selects (Ctrl toggles, Shift extends), double click plays exactly that row - even
	 * when several rows are selected. The footer Play button is what turns a multi-selection into a
	 * queue, so a double click can never accidentally enqueue the whole visible list.
	 */
	private boolean isSelected(int index) {
		return selection.contains(index);
	}

	private void clearSelection() {
		selection.clear();
		cursor = -1;
	}

	private void selectOnly(int index) {
		selection.clear();
		selection.add(index);
		cursor = index;
	}

	private void toggleSelection(int index) {
		if (!selection.remove(index)) {
			selection.add(index);
		}
		cursor = index;
	}

	private void extendSelection(int index) {
		int anchor = cursor >= 0 && cursor < rows.size() ? cursor : index;
		int from = Math.min(anchor, index);
		int to = Math.max(anchor, index);
		selection.clear();
		for (int i = from; i <= to; i++) {
			selection.add(i);
		}
	}

	/** Selected rows in list order, skipping rows that can no longer be played. */
	private List<Row> selectedRows() {
		List<Row> result = new ArrayList<>();
		for (Integer index : selection) {
			if (index >= 0 && index < rows.size()) {
				Row row = rows.get(index);
				if (row.key() != null && row.playable()) {
					result.add(row);
				}
			}
		}
		return result;
	}

	private List<TrackKey> selectedKeys() {
		List<TrackKey> keys = new ArrayList<>();
		for (Row row : selectedRows()) {
			keys.add(row.key());
		}
		return keys;
	}

	/**
	 * Plays the selection: one track plays alone, several become a queue starting at the cursor.
	 * @return false when there is nothing playable selected
	 */
	private boolean playSelection() {
		List<Row> selected = selectedRows();
		if (selected.isEmpty()) {
			return false;
		}
		if (selected.size() == 1) {
			playRow(selected.get(0));
			return true;
		}
		List<TrackKey> keys = selectedKeys();
		int index = 0;
		if (cursor >= 0 && cursor < rows.size() && rows.get(cursor).key() != null) {
			int found = keys.indexOf(rows.get(cursor).key());
			if (found >= 0) {
				index = found;
			}
		}
		TuneSwap.LOG.info("GUI play: {} selected tracks from #{}", keys.size(), index + 1);
		TuneSwapClient.CONTROLLER.playListFrom(keys, index);
		return true;
	}

	/**
	 * Double click: the visible list replaces the queue and playback starts at the clicked row.
	 * <p>
	 * In the queue view the list <b>is</b> the queue (possibly filtered by the search box), so it is
	 * started in place instead of being rebuilt from the filtered subset - otherwise a search would
	 * silently drop the other queued tracks.
	 */
	private void playVisibleFrom(int rowIndex) {
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		Row row = rows.get(rowIndex);
		if (row.key() == null || !row.playable()) {
			return;
		}
		if (view == View.QUEUE) {
			TuneSwap.LOG.info("GUI play: queue position {} ('{}')", row.index() + 1, row.title());
			controller.playQueueIndex(row.index());
			return;
		}
		List<TrackKey> keys = new ArrayList<>();
		int start = -1;
		for (int i = 0; i < rows.size(); i++) {
			Row candidate = rows.get(i);
			if (candidate.key() != null && candidate.playable()) {
				if (i == rowIndex) {
					start = keys.size();
				}
				keys.add(candidate.key());
			}
		}
		if (start < 0) {
			playRow(row);
			return;
		}
		TuneSwap.LOG.info("GUI play: '{}' as #{} of {} visible tracks", row.title(), start + 1, keys.size());
		controller.playListFrom(keys, start);
	}

	/** Double click fallback: exactly one track, replacing whatever was queued. */
	private void playRow(Row row) {
		if (row == null || row.key() == null || !row.playable()) {
			return;
		}
		TuneSwap.LOG.info("GUI play: '{}' (single track)", row.title());
		TuneSwapClient.CONTROLLER.playTrack(row.key());
	}

	// ------------------------------------------------------------------ rows

	private void rebuildRows() {
		rows.clear();
		switch (view) {
			case LIBRARY -> buildLibraryRows();
			case QUEUE -> buildQueueRows();
			case PLAYLISTS -> buildPlaylistRows();
		}
		// Rows can disappear (search, category change); drop indices that no longer exist.
		selection.removeIf(index -> index < 0 || index >= rows.size());
		if (!selection.contains(cursor)) {
			cursor = selection.isEmpty() ? -1 : selection.iterator().next();
		}
	}

	private void buildLibraryRows() {
		if ("local".equals(selectedCategory)) {
			for (LocalTrack track : TuneSwapClient.LOCAL.tracks()) {
				if (!matches(track.displayTitle(), track.artist(), track.fileName())) {
					continue;
				}
				rows.add(new Row(track.key(), track.displayTitle(), track.displayArtist(), track.displayAlbum(),
						track.durationSec() == null ? "-" : TrackMeta.formatTime(track.durationSec()),
						track.playable(), track.playable() ? null : "unsupported", 0));
			}
			return;
		}

		if ("discs".equals(selectedCategory)) {
			for (JukeboxLibrary.DiscEntry disc : TuneSwapClient.JUKEBOX.entries()) {
				TrackMeta meta = TuneSwapClient.METADATA.forDisc(disc.songId(), disc.description(), disc.lengthSeconds());
				if (!matches(meta.displayTitle(disc.songId().getPath()), meta.artist(), disc.songId().toString())) {
					continue;
				}
				rows.add(new Row(disc.key(), meta.displayTitle(disc.songId().getPath()),
						meta.artist() == null ? "-" : meta.artist(),
						meta.album() == null ? "-" : meta.album(),
						TrackMeta.formatTime(disc.lengthSeconds()), true, null, 0));
			}
			return;
		}

		TrackCategory category = TuneSwapClient.LIBRARY.category(selectedCategory);
		for (LibraryTrack track : category.tracks()) {
			TrackMeta meta = TuneSwapClient.METADATA.forSound(track.soundLocation());
			String title = meta.displayTitle(track.soundLocation().getPath());
			if (!matches(title, meta.artist(), track.soundLocation().toString())) {
				continue;
			}
			rows.add(new Row(track.key(), title, meta.artist() == null ? "-" : meta.artist(),
					meta.album() == null ? "-" : meta.album(), meta.displayDuration(), true, null, 0));
		}
	}

	private void buildQueueRows() {
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		int index = 0;
		for (TrackKey key : controller.queue().entries()) {
			TrackMeta meta = controller.metadataFor(key);
			String title = meta.displayTitle(controller.titleFallback(key));
			// Match the same fields the other tabs match; filtering on the internal key alone made
			// a title search return nothing in the queue.
			if (!matches(title, meta.artist(), key.asString())) {
				index++;
				continue;
			}
			rows.add(new Row(key, title, meta.artist() == null ? "-" : meta.artist(),
					meta.album() == null ? "-" : meta.album(), meta.displayDuration(), true,
					index == controller.queue().cursor() ? "playing" : null, index));
			index++;
		}
	}

	private void buildPlaylistRows() {
		if (selectedPlaylist == null) {
			for (Playlist playlist : TuneSwapClient.PLAYLISTS.all()) {
				if (!matches(playlist.name(), "", playlist.id())) {
					continue;
				}
				rows.add(new Row(null, playlist.name(), "", "", String.valueOf(playlist.size()), true,
						"playlist:" + playlist.id(), 0));
			}
			return;
		}
		Playlist playlist = TuneSwapClient.PLAYLISTS.byId(selectedPlaylist);
		if (playlist == null) {
			selectedPlaylist = null;
			return;
		}
		for (TrackKey key : playlist.entries()) {
			TrackMeta meta = TuneSwapClient.CONTROLLER.metadataFor(key);
			String title = meta.displayTitle(TuneSwapClient.CONTROLLER.titleFallback(key));
			if (!matches(title, meta.artist(), key.asString())) {
				continue;
			}
			rows.add(new Row(key, title, meta.artist() == null ? "-" : meta.artist(),
					meta.album() == null ? "-" : meta.album(), meta.displayDuration(), true, null, 0));
		}
	}

	private boolean matches(String title, String artist, String id) {
		if (search == null || search.isBlank()) {
			return true;
		}
		String needle = search.toLowerCase(Locale.ROOT);
		return contains(title, needle) || contains(artist, needle) || contains(id, needle);
	}

	private static boolean contains(String value, String needle) {
		return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// No extractBackground() here: Screen#extractRenderStateWithTooltipAndSubtitles already
		// calls it in the previous stratum. Calling it again re-enters extractBlurredBackground and
		// GuiRenderState throws "Can only blur once per frame".
		int listX = LEFT_WIDTH + 4;
		int listY = HEADER_HEIGHT + 2;
		int listWidth = this.width - listX - 6;
		int listHeight = this.height - FOOTER_HEIGHT - listY - 2;

		graphics.fill(0, 0, LEFT_WIDTH, this.height, 0x60000000);
		graphics.fill(listX, listY, listX + listWidth, listY + listHeight, 0x50000000);
		// Group separators in the sidebar: mode | categories | folder picker.
		if (modeDividerY > 0) {
			graphics.fill(8, modeDividerY, LEFT_WIDTH - 8, modeDividerY + 1, 0x40FFFFFF);
		}
		if (pickDividerY > 0) {
			graphics.fill(8, pickDividerY, LEFT_WIDTH - 8, pickDividerY + 1, 0x40FFFFFF);
		}

		// The mode can change from a command or by leaving the world while this screen is open.
		PlaybackMode currentMode = TuneSwapClient.CONTROLLER.mode();
		if (modeButton != null && currentMode != shownMode) {
			shownMode = currentMode;
			modeButton.setMessage(modeLabel());
		}

		drawList(graphics, listX, listY, listWidth, listHeight, mouseX, mouseY);
		drawHeader(graphics, listX, listWidth);

		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
	}

	/**
	 * Without this override the base class falls back to the panorama plus a blurred menu background
	 * (that branch is meant for the title screen), which is both wrong looking in-game and the
	 * source of the "blur once per frame" crash. In a world we want the plain dim gradient.
	 */
	@Override
	public boolean isInGameUi() {
		return this.minecraft != null && this.minecraft.level != null;
	}

	private void drawHeader(GuiGraphicsExtractor graphics, int listX, int listWidth) {
		String subtitle = switch (view) {
			case LIBRARY -> Component.translatable("tuneswap.header.library", rows.size()).getString();
			case QUEUE -> Component.translatable("tuneswap.header.queue", rows.size()).getString();
			case PLAYLISTS -> Component.translatable("tuneswap.header.playlists", rows.size()).getString();
		};
		if (selection.size() > 1) {
			subtitle = subtitle + "  " + Component.translatable("tuneswap.header.selected", selection.size()).getString();
		}
		graphics.text(this.font, subtitle, listX + 4, HEADER_HEIGHT - 10, 0xFFA0A0A0);

		NowPlaying info = TuneSwapClient.CONTROLLER.snapshot();
		String now = info.hasTrack() || info.hint() != null
				? Component.translatable("tuneswap.header.now", info.hasTrack() ? info.title() : Component.translatable(info.hint()).getString()).getString()
				: "";
		if (!now.isBlank()) {
			int textWidth = this.font.width(now);
			graphics.text(this.font, now, listX + listWidth - textWidth - 4, HEADER_HEIGHT - 10, 0xFF7FD4FF);
		}
	}

	private void drawList(GuiGraphicsExtractor graphics, int listX, int listY, int listWidth, int listHeight, int mouseX, int mouseY) {
		int visible = Math.max(1, listHeight / ROW_HEIGHT);
		int maxScroll = Math.max(0, rows.size() - visible);
		if (scroll > maxScroll) {
			scroll = maxScroll;
		}

		int titleWidth = (int) (listWidth * 0.46F);
		int artistX = listX + 6 + titleWidth;

		for (int i = 0; i < visible; i++) {
			int index = scroll + i;
			if (index >= rows.size()) {
				break;
			}
			Row row = rows.get(index);
			int rowY = listY + i * ROW_HEIGHT;
			boolean hovered = mouseX >= listX && mouseX <= listX + listWidth && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
			boolean selected = isSelected(index);

			if (selected) {
				graphics.fill(listX, rowY, listX + listWidth, rowY + ROW_HEIGHT, 0x50407090);
				// the cursor is the anchor Shift ranges and "play from here" use
				if (index == cursor) {
					graphics.fill(listX, rowY, listX + 2, rowY + ROW_HEIGHT, 0xFF7FD4FF);
				}
			} else if (hovered) {
				graphics.fill(listX, rowY, listX + listWidth, rowY + ROW_HEIGHT, 0x30FFFFFF);
			} else if ((i & 1) == 1) {
				graphics.fill(listX, rowY, listX + listWidth, rowY + ROW_HEIGHT, 0x18000000);
			}

			int textY = rowY + (ROW_HEIGHT - this.font.lineHeight) / 2 + 1;
			int titleColor = row.playable() ? 0xFFFFFFFF : 0xFF808080;
			if ("playing".equals(row.note())) {
				titleColor = 0xFF7FD4FF;
			}
			graphics.text(this.font, trim(row.title(), titleWidth - 10), listX + 6, textY, titleColor);

			if (!row.artist().isBlank() && !row.artist().equals("-")) {
				int artistWidth = (int) (listWidth * 0.26F);
				graphics.text(this.font, trim(row.artist(), artistWidth - 6), artistX, textY, 0xFFB0B0B0);
			}

			String duration = row.duration() == null || row.duration().isBlank() ? "" : row.duration();
			if (!duration.isEmpty()) {
				graphics.text(this.font, duration, listX + listWidth - this.font.width(duration) - 6, textY, 0xFF909090);
			}
		}

		if (rows.isEmpty()) {
			graphics.text(this.font, Component.translatable("tuneswap.list.empty"), listX + 8, listY + 8, 0xFF909090);
		}
	}

	private String trim(String text, int maxWidth) {
		if (text == null) {
			return "";
		}
		if (this.font.width(text) <= maxWidth) {
			return text;
		}
		StringBuilder builder = new StringBuilder();
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (this.font.width(builder.toString() + c) + 6 > maxWidth) {
				break;
			}
			builder.append(c);
		}
		return builder + "..";
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		int button = event.button();
		if (button != MOUSE_LEFT && button != MOUSE_RIGHT) {
			return false;
		}

		int listX = LEFT_WIDTH + 4;
		int listY = HEADER_HEIGHT + 2;
		int listWidth = this.width - listX - 6;
		int listHeight = this.height - FOOTER_HEIGHT - listY - 2;

		if (event.x() < listX || event.x() > listX + listWidth || event.y() < listY || event.y() > listY + listHeight) {
			return false;
		}

		int index = scroll + (int) ((event.y() - listY) / ROW_HEIGHT);
		if (index < 0 || index >= rows.size()) {
			return false;
		}
		Row row = rows.get(index);

		// Opening a playlist replaces the row list, so the second press of a fast double click
		// would otherwise land on whatever track now sits at that index and start playing it.
		if (doubleClick && swallowNextDoubleClick) {
			swallowNextDoubleClick = false;
			return true;
		}
		swallowNextDoubleClick = false;

		if (view == View.PLAYLISTS && selectedPlaylist == null) {
			selectOnly(index);
			if (row.note() != null && row.note().startsWith("playlist:")) {
				selectedPlaylist = row.note().substring("playlist:".length());
				swallowNextDoubleClick = true;
				rebuildRows();
			}
			return true;
		}

		if (button == MOUSE_RIGHT) {
			// Right click opens the row menu (play / play next / add to playlist); when the row is
			// part of a multi-selection the whole selection is what "add to playlist" will use.
			if (row.key() == null || !row.playable()) {
				return true;
			}
			if (!isSelected(index)) {
				selectOnly(index);
			}
			openTrackMenu(row, index);
			return true;
		}

		if (doubleClick) {
			// Double click plays the row and uses the whole visible list as the queue (requested:
			// this is the only way to build a multi-track queue without the playlist screen).
			// The selection is left alone - the first press of the pair already updated it.
			if (row.playable() && row.key() != null) {
				playVisibleFrom(index);
			} else if (row.note() != null && this.minecraft != null && this.minecraft.player != null) {
				this.minecraft.player.sendOverlayMessage(Component.translatable("tuneswap.local.unsupported.hint"));
			}
			return true;
		}

		// Single click only changes the selection.
		if (event.hasShiftDown()) {
			extendSelection(index);
		} else if (event.hasControlDown()) {
			toggleSelection(index);
		} else {
			selectOnly(index);
		}
		return true;
	}

	private void openTrackMenu(Row row, int index) {
		if (this.minecraft == null) {
			return;
		}
		List<TrackKey> keys = new ArrayList<>();
		int start = -1;
		for (int i = 0; i < rows.size(); i++) {
			Row candidate = rows.get(i);
			if (candidate.key() != null && candidate.playable()) {
				if (i == index) {
					start = keys.size();
				}
				keys.add(candidate.key());
			}
		}
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		this.minecraft.gui.setScreen(new TrackMenuScreen(row.key(), row.title(),
				view == View.QUEUE ? controller.queue().entries() : keys,
				view == View.QUEUE ? row.index() : start,
				selectedKeys(), this));
	}

	/** Opens the playlist picker for the given keys (already filtered to playable rows). */
	private void openAddToPlaylist(List<TrackKey> keys) {
		if (this.minecraft == null || keys == null || keys.isEmpty()) {
			return;
		}
		this.minecraft.gui.setScreen(new AddToPlaylistScreen(keys, this));
	}

	/** Used by the footer button: the whole selection, or a hint when nothing is selected. */
	private void openAddToPlaylistFromFooter() {
		List<TrackKey> keys = selectedKeys();
		if (keys.isEmpty()) {
			if (this.minecraft != null && this.minecraft.player != null) {
				this.minecraft.player.sendOverlayMessage(Component.translatable("tuneswap.add_to_playlist.select_first"));
			}
			return;
		}
		openAddToPlaylist(keys);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		int listHeight = this.height - FOOTER_HEIGHT - HEADER_HEIGHT - 4;
		int visible = Math.max(1, listHeight / ROW_HEIGHT);
		int maxScroll = Math.max(0, rows.size() - visible);
		if (vertical > 0) {
			scroll = Math.max(0, scroll - 1);
		} else if (vertical < 0) {
			scroll = Math.min(maxScroll, scroll + 1);
		}
		return true;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void tick() {
		super.tick();
		// keep the queue / freshly scanned folder views in sync while the controller advances
		if (view == View.QUEUE) {
			rebuildRows();
		} else if (view == View.LIBRARY && "local".equals(selectedCategory)) {
			// The scan finishes on a worker thread; only rebuild when its result actually changes,
			// otherwise this would allocate the whole row list 20 times a second.
			int signature = TuneSwapClient.LOCAL.tracks().size() * 31 + (TuneSwapClient.LOCAL.isScanning() ? 1 : 0);
			if (signature != localRowsSignature) {
				localRowsSignature = signature;
				rebuildRows();
			}
		}
	}
}
