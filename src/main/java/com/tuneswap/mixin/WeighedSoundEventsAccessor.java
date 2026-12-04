package com.tuneswap.mixin;

import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.Weighted;
import net.minecraft.client.sounds.WeighedSoundEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Exposes the sound list of a sound event so the library can enumerate concrete tracks.
 */
@Mixin(WeighedSoundEvents.class)
public interface WeighedSoundEventsAccessor {
	@Accessor("list")
	List<Weighted<Sound>> tuneswap$getSounds();
}
