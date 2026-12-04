package com.tuneswap.library;

import com.tuneswap.audio.TrackKey;
import net.minecraft.resources.Identifier;

/**
 * One playable entry of the runtime built library.
 */
public record LibraryTrack(TrackKey key, String poolId, Identifier soundLocation, int weight) {
	public String sortTitle() {
		return soundLocation.getPath();
	}
}
