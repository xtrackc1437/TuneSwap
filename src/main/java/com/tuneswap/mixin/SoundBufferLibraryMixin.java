package com.tuneswap.mixin;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.VirtualTrackRegistry;
import com.tuneswap.local.audio.LocalAudio;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * M4 of PLAN §6: supplies audio bytes for {@code tuneswap:sounds/custom/...} instead of reading them
 * from a resource pack. This is what makes local files and (phase 2) network tracks playable through
 * the vanilla channel.
 */
@Mixin(SoundBufferLibrary.class)
public abstract class SoundBufferLibraryMixin {
	@Inject(method = "getStream", at = @At("HEAD"), cancellable = true)
	private void tuneswap$customStream(Identifier id, boolean looping,
			CallbackInfoReturnable<CompletableFuture<AudioStream>> cir) {
		if (id == null || !TuneSwap.MOD_ID.equals(id.getNamespace())) {
			return;
		}
		if (TuneSwapClient.CONTROLLER == null) {
			return;
		}

		VirtualTrackRegistry.PlayableSource source = TuneSwapClient.CONTROLLER.registry().sourceFor(id);
		if (source == null) {
			return;
		}

		String reference = source.ref();
		cir.setReturnValue(CompletableFuture.supplyAsync(() -> {
			try {
				return LocalAudio.open(Path.of(reference));
			} catch (IOException e) {
				TuneSwap.LOG.warn("Cannot open audio stream for {}", reference, e);
				throw new CompletionException(e);
			}
		}));
	}
}
