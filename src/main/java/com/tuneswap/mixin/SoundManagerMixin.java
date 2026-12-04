package com.tuneswap.mixin;

import com.tuneswap.TuneSwap;
import com.tuneswap.TuneSwapClient;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * M3 of PLAN §6: serves synthetic {@code tuneswap:track/*} sound events.
 */
@Mixin(SoundManager.class)
public abstract class SoundManagerMixin {
	@Inject(method = "getSoundEvent", at = @At("RETURN"), cancellable = true)
	private void tuneswap$virtualSoundEvent(Identifier id, CallbackInfoReturnable<WeighedSoundEvents> cir) {
		if (TuneSwapClient.CONTROLLER == null || id == null || !TuneSwap.MOD_ID.equals(id.getNamespace())) {
			return;
		}
		WeighedSoundEvents custom = TuneSwapClient.CONTROLLER.registry().lookup(id);
		if (custom != null) {
			cir.setReturnValue(custom);
		}
	}
}
