package com.tuneswap.local.tags;

import com.tuneswap.local.audio.AudioFormatKind;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;

/**
 * Embedded cover art extraction for the local library (PLAN §5.15.3 extension).
 * <p>
 * Only the picture payload is returned - decoding and GPU upload stay in the HUD layer. Readers are
 * as tolerant as {@link TagReaders}: any inconsistency aborts with null so the caller can fall back
 * to the disc icon instead of surfacing an error.
 */
public final class CoverArt {
	/** ID3 tags that carry 1.8 MB of artwork are normal; anything past this is treated as broken. */
	private static final int MAX_TAG_BYTES = 16 * 1024 * 1024;
	private static final int MAX_IMAGE_BYTES = 8 * 1024 * 1024;

	private CoverArt() {
	}

	/** Returns the front cover image bytes, or null when the file has none. */
	public static byte[] read(Path path, AudioFormatKind kind) {
		try {
			byte[] image = switch (kind) {
				case MP3 -> fromId3(path);
				case FLAC -> fromFlac(path);
				case OGG -> fromOgg(path);
				default -> null;
			};
			if (image == null || image.length < 16 || image.length > MAX_IMAGE_BYTES) {
				return null;
			}
			return looksLikeImage(image) ? image : null;
		} catch (Exception e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ ID3v2 (MP3)

	private static byte[] fromId3(Path path) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			byte[] header = new byte[10];
			file.readFully(header);
			if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') {
				return null;
			}
			int major = header[3] & 0xFF;
			if (major < 3 || major > 4) {
				// 2.x uses three byte frame ids and a different APIC layout; far too rare to be worth
				// the extra branch, and the fallback icon is a perfectly good answer.
				return null;
			}
			int tagSize = syncSafe(header, 6);
			byte[] tag = new byte[Math.min(tagSize, MAX_TAG_BYTES)];
			file.readFully(tag);

			byte[] front = null;
			byte[] first = null;
			int offset = 0;
			while (offset + 10 <= tag.length) {
				if (tag[offset] == 0) {
					break;
				}
				String id = new String(tag, offset, 4, StandardCharsets.US_ASCII);
				int size = major == 4 ? syncSafe(tag, offset + 4) : readIntBE(tag, offset + 4);
				if (size <= 0 || offset + 10 + size > tag.length) {
					break;
				}
				if (id.equals("APIC")) {
					byte[] image = apicImage(tag, offset + 10, size);
					if (image != null) {
						int type = apicType(tag, offset + 10, size);
						if (first == null) {
							first = image;
						}
						if (type == 3) { // front cover
							front = image;
							break;
						}
					}
				}
				offset += 10 + size;
			}
			return front != null ? front : first;
		}
	}

	/** Picture type of an APIC frame body, or -1 when the frame cannot be parsed. */
	private static int apicType(byte[] tag, int offset, int size) {
		int limit = offset + size;
		if (offset >= limit) {
			return -1;
		}
		int cursor = offset + 1;
		int mimeEnd = indexOfZero(tag, cursor, limit);
		if (mimeEnd < 0 || mimeEnd + 1 >= limit) {
			return -1;
		}
		return tag[mimeEnd + 1] & 0xFF;
	}

	private static byte[] apicImage(byte[] tag, int offset, int size) {
		int limit = offset + size;
		if (offset >= limit) {
			return null;
		}
		int encoding = tag[offset] & 0xFF;
		int cursor = offset + 1;
		int mimeEnd = indexOfZero(tag, cursor, limit);
		if (mimeEnd < 0) {
			return null;
		}
		cursor = mimeEnd + 1;
		if (cursor >= limit) {
			return null;
		}
		cursor++; // picture type
		cursor = skipDescription(tag, cursor, limit, encoding);
		if (cursor < 0 || cursor >= limit) {
			return null;
		}
		return slice(tag, cursor, limit);
	}

	private static int skipDescription(byte[] data, int cursor, int limit, int encoding) {
		if (encoding == 1 || encoding == 2) {
			while (cursor + 1 < limit) {
				if (data[cursor] == 0 && data[cursor + 1] == 0) {
					return cursor + 2;
				}
				cursor += 2;
			}
			return -1;
		}
		int end = indexOfZero(data, cursor, limit);
		return end < 0 ? -1 : end + 1;
	}

	// ------------------------------------------------------------------ FLAC

	private static byte[] fromFlac(Path path) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			byte[] magic = new byte[4];
			file.readFully(magic);
			if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
				return null;
			}
			byte[] front = null;
			byte[] first = null;
			while (true) {
				int header = file.read();
				if (header < 0) {
					break;
				}
				boolean last = (header & 0x80) != 0;
				int type = header & 0x7F;
				int length = (file.read() << 16) | (file.read() << 8) | file.read();
				if (length < 0 || length > MAX_TAG_BYTES) {
					break;
				}
				if (type == 6) {
					byte[] block = new byte[length];
					file.readFully(block);
					Picture picture = decodePicture(block, 0, block.length);
					if (picture != null && picture.data != null) {
						if (first == null) {
							first = picture.data;
						}
						if (picture.type == 3) {
							front = picture.data;
							break;
						}
					}
				} else {
					file.seek(file.getFilePointer() + length);
				}
				if (last) {
					break;
				}
			}
			return front != null ? front : first;
		}
	}

	// ------------------------------------------------------------------ Ogg Vorbis

	private static byte[] fromOgg(Path path) {
		byte[] packet = OggVorbis.commentPacket(path);
		if (packet == null || packet.length < 7) {
			return null;
		}
		byte[] picture = pictureFromComments(packet, 7, packet.length);
		if (picture != null) {
			return picture;
		}
		return legacyCoverArt(packet, 7, packet.length);
	}

	private static byte[] pictureFromComments(byte[] data, int offset, int limit) {
		String value = commentValue(data, offset, limit, "METADATA_BLOCK_PICTURE");
		if (value == null) {
			return null;
		}
		byte[] block = decodeBase64(value);
		if (block == null) {
			return null;
		}
		Picture picture = decodePicture(block, 0, block.length);
		return picture == null ? null : picture.data;
	}

	/** Pre-standard "COVERART" comment: base64 of the raw image, no FLAC picture wrapper. */
	private static byte[] legacyCoverArt(byte[] data, int offset, int limit) {
		String value = commentValue(data, offset, limit, "COVERART");
		return value == null ? null : decodeBase64(value);
	}

	private static String commentValue(byte[] data, int offset, int limit, String wanted) {
		try {
			int vendorLength = readIntLE(data, offset);
			offset += 4 + vendorLength;
			int count = readIntLE(data, offset);
			offset += 4;
			for (int i = 0; i < count && offset + 4 <= limit; i++) {
				int length = readIntLE(data, offset);
				offset += 4;
				if (length <= 0 || offset + length > limit) {
					return null;
				}
				String entry = new String(data, offset, length, StandardCharsets.UTF_8);
				offset += length;
				int eq = entry.indexOf('=');
				if (eq > 0 && entry.substring(0, eq).toUpperCase(Locale.ROOT).equals(wanted)) {
					return entry.substring(eq + 1);
				}
			}
		} catch (RuntimeException ignored) {
			// partially parsed comments are useless here - no picture found
		}
		return null;
	}

	// ------------------------------------------------------------------ FLAC picture block

	private record Picture(int type, byte[] data) {
	}

	/** Decodes a FLAC {@code PICTURE} metadata block (also used inside Ogg comments). */
	private static Picture decodePicture(byte[] data, int offset, int limit) {
		try {
			int cursor = offset;
			int type = readIntBE(data, cursor);
			cursor += 4;
			int mimeLength = readIntBE(data, cursor);
			cursor += 4 + mimeLength;
			int descriptionLength = readIntBE(data, cursor);
			cursor += 4 + descriptionLength;
			cursor += 16; // width, height, depth, colours
			int length = readIntBE(data, cursor);
			cursor += 4;
			if (length <= 0 || length > MAX_IMAGE_BYTES || cursor + length > limit) {
				return null;
			}
			return new Picture(type, slice(data, cursor, cursor + length));
		} catch (RuntimeException e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ helpers

	private static byte[] decodeBase64(String value) {
		try {
			String compact = value.replaceAll("\\s", "");
			int padding = (4 - compact.length() % 4) % 4;
			compact = compact + "=".repeat(padding);
			return Base64.getDecoder().decode(compact);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static boolean looksLikeImage(byte[] data) {
		if (data.length < 4) {
			return false;
		}
		// JPEG
		if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
			return true;
		}
		// PNG
		if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
			return true;
		}
		// GIF / BMP / WEBP - NativeImage may still refuse these, the caller falls back
		if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') {
			return true;
		}
		if (data[0] == 'B' && data[1] == 'M') {
			return true;
		}
		return data.length > 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
				&& data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
	}

	private static int indexOfZero(byte[] data, int from, int limit) {
		for (int i = from; i < limit; i++) {
			if (data[i] == 0) {
				return i;
			}
		}
		return -1;
	}

	private static byte[] slice(byte[] data, int from, int to) {
		byte[] result = new byte[to - from];
		System.arraycopy(data, from, result, 0, result.length);
		return result;
	}

	private static int readIntLE(byte[] data, int offset) {
		return (data[offset] & 0xFF)
				| ((data[offset + 1] & 0xFF) << 8)
				| ((data[offset + 2] & 0xFF) << 16)
				| ((data[offset + 3] & 0xFF) << 24);
	}

	private static int readIntBE(byte[] data, int offset) {
		return ((data[offset] & 0xFF) << 24)
				| ((data[offset + 1] & 0xFF) << 16)
				| ((data[offset + 2] & 0xFF) << 8)
				| (data[offset + 3] & 0xFF);
	}

	private static int syncSafe(byte[] data, int offset) {
		return ((data[offset] & 0x7F) << 21)
				| ((data[offset + 1] & 0x7F) << 14)
				| ((data[offset + 2] & 0x7F) << 7)
				| (data[offset + 3] & 0x7F);
	}
}
