package com.tuneswap.mixin;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Read-only access to the private playback state of {@link MusicManager}.
 */
@Mixin(MusicManager.class)
public interface MusicManagerAccessor {
	@Accessor("currentMusic")
	SoundInstance tuneswap$getCurrentMusic();

	@Accessor("nextSongDelay")
	int tuneswap$getNextSongDelay();

	@Accessor("nextSongDelay")
	void tuneswap$setNextSongDelay(int value);
}
