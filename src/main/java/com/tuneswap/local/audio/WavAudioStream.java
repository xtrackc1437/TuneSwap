package com.tuneswap.local.audio;

import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Minimal RIFF/WAVE reader: only uncompressed PCM is playable (PLAN §5.15.4).
 */
public final class WavAudioStream {
	private WavAudioStream() {
	}

	public static AudioStream open(InputStream raw) throws IOException {
		BufferedInputStream in = new BufferedInputStream(raw);
		DataInputStream data = new DataInputStream(in);

		byte[] header = new byte[12];
		data.readFully(header);
		if (!ascii(header, 0, 4).equals("RIFF") || !ascii(header, 8, 4).equals("WAVE")) {
			throw new IOException("Not a RIFF/WAVE file");
		}

		int formatCode = -1;
		int channels = 0;
		int sampleRate = 0;
		int bitsPerSample = 0;
		int blockAlign = 0;
		int validBits = 0;

		while (true) {
			byte[] idBytes = new byte[4];
			int read = data.read(idBytes);
			if (read < 4) {
				throw new IOException("WAVE file ended before a data chunk");
			}
			String id = ascii(idBytes, 0, 4);
			int size = readIntLE(data);

			if (id.equals("fmt ")) {
				if (size < 16 || size > 1024) {
					throw new IOException("Invalid WAVE fmt chunk size " + size);
				}
				byte[] fmt = new byte[size];
				data.readFully(fmt);
				formatCode = le16(fmt, 0);
				channels = le16(fmt, 2);
				sampleRate = le32(fmt, 4);
				blockAlign = le16(fmt, 12);
				bitsPerSample = le16(fmt, 14);
				if (formatCode == 0xFFFE && size >= 26) {
					// WAVE_FORMAT_EXTENSIBLE: the real code lives in the sub-format GUID.
					validBits = le16(fmt, 18);
					int subFormat = le16(fmt, 24);
					if (subFormat == 1 || subFormat == 3) {
						formatCode = subFormat;
					}
				}
				if ((size & 1) == 1) {
					data.read();
				}
			} else if (id.equals("data")) {
				if (formatCode < 0) {
					throw new IOException("WAVE data chunk appeared before fmt chunk");
				}
				if (formatCode != 1 && formatCode != 3) {
					throw new IOException("Compressed WAVE is not supported (format " + formatCode + ")");
				}
				if (channels < 1 || channels > 8 || sampleRate <= 0) {
					throw new IOException("Invalid WAVE header: " + channels + " ch @ " + sampleRate + " Hz");
				}
				// A declared size of 0/0xFFFFFFFF means "until the end of the file" (RF64 writers).
				long length = size <= 0 ? Long.MAX_VALUE : size;
				InputStream pcm = new BoundedStream(in, length);
				return open(pcm, formatCode, channels, sampleRate, bitsPerSample, validBits, blockAlign);
			} else {
				if (size > 0) {
					data.skipNBytes(size);
				}
				if ((size & 1) == 1) {
					data.skipNBytes(1);
				}
			}
		}
	}

	/**
	 * Picks the cheapest stream that OpenAL can actually play.
	 * <p>
	 * Vanilla's {@code OpenAlUtil.audioFormatToOpenAl} only knows mono/stereo at 8 or 16 bit and
	 * throws for everything else - on the sound engine thread, where the exception leaves the
	 * channel permanently broken. 24-bit WAVs did exactly that (2026-12-05 00:32). 16-bit stereo is
	 * therefore piped through untouched, everything else is converted.
	 */
	private static AudioStream open(InputStream pcm, int formatCode, int channels, int sampleRate,
			int bitsPerSample, int validBits, int blockAlign) throws IOException {
		boolean floating = formatCode == 3;
		if (floating && bitsPerSample != 32 && bitsPerSample != 64) {
			throw new IOException("Unsupported float WAVE: " + bitsPerSample + " bit");
		}
		boolean signed = floating || bitsPerSample > 8;
		if (validBits == 0) {
			validBits = bitsPerSample;
		}
		if (validBits != 24 && validBits != bitsPerSample) {
			// Left-justified sample in a wider container: the container width is what gets shifted.
			validBits = bitsPerSample;
		}

		boolean direct = !floating
				&& bitsPerSample == 16
				&& channels <= 2
				&& (blockAlign == 0 || blockAlign == channels * 2);
		if (direct) {
			return new PcmAudioStream(pcm, new AudioFormat(sampleRate, 16, channels, true, false));
		}
		return new Pcm16Stream(pcm, sampleRate, channels, bitsPerSample, signed, false, floating, blockAlign);
	}

	private static int le16(byte[] data, int offset) {
		return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
	}

	private static int le32(byte[] data, int offset) {
		return (data[offset] & 0xFF)
				| ((data[offset + 1] & 0xFF) << 8)
				| ((data[offset + 2] & 0xFF) << 16)
				| ((data[offset + 3] & 0xFF) << 24);
	}

	private static int readIntLE(DataInputStream data) throws IOException {
		int b0 = data.read();
		int b1 = data.read();
		int b2 = data.read();
		int b3 = data.read();
		if ((b0 | b1 | b2 | b3) < 0) {
			throw new IOException("Unexpected end of WAVE file");
		}
		return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
	}

	private static String ascii(byte[] bytes, int offset, int length) {
		return new String(bytes, offset, length, StandardCharsets.US_ASCII);
	}

	/** Limits reads to the declared chunk size so trailing chunks are not played. */
	private static final class BoundedStream extends InputStream {
		private final InputStream delegate;
		private long remaining;

		private BoundedStream(InputStream delegate, long remaining) {
			this.delegate = delegate;
			this.remaining = remaining;
		}

		@Override
		public int read() throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			int value = delegate.read();
			if (value >= 0) {
				remaining--;
			}
			return value;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			if (remaining <= 0) {
				return -1;
			}
			int toRead = (int) Math.min(length, remaining);
			int read = delegate.read(buffer, offset, toRead);
			if (read > 0) {
				remaining -= read;
			}
			return read;
		}

		@Override
		public void close() throws IOException {
			delegate.close();
		}
	}
}
