package com.tuneswap.mixin;

import com.tuneswap.TuneSwapClient;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * M6 of PLAN §6: feeds the external ("system now playing") track name into the vanilla toast.
 */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
	@Inject(method = "getCurrentMusicTranslationKey", at = @At("RETURN"), cancellable = true)
	private void tuneswap$currentMusicKey(CallbackInfoReturnable<String> cir) {
		if (TuneSwapClient.CONTROLLER == null) {
			return;
		}
		String replaced = TuneSwapClient.CONTROLLER.currentMusicTranslationKey(cir.getReturnValue());
		if (replaced != null && !replaced.equals(cir.getReturnValue())) {
			cir.setReturnValue(replaced);
		}
	}
}
