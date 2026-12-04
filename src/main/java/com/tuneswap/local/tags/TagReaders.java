package com.tuneswap.local.tags;

import com.tuneswap.local.audio.AudioFormatKind;
import com.tuneswap.metadata.TrackMeta;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Hand written tag readers for Ogg Vorbis, FLAC and ID3v2 (PLAN §5.15.3). Every reader is fault
 * tolerant: on any inconsistency it returns whatever was parsed so far, and the caller falls back to
 * the file name.
 */
public final class TagReaders {
	private TagReaders() {
	}

	public static TrackMeta read(Path path, AudioFormatKind kind) {
		try {
			return switch (kind) {
				case OGG -> fromVorbisComments(readOggComments(path));
				case FLAC -> fromVorbisComments(readFlacComments(path));
				case MP3 -> readId3(path);
				default -> TrackMeta.EMPTY;
			};
		} catch (Exception e) {
			return TrackMeta.EMPTY;
		}
	}

	// ------------------------------------------------------------------ vorbis comments

	private static Map<String, String> readOggComments(Path path) throws IOException {
		byte[] head = new byte[8192];
		int read;
		try (InputStream in = Files.newInputStream(path)) {
			read = in.readNBytes(head, 0, head.length);
		}
		if (read < 64 || head[0] != 'O' || head[1] != 'g' || head[2] != 'g' || head[3] != 'S') {
			return Map.of();
		}
		int segments = head[26] & 0xFF;
		int offset = 27 + segments;
		// first packet: 0x01 "vorbis" ...
		if (offset + 16 > read || head[offset] != 1) {
			return Map.of();
		}
		offset += 16; // 1 + "vorbis" (6) + version (4) + channels (1) + rate (4)
		return parseVorbisComments(head, offset, read);
	}

	private static Map<String, String> readFlacComments(Path path) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			byte[] magic = new byte[4];
			file.readFully(magic);
			if (magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
				return Map.of();
			}
			while (true) {
				int header = file.read();
				if (header < 0) {
					return Map.of();
				}
				boolean last = (header & 0x80) != 0;
				int type = header & 0x7F;
				int length = (file.read() << 16) | (file.read() << 8) | file.read();
				if (length < 0) {
					return Map.of();
				}
				if (type == 4) {
					byte[] data = new byte[length];
					file.readFully(data);
					return parseVorbisComments(data, 0, data.length);
				}
				file.seek(file.getFilePointer() + length);
				if (last) {
					return Map.of();
				}
			}
		}
	}

	private static Map<String, String> parseVorbisComments(byte[] data, int offset, int limit) {
		Map<String, String> tags = new HashMap<>();
		try {
			int vendorLength = readIntLE(data, offset);
			offset += 4 + vendorLength;
			int count = readIntLE(data, offset);
			offset += 4;
			for (int i = 0; i < count && offset + 4 <= limit; i++) {
				int length = readIntLE(data, offset);
				offset += 4;
				if (length <= 0 || offset + length > limit) {
					break;
				}
				String entry = new String(data, offset, length, StandardCharsets.UTF_8);
				offset += length;
				int eq = entry.indexOf('=');
				if (eq > 0) {
					tags.putIfAbsent(entry.substring(0, eq).toUpperCase(Locale.ROOT), entry.substring(eq + 1));
				}
			}
		} catch (Exception ignored) {
			// partially parsed tags are still useful
		}
		return tags;
	}

	private static TrackMeta fromVorbisComments(Map<String, String> tags) {
		if (tags.isEmpty()) {
			return TrackMeta.EMPTY;
		}
		return new TrackMeta(
				emptyToNull(tags.get("TITLE")),
				emptyToNull(tags.get("ARTIST")),
				emptyToNull(tags.get("ALBUM")),
				parseTrackNo(tags.get("TRACKNUMBER")),
				null);
	}

	// ------------------------------------------------------------------ ID3

	private static TrackMeta readId3(Path path) {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			byte[] header = new byte[10];
			file.readFully(header);
			if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') {
				return TrackMeta.EMPTY;
			}
			int major = header[3] & 0xFF;
			if (major < 3 || major > 4) {
				return TrackMeta.EMPTY;
			}
			int tagSize = syncSafe(header, 6);
			byte[] tag = new byte[Math.min(tagSize, 4 * 1024 * 1024)];
			file.readFully(tag);

			Map<String, String> frames = new HashMap<>();
			int offset = 0;
			while (offset + 10 <= tag.length) {
				String id = new String(tag, offset, 4, StandardCharsets.US_ASCII);
				if (id.charAt(0) == '\0') {
					break;
				}
				int size = major == 4 ? syncSafe(tag, offset + 4) : readIntBE(tag, offset + 4);
				if (size <= 0 || offset + 10 + size > tag.length) {
					break;
				}
				if (id.equals("TIT2")) {
					frames.put("TITLE", decodeText(tag, offset + 10, size));
				} else if (id.equals("TPE1")) {
					frames.put("ARTIST", decodeText(tag, offset + 10, size));
				} else if (id.equals("TALB")) {
					frames.put("ALBUM", decodeText(tag, offset + 10, size));
				} else if (id.equals("TRCK")) {
					frames.put("TRACK", decodeText(tag, offset + 10, size));
				}
				offset += 10 + size;
			}

			return new TrackMeta(
					emptyToNull(frames.get("TITLE")),
					emptyToNull(frames.get("ARTIST")),
					emptyToNull(frames.get("ALBUM")),
					parseTrackNo(frames.get("TRACK")),
					null);
		} catch (Exception e) {
			return TrackMeta.EMPTY;
		}
	}

	private static String decodeText(byte[] data, int offset, int length) {
		if (length <= 0) {
			return null;
		}
		int encoding = data[offset] & 0xFF;
		int start = offset + 1;
		int len = length - 1;
		Charset charset = switch (encoding) {
			case 1 -> StandardCharsets.UTF_16;      // BOM aware
			case 2 -> StandardCharsets.UTF_16BE;
			case 3 -> StandardCharsets.UTF_8;
			default -> StandardCharsets.ISO_8859_1; // 0, and the broken "UTF-8" writers of the 2000s
		};
		String text = new String(data, start, len, charset);
		int nul = text.indexOf('\0');
		if (nul >= 0) {
			text = text.substring(0, nul);
		}
		return text.trim();
	}

	// ------------------------------------------------------------------ helpers

	private static int readIntLE(byte[] data, int offset) {
		if (offset + 4 > data.length) {
			throw new IndexOutOfBoundsException();
		}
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

	private static String emptyToNull(String value) {
		return value == null || value.isBlank() ? null : value;
	}

	private static Integer parseTrackNo(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String digits = value.split("/")[0].trim();
		try {
			int parsed = Integer.parseInt(digits);
			return parsed > 0 ? parsed : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
