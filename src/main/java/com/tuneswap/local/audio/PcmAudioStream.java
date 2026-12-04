package com.tuneswap.local.audio;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Streams raw PCM data. Used for WAV (after the header) and for decoded MP3 frames.
 */
public final class PcmAudioStream implements AudioStream {
	private final InputStream input;
	private final AudioFormat format;

	public PcmAudioStream(InputStream input, AudioFormat format) {
		this.input = input;
		this.format = format;
	}

	@Override
	public AudioFormat getFormat() {
		return format;
	}

	@Override
	public ByteBuffer read(int size) throws IOException {
		byte[] buffer = new byte[Math.max(1, size)];
		int total = 0;
		while (total < buffer.length) {
			int read = input.read(buffer, total, buffer.length - total);
			if (read < 0) {
				break;
			}
			total += read;
		}
		if (total <= 0) {
			return ByteBuffer.allocate(0);
		}
		return ByteBuffer.wrap(total == buffer.length ? buffer : Arrays.copyOf(buffer, total));
	}

	@Override
	public void close() throws IOException {
		input.close();
	}
}
