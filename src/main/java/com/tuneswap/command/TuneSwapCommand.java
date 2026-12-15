package com.tuneswap.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.PlaybackController;
import com.tuneswap.audio.PlaybackMode;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.config.TuneSwapConfig;
import com.tuneswap.library.JukeboxLibrary;
import com.tuneswap.library.LibraryTrack;
import com.tuneswap.library.TrackCategory;
import com.tuneswap.local.LocalTrack;
import com.tuneswap.metadata.TrackMeta;
import com.tuneswap.playlist.QueueState;
import com.tuneswap.priority.PriorityMode;
import com.tuneswap.ui.TuneSwapScreen;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Client side {@code /tuneswap} command (alias {@code /ts}).
 */
public final class TuneSwapCommand {
	private TuneSwapCommand() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> {
			dispatcher.register(build("tuneswap"));
			dispatcher.register(build("ts"));
		});
	}

	/**
	 * Builds a Brigadier suggestion provider from a plain list of candidates.
	 * <p>
	 * 26.4 deleted {@code SharedSuggestionProvider.suggest(Iterable, builder)}; its replacement
	 * ({@code SuggestLiteralString#suggestLiteral}) is typed to {@code CommandSourceStack} and only
	 * accepts compile-time literals, while client commands run on {@code FabricClientCommandSource}.
	 * The provider below keeps the old behaviour: prefix-filter on what has been typed so far and
	 * complete the future.
	 */
	private static <S> SuggestionProvider<S> suggesting(List<String> values) {
		return (context, builder) -> {
			String remaining = builder.getRemainingLowerCase();
			for (String value : values) {
				if (remaining.isEmpty() || value.toLowerCase(Locale.ROOT).startsWith(remaining)) {
					builder.suggest(value);
				}
			}
			return builder.buildFuture();
		};
	}

	private static LiteralArgumentBuilder<FabricClientCommandSource> build(String name) {
		return ClientCommands.literal(name)
				.executes(context -> {
					var minecraft = context.getSource().getClient();
					minecraft.execute(() -> minecraft.gui.setScreen(new TuneSwapScreen()));
					return 1;
				})
				.then(ClientCommands.literal("play")
						.then(ClientCommands.argument("track", StringArgumentType.greedyString())
								.suggests(suggesting(trackIds()))
								.executes(context -> {
									String query = StringArgumentType.getString(context, "track");
									TrackKey key = resolve(query);
									if (key == null) {
										context.getSource().sendError(Component.translatable("tuneswap.command.not_found", query));
										return 0;
									}
									if (!TuneSwapClient.CONTROLLER.playTrack(key)) {
										context.getSource().sendError(Component.translatable("tuneswap.command.cannot_play"));
										return 0;
									}
									context.getSource().sendFeedback(Component.translatable("tuneswap.command.playing", key.id()));
									return 1;
								})))
				.then(ClientCommands.literal("playall")
						.then(ClientCommands.argument("category", StringArgumentType.word())
								.suggests(suggesting(categoryIds()))
								.executes(context -> playAll(context.getSource(),
										StringArgumentType.getString(context, "category"))))
						.executes(context -> playAll(context.getSource(), "all")))
				.then(ClientCommands.literal("next").executes(context -> {
					TuneSwapClient.CONTROLLER.next();
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.next"));
					return 1;
				}))
				.then(ClientCommands.literal("prev").executes(context -> {
					TuneSwapClient.CONTROLLER.previous();
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.prev"));
					return 1;
				}))
				.then(ClientCommands.literal("stop").executes(context -> {
					TuneSwapClient.CONTROLLER.stop();
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.stopped"));
					return 1;
				}))
				.then(ClientCommands.literal("list")
						.then(ClientCommands.argument("category", StringArgumentType.word())
								.suggests(suggesting(categoryIds()))
								.executes(context -> {
									String category = StringArgumentType.getString(context, "category");
									listCategory(context.getSource(), category);
									return 1;
								}))
						.executes(context -> {
							listCategory(context.getSource(), "all");
							return 1;
						}))
				.then(ClientCommands.literal("auto").executes(context -> {
					TuneSwapClient.CONTROLLER.setMode(PlaybackMode.AUTO);
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.auto"));
					return 1;
				}))
				.then(ClientCommands.literal("lock").executes(context -> {
					TuneSwapClient.CONTROLLER.setMode(PlaybackMode.LOCKED);
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.locked"));
					return 1;
				}))
				.then(ClientCommands.literal("off").executes(context -> {
					TuneSwapClient.CONTROLLER.setMode(PlaybackMode.OFF);
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.off"));
					return 1;
				}))
				.then(ClientCommands.literal("system")
						.then(ClientCommands.literal("on").executes(context -> {
							TuneSwapClient.CONTROLLER.setMode(PlaybackMode.SYSTEM);
							context.getSource().sendFeedback(Component.translatable("tuneswap.command.system_on"));
							return 1;
						}))
						.then(ClientCommands.literal("off").executes(context -> {
							TuneSwapClient.CONTROLLER.setMode(PlaybackMode.AUTO);
							context.getSource().sendFeedback(Component.translatable("tuneswap.command.system_off"));
							return 1;
						}))
						.executes(context -> {
							context.getSource().sendFeedback(Component.literal(TuneSwapClient.SYSTEM.describe()));
							return 1;
						}))
				.then(ClientCommands.literal("priority")
						.then(ClientCommands.argument("target", StringArgumentType.word())
								.suggests(suggesting(List.of("disc", "noteblock")))
								.then(ClientCommands.argument("mode", StringArgumentType.word())
										.suggests(suggesting(List.of("ignore", "pause", "duck", "stop")))
										.executes(context -> setPriority(context.getSource(),
												StringArgumentType.getString(context, "target"),
												StringArgumentType.getString(context, "mode"),
												-1.0F))
										.then(ClientCommands.argument("level", IntegerArgumentType.integer(0, 100))
												.executes(context -> setPriority(context.getSource(),
														StringArgumentType.getString(context, "target"),
														StringArgumentType.getString(context, "mode"),
														IntegerArgumentType.getInteger(context, "level") / 100.0F)))))
						.executes(context -> {
							context.getSource().sendFeedback(Component.literal(TuneSwapClient.PRIORITY.describe()));
							return 1;
						}))
				.then(ClientCommands.literal("playlist")
						.then(ClientCommands.literal("save")
								.then(ClientCommands.argument("name", StringArgumentType.greedyString())
										.executes(context -> {
											String playlistName = StringArgumentType.getString(context, "name");
											com.tuneswap.playlist.Playlist playlist = TuneSwapClient.PLAYLISTS.create(playlistName);
											playlist.entries().addAll(TuneSwapClient.CONTROLLER.queue().entries());
											playlist.touch();
											TuneSwapClient.PLAYLISTS.save(playlist);
											context.getSource().sendFeedback(Component.literal(
													"saved " + playlist.size() + " tracks to '" + playlistName + "'"));
											return 1;
										})))
						.then(ClientCommands.literal("load")
								.then(ClientCommands.argument("name", StringArgumentType.greedyString())
										.suggests(suggesting(playlistNames()))
										.executes(context -> {
											String playlistName = StringArgumentType.getString(context, "name");
											var playlist = findPlaylist(playlistName);
											if (playlist == null) {
												context.getSource().sendError(Component.literal("No playlist named " + playlistName));
												return 0;
											}
											TuneSwapClient.CONTROLLER.playQueueOf(playlist.entries(), playlist.name());
											context.getSource().sendFeedback(Component.literal(
													"loaded '" + playlist.name() + "' (" + playlist.size() + ")"));
											return 1;
										})))
						.then(ClientCommands.literal("export")
								.then(ClientCommands.argument("name", StringArgumentType.greedyString())
										.suggests(suggesting(playlistNames()))
										.executes(context -> {
											var playlist = findPlaylist(StringArgumentType.getString(context, "name"));
											if (playlist == null) {
												context.getSource().sendError(Component.literal("No such playlist"));
												return 0;
											}
											try {
												Path target = com.tuneswap.playlist.PlaylistIO.exportM3U8(playlist,
														TuneSwapConfig.configDir().resolve("export"));
												context.getSource().sendFeedback(Component.literal("exported to " + target));
												return 1;
											} catch (Exception e) {
												context.getSource().sendError(Component.literal("export failed: " + e.getMessage()));
												return 0;
											}
										})))
						.then(ClientCommands.literal("import")
								.then(ClientCommands.argument("file", StringArgumentType.greedyString())
										.executes(context -> {
											Path file = Path.of(StringArgumentType.getString(context, "file"));
											try {
												var keys = com.tuneswap.playlist.PlaylistIO.importM3U8(file);
												var playlist = TuneSwapClient.PLAYLISTS.create(file.getFileName().toString());
												playlist.entries().addAll(keys);
												playlist.touch();
												TuneSwapClient.PLAYLISTS.save(playlist);
												context.getSource().sendFeedback(Component.literal(
														"imported " + keys.size() + " entries"));
												return 1;
											} catch (Exception e) {
												context.getSource().sendError(Component.literal("import failed: " + e.getMessage()));
												return 0;
											}
										}))))
				.then(ClientCommands.literal("local")
						.then(ClientCommands.argument("folder", StringArgumentType.greedyString())
								.executes(context -> {
									String folder = StringArgumentType.getString(context, "folder");
									TuneSwapClient.LOCAL.loadFolder(Path.of(folder), true);
									context.getSource().sendFeedback(Component.translatable("tuneswap.command.local_scan", folder));
									return 1;
								}))
						.executes(context -> {
							TuneSwapClient.LOCAL.pickAndLoad();
							context.getSource().sendFeedback(Component.translatable("tuneswap.command.local_pick"));
							return 1;
						}))
				.then(ClientCommands.literal("reload").executes(context -> {
					TuneSwapClient.LIBRARY.markDirty();
					TuneSwapClient.LIBRARY.rebuild();
					TuneSwapClient.JUKEBOX.markDirty();
					context.getSource().sendFeedback(Component.translatable("tuneswap.command.reloaded",
							TuneSwapClient.LIBRARY.trackCount(), TuneSwapClient.LIBRARY.poolCount()));
					return 1;
				}))
				.then(ClientCommands.literal("status").executes(context -> {
					status(context.getSource());
					return 1;
				}))
				.then(ClientCommands.literal("hud")
						.then(ClientCommands.literal("on").executes(context -> setHud(context.getSource(), true, null)))
						.then(ClientCommands.literal("off").executes(context -> setHud(context.getSource(), false, null)))
						.then(ClientCommands.literal("always").executes(context -> setHud(context.getSource(), true, "ALWAYS")))
						.then(ClientCommands.literal("change").executes(context -> setHud(context.getSource(), true, "ON_CHANGE")))
						.then(ClientCommands.literal("hidden").executes(context -> setHud(context.getSource(), false, null)))
						.executes(context -> {
							TuneSwapConfig.Hud hud = TuneSwapClient.CONFIG.hud;
							context.getSource().sendFeedback(Component.literal(
									"hud enabled=" + hud.enabled + " style=" + hud.style
											+ " anchor=" + hud.anchor + " visibility=" + hud.visibility
											+ " scale=" + hud.scale + " opacity=" + hud.opacity));
							return 1;
						}))
				.then(ClientCommands.literal("help").executes(context -> {
					help(context.getSource());
					return 1;
				}));
	}

	/** Queues a whole category - the "play all the music" case (music pools + discs + local). */
	private static int playAll(FabricClientCommandSource source, String categoryId) {
		List<TrackKey> keys = new ArrayList<>();
		for (Entry entry : entriesFor(categoryId)) {
			keys.add(entry.key());
		}
		if (keys.isEmpty()) {
			source.sendError(Component.translatable("tuneswap.command.empty_category", categoryId));
			return 0;
		}
		TuneSwapClient.CONTROLLER.setShuffle(TuneSwapClient.CONFIG.playlists.shuffle);
		if (!TuneSwapClient.CONTROLLER.playQueueOf(keys, "command:" + categoryId)) {
			source.sendError(Component.translatable("tuneswap.command.cannot_play"));
			return 0;
		}
		source.sendFeedback(Component.translatable("tuneswap.command.queued", keys.size(), categoryId));
		return 1;
	}

	private static int setHud(FabricClientCommandSource source, boolean enabled, String visibility) {
		TuneSwapConfig.Hud hud = TuneSwapClient.CONFIG.hud;
		hud.enabled = enabled;
		if (visibility != null) {
			hud.visibility = visibility;
		}
		TuneSwapClient.CONFIG.save();
		source.sendFeedback(Component.translatable("tuneswap.command.hud_set",
				String.valueOf(hud.enabled), hud.visibility));
		return 1;
	}

	private static void help(FabricClientCommandSource source) {
		source.sendFeedback(Component.translatable("tuneswap.command.help.header"));
		String[] keys = {
				"open", "play", "control", "mode", "hud", "list", "priority", "playlist", "local", "status"
		};
		for (String key : keys) {
			// grey usage lines, one command per line
			source.sendFeedback(Component.translatable("tuneswap.command.help." + key).withStyle(ChatFormatting.GRAY));
		}
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		TuneSwapConfig.Hud hud = TuneSwapClient.CONFIG.hud;
		source.sendFeedback(Component.literal("mode=" + controller.mode()
				+ " queue=" + controller.queue().size()
				+ " hud=" + (hud.enabled ? "on" : "off") + "/" + hud.visibility
				+ " tracks=" + TuneSwapClient.LIBRARY.trackCount()));
	}

	private static int setPriority(FabricClientCommandSource source, String target, String modeName, float level) {
		PriorityMode mode = PriorityMode.byName(modeName, null);
		if (mode == null) {
			source.sendError(Component.literal("Unknown priority mode: " + modeName));
			return 0;
		}
		TuneSwapConfig.Rule rule = target.equalsIgnoreCase("disc")
				? TuneSwapClient.CONFIG.priority.disc
				: TuneSwapClient.CONFIG.priority.noteblock;
		rule.mode = mode.name();
		if (level >= 0.0F) {
			rule.duck_level = level;
		}
		TuneSwapClient.CONFIG.save();
		source.sendFeedback(Component.literal(target + " -> " + rule.mode + " (" + rule.duck_level + ")"));
		return 1;
	}

	private static void status(FabricClientCommandSource source) {
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		QueueState queue = controller.queue();
		source.sendFeedback(Component.literal("mode=" + controller.mode()
				+ " track=" + (controller.currentTrack() == null ? "-" : controller.currentTrack().id())
				+ " queue=" + (queue.cursor() + 1) + "/" + queue.size()
				+ " repeat=" + queue.repeat() + " shuffle=" + queue.shuffle()));
		source.sendFeedback(Component.literal("duck=" + String.format("%.2f", controller.duckFactor())
				+ " " + TuneSwapClient.PRIORITY.describe()));
		source.sendFeedback(Component.literal("system: " + TuneSwapClient.SYSTEM.describe()));
		source.sendFeedback(Component.literal("local: " + TuneSwapClient.LOCAL.statusLine()));
	}

	private record Entry(TrackKey key, String title, String artist, String id) {
	}

	/**
	 * Every track the commands can address, for one category id. {@code all} means "everything the
	 * player can actually hear": the {@code music.*} pools, the jukebox discs and any scanned local
	 * folder. The GUI uses the same three sources, so the command list no longer stops at the
	 * vanilla background music.
	 */
	private static List<Entry> entriesFor(String categoryId) {
		List<Entry> list = new ArrayList<>();
		boolean all = "all".equals(categoryId);
		boolean local = "local".equals(categoryId);
		boolean discs = "discs".equals(categoryId);

		if (all || local) {
			for (LocalTrack track : TuneSwapClient.LOCAL.tracks()) {
				list.add(new Entry(track.key(), track.displayTitle(),
						track.artist() == null ? "" : track.artist(), track.path()));
			}
			if (local) {
				return list;
			}
		}

		if (all || discs) {
			for (JukeboxLibrary.DiscEntry disc : TuneSwapClient.JUKEBOX.entries()) {
				TrackMeta meta = TuneSwapClient.METADATA.forDisc(disc.songId(), disc.description(), disc.lengthSeconds());
				list.add(new Entry(disc.key(), meta.displayTitle(disc.songId().getPath()),
						meta.artist() == null ? "" : meta.artist(), disc.songId().toString()));
			}
			if (discs) {
				return list;
			}
		}

		for (LibraryTrack track : TuneSwapClient.LIBRARY.category(categoryId).tracks()) {
			TrackMeta meta = TuneSwapClient.METADATA.forSound(track.soundLocation());
			list.add(new Entry(track.key(), meta.displayTitle(track.soundLocation().getPath()),
					meta.artist() == null ? "" : meta.artist(), track.soundLocation().toString()));
		}
		return list;
	}

	private static void listCategory(FabricClientCommandSource source, String categoryId) {
		List<Entry> entries = entriesFor(categoryId);
		source.sendFeedback(Component.literal(categoryId + " (" + entries.size() + ")"));
		int index = 1;
		for (Entry entry : entries) {
			if (index > 200) {
				source.sendFeedback(Component.literal("... " + (entries.size() - 200) + " more"));
				break;
			}
			String artist = entry.artist().isBlank() ? "" : " - " + entry.artist();
			source.sendFeedback(Component.literal(index++ + ". " + entry.title() + artist
					+ " [" + entry.id() + "]"));
		}
	}

	private static TrackKey resolve(String query) {
		TrackKey parsed = TrackKey.parse(query);
		if (parsed != null) {
			return parsed;
		}
		List<Entry> entries = entriesFor("all");
		// 1) exact id (sound location, disc id or local file path)
		for (Entry entry : entries) {
			if (entry.id().equalsIgnoreCase(query)) {
				return entry.key();
			}
		}
		String needle = query.toLowerCase(Locale.ROOT);
		// 2) partial id
		for (Entry entry : entries) {
			if (entry.id().toLowerCase(Locale.ROOT).contains(needle)) {
				return entry.key();
			}
		}
		// 3) title or artist, which is what a player actually types
		for (Entry entry : entries) {
			if (entry.title().toLowerCase(Locale.ROOT).contains(needle)
					|| entry.artist().toLowerCase(Locale.ROOT).contains(needle)) {
				return entry.key();
			}
		}
		TuneSwap.LOG.debug("No track matched '{}'", query);
		return null;
	}

	private static List<String> trackIds() {
		List<String> ids = new ArrayList<>();
		for (Entry entry : entriesFor("all")) {
			ids.add(entry.id());
		}
		return ids;
	}

	private static List<String> playlistNames() {
		List<String> names = new ArrayList<>();
		for (com.tuneswap.playlist.Playlist playlist : TuneSwapClient.PLAYLISTS.all()) {
			names.add(playlist.name());
		}
		return names;
	}

	private static com.tuneswap.playlist.Playlist findPlaylist(String name) {
		for (com.tuneswap.playlist.Playlist playlist : TuneSwapClient.PLAYLISTS.all()) {
			if (playlist.name().equalsIgnoreCase(name)) {
				return playlist;
			}
		}
		return null;
	}

	private static List<String> categoryIds() {
		List<String> ids = new ArrayList<>();
		ids.add("all");
		ids.add("discs");
		ids.add("local");
		for (TrackCategory category : TuneSwapClient.LIBRARY.categories()) {
			ids.add(category.id());
		}
		return ids;
	}
}
