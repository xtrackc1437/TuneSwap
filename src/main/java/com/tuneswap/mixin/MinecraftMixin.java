package com.tuneswap.mixin;

import com.tuneswap.TuneSwapClient;
import com.tuneswap.audio.PlaybackController;
import com.tuneswap.audio.PlaybackMode;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.Music;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * M1 / M2 of PLAN §6: takeover of {@code getSituationalMusic()} and duck injection into
 * {@code getMusicVolume()} so vanilla fades to the ducked level by itself.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "getSituationalMusic", at = @At("RETURN"), cancellable = true)
	private void tuneswap$situationalMusic(CallbackInfoReturnable<Music> cir) {
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		if (controller == null || controller.mode() == PlaybackMode.AUTO) {
			return;
		}
		cir.setReturnValue(controller.situationalMusic());
	}

	@Inject(method = "getMusicVolume", at = @At("RETURN"), cancellable = true)
	private void tuneswap$musicVolume(CallbackInfoReturnable<Float> cir) {
		PlaybackController controller = TuneSwapClient.CONTROLLER;
		if (controller == null) {
			return;
		}
		float factor = controller.duckFactor();
		if (factor < 0.999F) {
			cir.setReturnValue(cir.getReturnValue() * factor);
		}
	}
}
