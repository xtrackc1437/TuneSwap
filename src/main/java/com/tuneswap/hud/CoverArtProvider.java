package com.tuneswap.hud;

import com.mojang.blaze3d.platform.NativeImage;
import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.NowPlaying;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Supplies a cover texture for the HUD. Nothing copyrighted is bundled: system artwork is decoded at
 * runtime into a {@link DynamicTexture} and released as soon as the track changes (PLAN §5.9 / R15).
 */
public final class CoverArtProvider {
	private Identifier currentTexture;
	private String currentKey = "";

	/** Returns a texture id, or null when only the placeholder should be drawn. */
	public Identifier textureFor(NowPlaying info) {
		if (info == null || !"system".equals(info.origin())) {
			release();
			return null;
		}
		var session = TuneSwapClient.SYSTEM.session();
		if (session == null || session.art() == null || session.art().length == 0) {
			release();
			return null;
		}

		String key = session.artHash() == null ? String.valueOf(session.art().length) : session.artHash();
		if (key.equals(currentKey) && currentTexture != null) {
			return currentTexture;
		}

		release();
		currentKey = key;
		try {
			NativeImage image = NativeImage.read(session.art());
			DynamicTexture texture = new DynamicTexture(() -> "tuneswap cover " + key, image);
			Identifier id = TuneSwap.id("cover/" + key.replaceAll("[^a-zA-Z0-9_-]", "_"));
			Minecraft.getInstance().getTextureManager().register(id, texture);
			currentTexture = id;
			return id;
		} catch (Exception e) {
			TuneSwap.LOG.debug("Cannot decode system cover art", e);
			currentTexture = null;
			return null;
		}
	}

	public void release() {
		if (currentTexture != null) {
			try {
				Minecraft.getInstance().getTextureManager().release(currentTexture);
			} catch (Exception e) {
				TuneSwap.LOG.debug("Cannot release cover texture", e);
			}
			currentTexture = null;
		}
		currentKey = "";
	}
}
