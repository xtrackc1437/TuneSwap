package com.tuneswap.local.tags;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Minimal Ogg page walker used to locate the Vorbis comment header packet.
 * <p>
 * The comment header is the <b>second</b> packet of the stream and is almost always spread over
 * one or more later pages, so it cannot be read from the first few kilobytes of the file. Both the
 * tag reader and the cover extractor go through this class to avoid two slightly different (and
 * both wrong) implementations.
 */
final class OggVorbis {
	/** Refuse to walk further than this; a comment header with embedded art is a few MB at most. */
	private static final long MAX_BYTES = 32L * 1024 * 1024;
	private static final int MAX_PAGES = 4096;

	private OggVorbis() {
	}

	/**
	 * Returns the raw comment header packet ({@code 0x03 "vorbis" ...}), or null when the file is
	 * not a Vorbis stream or the header cannot be reached.
	 */
	static byte[] commentPacket(Path path) {
		long budget = MAX_BYTES;
		try (InputStream in = new BufferedInputStream(Files.newInputStream(path), 64 * 1024)) {
			ByteArrayOutputStream carry = new ByteArrayOutputStream();
			for (int page = 0; page < MAX_PAGES && budget > 0; page++) {
				byte[] header = in.readNBytes(27);
				budget -= header.length;
				if (header.length < 27 || header[0] != 'O' || header[1] != 'g' || header[2] != 'g' || header[3] != 'S') {
					return null;
				}
				int headerType = header[5] & 0xFF;
				int segments = header[26] & 0xFF;
				byte[] lacing = in.readNBytes(segments);
				budget -= lacing.length;
				if (lacing.length < segments) {
					return null;
				}
				int bodyLength = 0;
				for (byte value : lacing) {
					bodyLength += value & 0xFF;
				}
				byte[] body = in.readNBytes(bodyLength);
				budget -= body.length;
				if (body.length < bodyLength) {
					return null;
				}

				// A page without the "continuation" flag starts a fresh packet: anything still in the
				// carry buffer belongs to a packet whose tail we never received, so drop it.
				if ((headerType & 0x01) == 0 && carry.size() > 0) {
					carry.reset();
				}

				int cursor = 0;
				for (int i = 0; i < segments; i++) {
					int length = lacing[i] & 0xFF;
					carry.write(body, cursor, length);
					cursor += length;
					if (length < 255) {
						byte[] packet = carry.toByteArray();
						carry.reset();
						if (isCommentHeader(packet)) {
							return packet;
						}
					}
				}
			}
			return null;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static boolean isCommentHeader(byte[] packet) {
		return packet.length >= 7
				&& packet[0] == 3
				&& packet[1] == 'v' && packet[2] == 'o' && packet[3] == 'r'
				&& packet[4] == 'b' && packet[5] == 'i' && packet[6] == 's';
	}
}
