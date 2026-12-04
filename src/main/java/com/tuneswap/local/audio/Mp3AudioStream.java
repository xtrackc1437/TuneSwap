package com.tuneswap.local.audio;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.BitstreamException;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;
import com.tuneswap.TuneSwap;
import net.minecraft.client.sounds.AudioStream;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * Streaming MP3 decoder built on JLayer (LGPL-2.1, shipped as a nested jar). Frames are decoded on
 * demand so a five minute MP3 never has to be resident in memory as PCM.
 */
public final class Mp3AudioStream implements AudioStream {
	private final Bitstream bitstream;
	private final Decoder decoder = new Decoder();

	private AudioFormat format;
	private byte[] pending = new byte[0];
	private int pendingLength;
	private int pendingOffset;
	private byte[] out = new byte[0];
	private boolean eof;

	public Mp3AudioStream(InputStream input) throws IOException {
		this.bitstream = new Bitstream(input);
		if (!decodeNextFrame()) {
			throw new IOException("MP3 file contains no decodable frames");
		}
	}

	@Override
	public AudioFormat getFormat() {
		return format;
	}

	@Override
	public ByteBuffer read(int size) {
		try {
			return readDecoded(size);
		} catch (IOException e) {
			// Throwing here would abort Channel#pumpBuffers on the sound engine thread and leave the
			// channel unusable until the world is reloaded; a dead stream is the safer answer.
			TuneSwap.LOG.warn("MP3 stream ended with an error: {}", e.getMessage());
			return AudioBuffers.empty();
		}
	}

	private ByteBuffer readDecoded(int size) throws IOException {
		int requested = Math.max(1, size);
		if (out.length < requested) {
			out = new byte[requested];
		}
		int total = 0;

		while (total < requested) {
			if (pendingOffset >= pendingLength) {
				if (!decodeNextFrame()) {
					break;
				}
			}
			int copy = Math.min(requested - total, pendingLength - pendingOffset);
			System.arraycopy(pending, pendingOffset, out, total, copy);
			pendingOffset += copy;
			total += copy;
		}

		if (total <= 0) {
			return AudioBuffers.empty();
		}
		// Must be direct - OpenAL receives a raw pointer (see AudioBuffers).
		return AudioBuffers.direct(out, total);
	}

	@Override
	public void close() throws IOException {
		try {
			bitstream.close();
		} catch (BitstreamException e) {
			throw new IOException("Cannot close MP3 stream", e);
		}
	}

	private boolean decodeNextFrame() throws IOException {
		if (eof) {
			return false;
		}
		try {
			Header header = bitstream.readFrame();
			if (header == null) {
				eof = true;
				return false;
			}
			SampleBuffer samples = (SampleBuffer) decoder.decodeFrame(header, bitstream);
			short[] buffer = samples.getBuffer();
			int length = samples.getBufferLength();
			int channels = Math.max(1, samples.getChannelCount());
			int sampleRate = samples.getSampleFrequency();

			if (format == null) {
				format = new AudioFormat(sampleRate, 16, channels, true, false);
			}

			int needed = length * 2;
			if (pending.length < needed) {
				pending = new byte[needed];
			}
			for (int i = 0; i < length; i++) {
				short value = buffer[i];
				pending[i * 2] = (byte) (value & 0xFF);
				pending[i * 2 + 1] = (byte) ((value >> 8) & 0xFF);
			}
			pendingLength = needed;
			pendingOffset = 0;
			bitstream.closeFrame();
			return true;
		} catch (BitstreamException | javazoom.jl.decoder.DecoderException e) {
			eof = true;
			throw new IOException("MP3 decoding failed", e);
		}
	}
}
