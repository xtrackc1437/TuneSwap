package com.tuneswap.local.audio;

import com.tuneswap.TuneSwap;
import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * Converts an arbitrary PCM source into the only formats OpenAL accepts here.
 * <p>
 * {@code OpenAlUtil.audioFormatToOpenAl} maps exactly four combinations - mono/stereo at 8 or 16 bit
 * - and throws {@code IllegalArgumentException} for anything else. That exception is raised on the
 * <b>sound engine</b> thread inside {@code Channel#pumpBuffers}, which leaves the channel broken and
 * every later {@code play()} failing: the user sees "music keeps switching but nothing plays until
 * the world is reloaded". A 24-bit WAV is enough to trigger it (crash log 2026-12-05 00:32).
 * <p>
 * So every WAV is normalised here: 8/16/24/32 bit integers, 32/64 bit float, big or little endian,
 * more than two channels downmixed to the first two, always 16-bit signed little-endian out. The
 * conversion is done in bulk per read, on the sound engine thread, without intermediate objects.
 */
public final class Pcm16Stream implements AudioStream {
	private final InputStream input;
	private final AudioFormat format;

	/** Source layout. */
	private final int channelsIn;
	private final int frameSizeIn;
	private final int bytesPerSample;
	private final boolean unsigned8;
	private final boolean bigEndian;
	private final boolean floating;

	private final int channelsOut;
	private final int frameSizeOut;

	private byte[] raw = new byte[0];
	private byte[] converted = new byte[0];
	private byte[] pending = new byte[0];
	private int pendingLength;

	/**
	 * @param frameSizeIn bytes per source frame (the WAVE {@code blockAlign}); it can exceed
	 *                    {@code channels * bytesPerSample} when the file pads its samples.
	 */
	public Pcm16Stream(InputStream input, int sampleRate, int channels, int bitsPerSample,
			boolean signed, boolean bigEndian, boolean floating, int frameSizeIn) throws IOException {
		if (channels < 1 || bitsPerSample % 8 != 0) {
			throw new IOException("Unsupported PCM layout: " + channels + " ch, " + bitsPerSample + " bit");
		}
		int bytes = bitsPerSample / 8;
		if (bytes != 1 && bytes != 2 && bytes != 3 && bytes != 4 && bytes != 8) {
			throw new IOException("Unsupported PCM sample size: " + bitsPerSample + " bit");
		}
		this.input = input;
		this.channelsIn = channels;
		this.bytesPerSample = bytes;
		this.unsigned8 = bytes == 1 && !signed;
		this.bigEndian = bigEndian;
		this.floating = floating;
		this.frameSizeIn = frameSizeIn > 0 ? frameSizeIn : channels * bytes;
		this.channelsOut = Math.min(channels, 2);
		this.frameSizeOut = channelsOut * 2;
		this.format = new AudioFormat(sampleRate, 16, channelsOut, true, false);
	}

	@Override
	public AudioFormat getFormat() {
		return format;
	}

	@Override
	public ByteBuffer read(int size) {
		try {
			return readFrames(size);
		} catch (IOException e) {
			// Never throw: the sound engine calls read() from its own thread inside
			// Channel#pumpBuffers, and an exception there poisons the channel for the whole session.
			TuneSwap.LOG.debug("PCM read failed, treating as end of stream", e);
			return AudioBuffers.empty();
		}
	}

	private ByteBuffer readFrames(int size) throws IOException {
		int framesWanted = Math.max(1, size / frameSizeOut);
		int needed = framesWanted * frameSizeIn;
		if (raw.length < needed) {
			raw = new byte[needed];
		}

		int total = 0;
		if (pendingLength > 0) {
			total = pendingLength;
			System.arraycopy(pending, 0, raw, 0, pendingLength);
			pendingLength = 0;
		}
		while (total < needed) {
			int read = input.read(raw, total, needed - total);
			if (read < 0) {
				break;
			}
			total += read;
		}

		int frames = total / frameSizeIn;
		if (frames <= 0) {
			keepPartial(raw, total);
			return AudioBuffers.empty();
		}

		int outBytes = frames * frameSizeOut;
		if (converted.length < outBytes) {
			converted = new byte[outBytes];
		}
		convert(raw, frames);
		keepPartial(raw, total - frames * frameSizeIn);
		// Must be direct - OpenAL receives a raw pointer (see AudioBuffers).
		return AudioBuffers.direct(converted, outBytes);
	}

	@Override
	public void close() throws IOException {
		input.close();
	}

	/** Keeps a trailing partial frame so it can be prepended to the next read. */
	private void keepPartial(byte[] source, int length) {
		if (length <= 0) {
			return;
		}
		if (pending.length < length) {
			pending = new byte[length];
		}
		System.arraycopy(source, 0, pending, 0, length);
		pendingLength = length;
	}

	private void convert(byte[] source, int frames) {
		int out = 0;
		for (int frame = 0; frame < frames; frame++) {
			int base = frame * frameSizeIn;
			for (int channel = 0; channel < channelsOut; channel++) {
				int offset = base + channel * bytesPerSample;
				int sample = sample(source, offset);
				converted[out++] = (byte) (sample & 0xFF);
				converted[out++] = (byte) ((sample >> 8) & 0xFF);
			}
		}
	}

	private int sample(byte[] data, int offset) {
		if (floating) {
			double value;
			if (bytesPerSample == 4) {
				value = Float.intBitsToFloat(readInt32(data, offset));
			} else {
				value = Double.longBitsToDouble(readInt64(data, offset));
			}
			int scaled = (int) Math.round(value * 32767.0);
			return clamp16(scaled);
		}
		return switch (bytesPerSample) {
			case 1 -> unsigned8
					? ((data[offset] & 0xFF) - 128) << 8
					: (data[offset] << 8);
			case 2 -> readInt16(data, offset);
			case 3 -> readInt24(data, offset) >> 8;
			default -> readInt32(data, offset) >> 16;
		};
	}

	private int readInt16(byte[] data, int offset) {
		int b0 = data[offset] & 0xFF;
		int b1 = data[offset + 1] & 0xFF;
		return bigEndian ? (short) ((b0 << 8) | b1) : (short) ((b1 << 8) | b0);
	}

	private int readInt24(byte[] data, int offset) {
		int b0 = data[offset] & 0xFF;
		int b1 = data[offset + 1] & 0xFF;
		int b2 = data[offset + 2] & 0xFF;
		int value = bigEndian ? ((b0 << 16) | (b1 << 8) | b2) : ((b2 << 16) | (b1 << 8) | b0);
		// sign extend from 24 bits
		return (value & 0x800000) != 0 ? value | 0xFF000000 : value;
	}

	private int readInt32(byte[] data, int offset) {
		int b0 = data[offset] & 0xFF;
		int b1 = data[offset + 1] & 0xFF;
		int b2 = data[offset + 2] & 0xFF;
		int b3 = data[offset + 3] & 0xFF;
		return bigEndian
				? (b0 << 24) | (b1 << 16) | (b2 << 8) | b3
				: (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
	}

	private long readInt64(byte[] data, int offset) {
		long value = 0L;
		for (int i = 0; i < 8; i++) {
			int index = bigEndian ? offset + i : offset + 7 - i;
			value = (value << 8) | (data[index] & 0xFFL);
		}
		return value;
	}

	private static int clamp16(int value) {
		return value > 32767 ? 32767 : Math.max(value, -32768);
	}
}
