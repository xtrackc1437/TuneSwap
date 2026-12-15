package com.tuneswap.audio;

import com.tuneswap.TuneSwap;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.Music;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.valueproviders.ConstantFloat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds one-shot synthetic sound events (PLAN §5.1).
 * <p>
 * A "virtual event" contains exactly one {@link Sound}. For vanilla tracks that sound points at the
 * original ogg so the now-playing toast, subtitles and language keys keep working untouched; for
 * local files it points at a synthetic {@code tuneswap:custom/<hash>} id whose bytes are supplied by
 * {@code SoundBufferLibraryMixin}.
 */
public final class VirtualTrackRegistry {
	public static final String SUBTITLE_KEY = "tuneswap.subtitle.track";

	private final Map<Identifier, WeighedSoundEvents> events = new ConcurrentHashMap<>();
	private final Map<String, PlayableSource> customSources = new LinkedHashMap<>();

	/** A file (or network, phase 2) backed source referenced by a synthetic sound id. */
	public record PlayableSource(String kind, String ref) {
	}

	public WeighedSoundEvents lookup(Identifier eventId) {
		if (!TuneSwap.MOD_ID.equals(eventId.getNamespace())) {
			return null;
		}
		return events.get(eventId);
	}

	public PlayableSource sourceFor(Identifier soundFileId) {
		// soundFileId looks like tuneswap:sounds/custom/<hash>.ogg
		String path = soundFileId.getPath();
		String prefix = "sounds/";
		String suffix = ".ogg";
		if (!path.startsWith(prefix) || !path.endsWith(suffix)) {
			return null;
		}
		return customSources.get(path.substring(prefix.length(), path.length() - suffix.length()));
	}

	public void clear() {
		events.clear();
		customSources.clear();
	}

	/**
	 * Creates (or reuses) the virtual {@link Music} for a track.
	 *
	 * @return null when the track cannot be resolved (missing sound, unsupported kind)
	 */
	public Music musicFor(TrackKey key, int minDelay, int maxDelay, boolean replaceCurrent) {
		Identifier soundLocation = resolveSoundLocation(key);
		if (soundLocation == null) {
			return null;
		}

		Identifier eventId = eventIdFor(key, soundLocation);
		events.computeIfAbsent(eventId, id -> {
			// 26.4: WeighedSoundEvents takes the subtitle Component directly; the old
			// (Identifier, String translationKey) constructor is gone.
			WeighedSoundEvents event = new WeighedSoundEvents(Component.translatable(SUBTITLE_KEY));
			event.addSound(new Sound(
					soundLocation,
					ConstantFloat.of(1.0F),
					ConstantFloat.of(1.0F),
					1,
					Sound.Type.FILE,
					true,
					false,
					0));
			return event;
		});

		Holder<SoundEvent> holder = Holder.direct(SoundEvent.createVariableRangeEvent(eventId));
		return new Music(holder, minDelay, maxDelay, replaceCurrent);
	}

	public Identifier eventIdFor(TrackKey key, Identifier soundLocation) {
		return TuneSwap.id("track/" + shortHash(key.kind() + "|" + soundLocation));
	}

	/** The concrete {@link Sound#getLocation()} used for a track. */
	public Identifier resolveSoundLocation(TrackKey key) {
		if (key.isVanilla()) {
			Identifier parsed = Identifier.tryParse(key.id());
			if (parsed == null) {
				TuneSwap.LOG.warn("Track key is not a valid identifier: {}", key.id());
			}
			return parsed;
		}
		if (key.isFile()) {
			String customPath = "custom/" + shortHash("file|" + key.id());
			customSources.put(customPath, new PlayableSource(TrackKey.KIND_FILE, key.id()));
			return TuneSwap.id(customPath);
		}
		return null;
	}

	public static String shortHash(String input) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			byte[] bytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(16);
			for (int i = 0; i < 8; i++) {
				sb.append(String.format("%02x", bytes[i]));
			}
			return sb.toString();
		} catch (Exception e) {
			return Integer.toHexString(input.hashCode());
		}
	}
}
