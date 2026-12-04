package com.tuneswap.priority;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Tracks active {@code RECORDS} sounds (jukeboxes and note blocks) through the public
 * {@link SoundEventListener} hook - no mixin required (PLAN §5.7).
 */
public final class RecordWatcher implements SoundEventListener {
	private final List<SoundInstance> active = new ArrayList<>();

	@Override
	public void onPlaySound(SoundInstance instance, WeighedSoundEvents event, float volume) {
		if (instance.getSource() != SoundSource.RECORDS) {
			return;
		}
		active.add(instance);
	}

	public void prune(SoundManager soundManager) {
		if (soundManager == null) {
			return;
		}
		Iterator<SoundInstance> iterator = active.iterator();
		while (iterator.hasNext()) {
			SoundInstance instance = iterator.next();
			if (!soundManager.isActive(instance)) {
				iterator.remove();
			}
		}
	}

	public boolean anyActive() {
		return !active.isEmpty();
	}

	public boolean discActive() {
		for (SoundInstance instance : active) {
			Identifier id = instance.getIdentifier();
			if (id != null && id.getPath().startsWith("music_disc.")) {
				return true;
			}
		}
		return false;
	}

	public boolean noteBlockActive() {
		for (SoundInstance instance : active) {
			Identifier id = instance.getIdentifier();
			if (id != null && id.getPath().startsWith("block.note_block.")) {
				return true;
			}
		}
		return false;
	}

	public int activeCount() {
		return active.size();
	}

	public void clear() {
		active.clear();
	}
}
