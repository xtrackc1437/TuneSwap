package com.tuneswap.hud;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.NowPlaying;
import com.tuneswap.audio.TrackKey;
import com.tuneswap.local.audio.AudioFormatKind;
import com.tuneswap.local.audio.LocalAudio;
import com.tuneswap.local.tags.CoverArt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * Supplies a cover texture for the HUD artwork slot.
 * <p>
 * Two sources exist: the artwork of the operating system media session (SYSTEM mode) and the cover
 * embedded in a local file's tags (MP3 {@code APIC}, FLAC/Ogg {@code PICTURE}). Nothing copyrighted
 * is bundled (PLAN §5.9 / R15); every texture is decoded at runtime.
 * <p>
 * Cost model: reading tags and decoding a JPEG/PNG takes milliseconds to tens of milliseconds, far
 * too long for the render thread, so both happen on a single background worker and the ready image
 * is handed to the GPU on a later frame. The image is cropped to a centred square and area-averaged
 * down to {@link #TEXTURE_SIZE}² - the card slot is 28 px, so a full resolution cover would only
 * waste video memory.
 * <p>
 * Textures are cached per track (LRU, {@link #MAX_CACHED_TEXTURES}). Creating and destroying a
 * {@code GpuTexture} for every track change - and worse, closing one that the frame being drawn
 * still references - makes the driver wait on the GPU. Eight 64x64 textures cost 128 KB of VRAM,
 * which is a far better trade than a texture delete per song.
 */
public final class CoverArtProvider {
	/** Side length of the uploaded texture. 64 px is plenty for the 28 px slot and scales cleanly. */
	private static final int TEXTURE_SIZE = 64;
	private static final int MAX_CACHED_TEXTURES = 8;

	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "TuneSwap cover art");
		thread.setDaemon(true);
		return thread;
	});

	private static final AtomicInteger TEXTURE_IDS = new AtomicInteger();

	private enum State {
		LOADING, READY, EMPTY, FAILED
	}

	private final Object lock = new Object();

	/** Access ordered: the least recently shown cover is the first to go. */
	private final Map<String, Identifier> textures = new LinkedHashMap<>(16, 0.75F, true);

	private volatile String slotKey = "";
	private volatile State state = State.EMPTY;
	private volatile NativeImage slotImage;
	private volatile long generation;

	private String cachedFileValue = "";
	private TrackKey cachedFileKey;
	private String cachedSystemHash;
	private String cachedSystemKey = "";

	/**
	 * Returns the texture to draw, or null while nothing is available yet. Calling this is what
	 * kicks off loading, so the HUD only pays for covers of tracks it actually shows.
	 */
	public Identifier textureFor(NowPlaying info) {
		String key = keyFor(info);
		if (key == null) {
			cancel();
			return null;
		}
		Identifier cached = textures.get(key);
		if (cached != null) {
			// Anything still loading belongs to a track that is no longer on screen.
			if (!key.equals(slotKey)) {
				cancel();
			}
			return cached;
		}
		if (!key.equals(slotKey)) {
			begin(key, info);
		}
		NativeImage image = slotImage;
		if (state == State.READY && image != null) {
			return upload(key, image);
		}
		return null;
	}

	/** True while a cover for this track is still being read - the HUD shows a placeholder instead of the disc. */
	public boolean isLoading(NowPlaying info) {
		String key = keyFor(info);
		return key != null && key.equals(slotKey) && state == State.LOADING;
	}

	/** Abandons the current load and frees its image, but keeps already uploaded textures cached. */
	public void cancel() {
		NativeImage image;
		synchronized (lock) {
			generation++;
			image = slotImage;
			slotImage = null;
			slotKey = "";
			state = State.EMPTY;
		}
		closeQuietly(image);
	}

	/** Releases every cached texture. Only safe once the game is shutting down. */
	public void close() {
		cancel();
		for (Identifier id : textures.values()) {
			releaseQuietly(id);
		}
		textures.clear();
	}

	// ------------------------------------------------------------------ loading

	private void begin(String key, NowPlaying info) {
		NativeImage stale;
		long token;
		synchronized (lock) {
			stale = slotImage;
			slotImage = null;
			slotKey = key;
			token = ++generation;
			state = State.EMPTY;
		}
		closeQuietly(stale);

		byte[] systemArt = null;
		String filePath = null;
		if ("system".equals(info.origin())) {
			var session = TuneSwapClient.SYSTEM.session();
			systemArt = session == null ? null : session.art();
			if (systemArt == null || systemArt.length == 0) {
				return;
			}
		} else if (info.key() != null && info.key().isFile()) {
			filePath = info.key().id();
			if (!mayHaveEmbeddedArt(filePath)) {
				return; // WAV/M4A: no tag container, do not even open the file
			}
		} else {
			return;
		}

		state = State.LOADING;
		byte[] art = systemArt;
		String path = filePath;
		WORKER.execute(() -> load(token, key, art, path));
	}

	private void load(long token, String key, byte[] systemArt, String filePath) {
		NativeImage image = null;
		try {
			byte[] art = systemArt;
			if (art == null && filePath != null) {
				Path path = Path.of(filePath);
				AudioFormatKind kind = LocalAudio.detect(path);
				art = CoverArt.read(path, kind);
			}
			if (art != null) {
				image = squareThumbnail(art);
			}
		} catch (Throwable t) {
			// A broken tag must never break playback; the HUD falls back to the disc icon.
			TuneSwap.LOG.debug("Cannot read cover art for {}", key, t);
		}

		boolean stale;
		synchronized (lock) {
			stale = token != generation;
			if (!stale) {
				slotImage = image;
				state = image != null ? State.READY : State.EMPTY;
			}
		}
		if (stale) {
			closeQuietly(image);
		}
	}

	/**
	 * Runs on the render thread: {@code TextureResources.from2dImage} uploads to the GPU immediately.
	 * <p>
	 * 26.4 replaced {@code DynamicTexture} with the provider model: an image-backed texture is a
	 * {@link TextureResources} handle registered through {@link ExternalTextureProvider}, and the
	 * sampler is chosen when the resources are built instead of being a mutable field.
	 */
	private Identifier upload(String key, NativeImage image) {
		try {
			// The default sampler is NEAREST minification, which turns a 64 px cover squeezed into
			// the 28 px slot into stipple. blit reads sampler() from the handle at draw time, so
			// passing a LINEAR/CLAMP sampler here is enough - no pipeline change needed.
			GpuSampler sampler = RenderSystem.getSamplerCache().getSampler(
					AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
					FilterMode.LINEAR, FilterMode.LINEAR, false);
			TextureResources resources = TextureResources.from2dImage(() -> "tuneswap cover " + key, image, sampler);
			Identifier id = TuneSwap.id("cover/art_" + TEXTURE_IDS.incrementAndGet());
			Minecraft.getInstance().getTextureManager()
					.registerProvider(id, new ExternalTextureProvider(resources));
			slotImage = null; // ownership moved to the texture; closing it now would be a use-after-free
			state = State.READY;
			remember(key, id);
			return id;
		} catch (Exception e) {
			TuneSwap.LOG.warn("Cannot upload cover art for {}", key, e);
			closeQuietly(image);
			slotImage = null;
			state = State.FAILED;
			return null;
		}
	}

	/** Adds a texture to the LRU and releases whatever falls out of it. */
	private void remember(String key, Identifier id) {
		textures.put(key, id);
		while (textures.size() > MAX_CACHED_TEXTURES) {
			Iterator<Map.Entry<String, Identifier>> iterator = textures.entrySet().iterator();
			Identifier evicted = iterator.next().getValue();
			iterator.remove();
			// The evicted entry has not been drawn for at least MAX_CACHED_TEXTURES track changes,
			// so it cannot be part of the frame currently in flight.
			releaseQuietly(evicted);
		}
	}

	private void releaseQuietly(Identifier id) {
		try {
			Minecraft.getInstance().getTextureManager().release(id);
		} catch (Exception e) {
			TuneSwap.LOG.debug("Cannot release cover texture", e);
		}
	}

	// ------------------------------------------------------------------ image work

	/**
	 * Decodes the picture and returns a {@link #TEXTURE_SIZE}² thumbnail: centre-cropped (covers are
	 * square in practice, but a non-square scan should not be squeezed) and box-filtered so that
	 * downscaling a 1000 px JPEG does not turn into noise.
	 * <p>
	 * Decoding goes through {@link ImageIO} rather than {@code NativeImage.read}: in 26.3 that method
	 * validates the header with {@code PngInfo.validateHeader} and rejects everything else
	 * ("Bad PNG Signature"), while most embedded covers are JPEG. The decoded pixels are copied into
	 * a RGBA {@link NativeImage} so the GPU upload path stays the vanilla one.
	 */
	private static NativeImage squareThumbnail(byte[] art) throws IOException {
		BufferedImage source = decodeScaled(art);
		if (source == null) {
			throw new IOException("Unsupported cover image");
		}
		int width = source.getWidth();
		int height = source.getHeight();
		int side = Math.min(width, height);
		if (side <= 0) {
			return null;
		}
		// One bulk conversion instead of width*height getRGB(x, y) calls; ARGB is what setPixel wants.
		int[] pixels = source.getRGB(0, 0, width, height, null, 0, width);
		int left = (width - side) / 2;
		int top = (height - side) / 2;
		NativeImage target = new NativeImage(NativeImage.Format.RGBA, TEXTURE_SIZE, TEXTURE_SIZE, false);
		for (int y = 0; y < TEXTURE_SIZE; y++) {
			int y0 = top + (int) ((long) y * side / TEXTURE_SIZE);
			int y1 = top + (int) ((long) (y + 1) * side / TEXTURE_SIZE);
			if (y1 <= y0) {
				y1 = y0 + 1;
			}
			for (int x = 0; x < TEXTURE_SIZE; x++) {
				int x0 = left + (int) ((long) x * side / TEXTURE_SIZE);
				int x1 = left + (int) ((long) (x + 1) * side / TEXTURE_SIZE);
				if (x1 <= x0) {
					x1 = x0 + 1;
				}
				long alpha = 0;
				long red = 0;
				long green = 0;
				long blue = 0;
				int count = 0;
				for (int sy = y0; sy < y1; sy++) {
					int row = sy * width;
					for (int sx = x0; sx < x1; sx++) {
						int argb = pixels[row + sx];
						alpha += (argb >>> 24) & 0xFF;
						red += (argb >> 16) & 0xFF;
						green += (argb >> 8) & 0xFF;
						blue += argb & 0xFF;
						count++;
					}
				}
				int pixel = ((int) (alpha / count) << 24)
						| ((int) (red / count) << 16)
						| ((int) (green / count) << 8)
						| (int) (blue / count);
				target.setPixel(x, y, pixel);
			}
		}
		return target;
	}

	/**
	 * Decodes the picture at a fraction of its stored resolution.
	 * <p>
	 * A 1500x1500 cover is 2.25 M pixels of JPEG work for a 28 px slot. Handing the reader a
	 * power-of-two source subsampling makes libjpeg use its scaled DCT path (1/2, 1/4, 1/8), which
	 * cuts both decode time and the temporary heap several fold; PNG ignores the hint but still ends
	 * up with a smaller intermediate image. Browsers do the same thing for thumbnails.
	 */
	private static BufferedImage decodeScaled(byte[] art) throws IOException {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(art))) {
			if (input == null) {
				return null;
			}
			Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
			if (!readers.hasNext()) {
				return null;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(input, true, true);
				int side = Math.min(reader.getWidth(0), reader.getHeight(0));
				int step = 1;
				while (side / step > TEXTURE_SIZE * 2) {
					step <<= 1;
				}
				ImageReadParam param = reader.getDefaultReadParam();
				if (step > 1) {
					param.setSourceSubsampling(step, step, 0, 0);
				}
				try {
					return reader.read(0, param);
				} catch (IOException | RuntimeException e) {
					// Some readers reject subsampling for exotic colour models; decode in full then.
					reader.reset();
					return reader.read(0, reader.getDefaultReadParam());
				}
			} finally {
				reader.dispose();
			}
		}
	}

	private static boolean mayHaveEmbeddedArt(String filePath) {
		String lower = filePath.toLowerCase(Locale.ROOT);
		return lower.endsWith(".mp3") || lower.endsWith(".ogg") || lower.endsWith(".flac");
	}

	/**
	 * Cache key for the current track. Called two or three times per frame, so the string is built
	 * once per track rather than once per call (a file path makes a long, allocation heavy key).
	 */
	private String keyFor(NowPlaying info) {
		if (info == null) {
			return null;
		}
		if ("system".equals(info.origin())) {
			var session = TuneSwapClient.SYSTEM.session();
			if (session == null || session.art() == null || session.art().length == 0) {
				return null;
			}
			String hash = session.artHash();
			if (hash != null) {
				if (hash.equals(cachedSystemHash)) {
					return cachedSystemKey;
				}
				cachedSystemHash = hash;
				cachedSystemKey = "system:" + hash;
				return cachedSystemKey;
			}
			return "system:" + session.art().length;
		}
		if (info.key() != null && info.key().isFile()) {
			TrackKey key = info.key();
			if (key.equals(cachedFileKey)) {
				return cachedFileValue;
			}
			cachedFileKey = key;
			cachedFileValue = "file:" + key.id();
			return cachedFileValue;
		}
		return null;
	}

	private static void closeQuietly(NativeImage image) {
		if (image == null) {
			return;
		}
		try {
			image.close();
		} catch (Exception e) {
			TuneSwap.LOG.debug("Cannot release cover image", e);
		}
	}
}
