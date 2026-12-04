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

		while (true) {
			byte[] idBytes = new byte[4];
			int read = data.read(idBytes);
			if (read < 4) {
				throw new IOException("WAVE file ended before a data chunk");
			}
			String id = ascii(idBytes, 0, 4);
			int size = readIntLE(data);

			if (id.equals("fmt ")) {
				byte[] fmt = new byte[size];
				data.readFully(fmt);
				formatCode = (fmt[0] & 0xFF) | ((fmt[1] & 0xFF) << 8);
				channels = (fmt[2] & 0xFF) | ((fmt[3] & 0xFF) << 8);
				sampleRate = (fmt[4] & 0xFF) | ((fmt[5] & 0xFF) << 8) | ((fmt[6] & 0xFF) << 16) | ((fmt[7] & 0xFF) << 24);
				bitsPerSample = (fmt[14] & 0xFF) | ((fmt[15] & 0xFF) << 8);
				if ((size & 1) == 1) {
					data.read();
				}
			} else if (id.equals("data")) {
				if (formatCode != 1) {
					throw new IOException("Compressed WAVE is not supported (format " + formatCode + ")");
				}
				if (formatCode < 0) {
					throw new IOException("WAVE data chunk appeared before fmt chunk");
				}
				AudioFormat format = new AudioFormat(sampleRate, bitsPerSample, channels, true, false);
				return new PcmAudioStream(new BoundedStream(in, size), format);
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
