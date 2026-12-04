package com.tuneswap.local.audio;

import org.lwjgl.BufferUtils;

import java.nio.ByteBuffer;

/**
 * The sound engine forwards the {@link ByteBuffer} returned by {@code AudioStream#read} straight to
 * OpenAL's {@code alBufferData}, i.e. it needs a <b>native address</b>.
 * <p>
 * A heap buffer ({@code ByteBuffer.wrap(byte[])}) has none: LWJGL resolves the FFM segment anyway and
 * the mixer dereferences garbage, which takes the whole JVM down with
 * {@code EXCEPTION_ACCESS_VIOLATION ... [OpenAL.dll+0x136c4b]} (hs_err_pid39848, 23:15). Vanilla's
 * own {@code ChunkedSampleByteBuf} allocates with {@link BufferUtils#createByteBuffer(int)}; so do we.
 * <p>
 * Native byte order does not matter here because the PCM bytes are produced explicitly (16-bit
 * little endian), not written through a typed view.
 */
final class AudioBuffers {
	private AudioBuffers() {
	}

	/** Wraps {@code length} bytes of {@code data} in a direct buffer, ready for {@code alBufferData}. */
	static ByteBuffer direct(byte[] data, int length) {
		int size = Math.max(0, Math.min(length, data.length));
		ByteBuffer buffer = BufferUtils.createByteBuffer(Math.max(1, size));
		if (size > 0) {
			buffer.put(data, 0, size);
		}
		buffer.flip();
		return buffer;
	}

	/** End of stream: a direct buffer with zero bytes remaining. */
	static ByteBuffer empty() {
		ByteBuffer buffer = BufferUtils.createByteBuffer(1);
		buffer.flip();
		return buffer;
	}
}
