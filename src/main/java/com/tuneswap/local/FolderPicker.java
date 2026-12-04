package com.tuneswap.local;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import net.minecraft.client.Minecraft;

import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Folder picker backed by Swing's {@link JFileChooser} (PLAN §5.15.1).
 * <p>
 * The previous SDL3 implementation ({@code SDL_ShowOpenFolderDialog}) killed the process: the
 * dialog lives on the same SDL instance that drives the game window, cancelling it left the client
 * unresponsive and picking a folder crashed a few seconds later, both without a Java crash report
 * (i.e. native). Every native call is gone now: the chooser runs on its own daemon thread (Swing on
 * the EDT), never touches the render thread, and the result is marshalled back with
 * {@link Minecraft#execute}.
 */
public final class FolderPicker {
	public interface Listener {
		/**
		 * @param folder the chosen folder, or null when cancelled / failed
		 * @param error  an error message when the dialog itself failed, otherwise null
		 */
		void onResult(Path folder, String error);
	}

	private FolderPicker() {
	}

	public static void pickFolder(Listener listener) {
		Path start = startDirectory();
		Thread thread = new Thread(() -> {
			Path chosen = null;
			String error = null;
			try {
				AtomicReference<Path> result = new AtomicReference<>();
				SwingUtilities.invokeAndWait(() -> {
					try {
						UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
					} catch (Exception ignored) {
						// the cross platform look and feel is fine
					}
					JFileChooser chooser = new JFileChooser();
					if (start != null) {
						chooser.setCurrentDirectory(start.toFile());
					}
					chooser.setDialogTitle("TuneSwap - choose a music folder");
					chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
					chooser.setAcceptAllFileFilterUsed(false);
					chooser.setMultiSelectionEnabled(false);
					if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION
							&& chooser.getSelectedFile() != null) {
						result.set(chooser.getSelectedFile().toPath());
					}
				});
				chosen = result.get();
			} catch (Throwable t) {
				error = t.toString();
				TuneSwap.LOG.warn("Swing folder chooser failed", t);
			}

			final Path folder = chosen;
			final String message = error;
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft != null) {
				minecraft.execute(() -> listener.onResult(folder, message));
			} else {
				listener.onResult(folder, message);
			}
		}, "TuneSwap-FolderPicker");
		thread.setDaemon(true);
		thread.start();
	}

	private static Path startDirectory() {
		try {
			String last = TuneSwapClient.CONFIG == null ? null : TuneSwapClient.CONFIG.local.last_folder;
			if (last != null && !last.isBlank()) {
				Path path = Path.of(last);
				if (Files.isDirectory(path)) {
					return path;
				}
			}
			Path music = Path.of(System.getProperty("user.home", "."), "Music");
			if (Files.isDirectory(music)) {
				return music;
			}
		} catch (Exception ignored) {
			// fall through to the chooser default
		}
		return null;
	}
}
