package com.tuneswap.local;

import com.tuneswap.TuneSwap;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLDialog;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLStdinc;
import org.lwjgl.sdl.SDL_DialogFileCallbackI;
import org.lwjgl.system.MemoryUtil;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Native folder picker through SDL3 (26.3 removed GLFW / tinyfd, PLAN §5.15.1).
 * <p>
 * The SDL callback can fire on any thread, so the result is always marshalled back to the client
 * thread. A null list means "error", an empty list means "the user cancelled"; the two are reported
 * separately.
 */
public final class FolderPicker {
	private static final List<SDL_DialogFileCallbackI> LIVE_CALLBACKS = new ArrayList<>();

	public interface Listener {
		/**
		 * @param folder the chosen folder, or null when cancelled / failed
		 * @param error  an error message when SDL reported a failure, otherwise null
		 */
		void onResult(Path folder, String error);
	}

	private FolderPicker() {
	}

	public static void pickFolder(Listener listener) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getWindow() == null) {
			listener.onResult(null, "No game window available");
			return;
		}

		SDL_DialogFileCallbackI[] holder = new SDL_DialogFileCallbackI[1];
		SDL_DialogFileCallbackI callback = (userdata, fileList, filter) -> {
			String picked = null;
			String error = null;
			try {
				if (fileList == 0L) {
					error = SDLError.SDL_GetError();
				} else {
					long first = MemoryUtil.memGetAddress(fileList);
					if (first != 0L) {
						picked = MemoryUtil.memUTF8(first);
					}
					SDLStdinc.nSDL_free(fileList);
				}
			} catch (Throwable t) {
				error = t.toString();
			}

			final String resolvedPath = picked;
			final String resolvedError = error;
			minecraft.execute(() -> {
				LIVE_CALLBACKS.remove(holder[0]);
				listener.onResult(resolvedPath == null ? null : Path.of(resolvedPath), resolvedError);
			});
		};

		holder[0] = callback;
		LIVE_CALLBACKS.add(callback);
		try {
			SDLDialog.SDL_ShowOpenFolderDialog(callback, 0L, minecraft.getWindow().handle(), (CharSequence) null, false);
		} catch (Throwable t) {
			LIVE_CALLBACKS.remove(callback);
			TuneSwap.LOG.warn("SDL folder dialog failed", t);
			listener.onResult(null, t.toString());
		}
	}
}
