package com.tuneswap.local.audio;

import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Format sniffing, duration probing and stream opening for local files.
 * <p>
 * Durations are computed from container metadata only - no decoding, no network (PLAN §5.15.3).
 * When a duration cannot be determined the method returns {@code null} and the UI shows a dash.
 */
public final class LocalAudio {
	private static final int[] MP3_BITRATES_V1_L3 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0};
	private static final int[] MP3_BITRATES_V2_L3 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0};
	private static final int[] MP3_RATES_V1 = {44100, 48000, 32000, 0};
	private static final int[] MP3_RATES_V2 = {22050, 24000, 16000, 0};

	private LocalAudio() {
	}

	public static AudioFormatKind detect(Path path) {
		byte[] head = new byte[12];
		int read;
		try (InputStream in = Files.newInputStream(path)) {
			read = in.readNBytes(head, 0, head.length);
		} catch (IOException e) {
			return AudioFormatKind.UNKNOWN;
		}
		if (read >= 4 && head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') {
			return AudioFormatKind.OGG;
		}
		if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
				&& head[8] == 'W' && head[9] == 'A' && head[10] == 'V' && head[11] == 'E') {
			return AudioFormatKind.WAV;
		}
		if (read >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') {
			return AudioFormatKind.FLAC;
		}
		if (read >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
			return AudioFormatKind.MP3;
		}
		if (read >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0) {
			return AudioFormatKind.MP3;
		}
		if (read >= 8 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
			return AudioFormatKind.M4A;
		}
		return AudioFormatKind.UNKNOWN;
	}

	/** Opens a decodable stream for a local file. Throws when the format is unsupported. */
	public static AudioStream open(Path path) throws IOException {
		BufferedInputStream in = new BufferedInputStream(Files.newInputStream(path), 64 * 1024);
		AudioFormatKind kind = detect(path);
		try {
			return switch (kind) {
				case OGG -> new JOrbisAudioStream(in);
				case WAV -> WavAudioStream.open(in);
				case MP3 -> new Mp3AudioStream(in);
				case FLAC -> throw new IOException("FLAC is not supported, convert to OGG/MP3/WAV");
				case M4A -> throw new IOException("M4A/AAC is not supported, convert to OGG/MP3/WAV");
				case UNKNOWN -> throw new IOException("Unrecognised audio container");
			};
		} catch (IOException e) {
			in.close();
			throw e;
		}
	}

	public static Integer durationSeconds(Path path, AudioFormatKind kind) {
		try {
			return switch (kind) {
				case OGG -> oggDuration(path);
				case WAV -> wavDuration(path);
				case MP3 -> mp3Duration(path);
				default -> null;
			};
		} catch (Exception e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ ogg

	private static Integer oggDuration(Path path) throws IOException {
		int sampleRate = oggSampleRate(path);
		if (sampleRate <= 0) {
			return null;
		}
		long granule = oggLastGranule(path);
		if (granule <= 0) {
			return null;
		}
		long seconds = granule / sampleRate;
		return seconds > 0 ? (int) seconds : null;
	}

	private static int oggSampleRate(Path path) throws IOException {
		byte[] head = new byte[512];
		try (InputStream in = Files.newInputStream(path)) {
			int read = in.readNBytes(head, 0, head.length);
			if (read < 64) {
				return -1;
			}
			int segments = head[26] & 0xFF;
			int packet = 27 + segments;
			if (packet + 16 > read) {
				return -1;
			}
			// 0x01 "vorbis" + version(4) + channels(1) + sample rate(4)
			int rateOffset = packet + 11;
			return readIntLE(head, rateOffset);
		}
	}

	private static long oggLastGranule(Path path) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			long length = file.length();
			int window = (int) Math.min(length, 128 * 1024);
			byte[] tail = new byte[window];
			file.seek(length - window);
			file.readFully(tail);

			for (int i = window - 4; i >= 0; i--) {
				if (tail[i] == 'O' && tail[i + 1] == 'g' && tail[i + 2] == 'g' && tail[i + 3] == 'S') {
					long granule = readLongLE(tail, i + 6);
					if (granule > 0) {
						return granule;
					}
				}
			}
			return -1L;
		}
	}

	// ------------------------------------------------------------------ wav

	private static Integer wavDuration(Path path) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			byte[] header = new byte[12];
			file.readFully(header);
			if (header[0] != 'R' || header[8] != 'W') {
				return null;
			}

			int byteRate = 0;
			long dataSize = 0;
			while (true) {
				byte[] chunk = new byte[8];
				if (file.read(chunk) < 8) {
					break;
				}
				String id = new String(chunk, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
				int size = readIntLE(chunk, 4);
				if (id.equals("fmt ")) {
					byte[] fmt = new byte[Math.min(size, 32)];
					file.readFully(fmt);
					byteRate = readIntLE(fmt, 8);
					if ((size & 1) == 1) {
						file.skipBytes(1);
					}
				} else if (id.equals("data")) {
					dataSize = size & 0xFFFFFFFFL;
					break;
				} else {
					file.seek(file.getFilePointer() + size + (size & 1));
				}
			}

			if (byteRate <= 0 || dataSize <= 0) {
				return null;
			}
			long seconds = dataSize / byteRate;
			return seconds > 0 ? (int) seconds : null;
		}
	}

	// ------------------------------------------------------------------ mp3

	/**
	 * Duration of an MP3.
	 * <p>
	 * The old version searched the first 8 KB for a frame sync, which fails for every file with a
	 * cover picture in its ID3v2 tag - on the test library that was <b>all</b> of them (8/8 MP3s
	 * returned null, so the HUD had no total time and never drew a progress bar). The tag is now
	 * skipped properly, the frame header is validated, and a Xing frame count is preferred before
	 * falling back to an exact frame walk and finally a bitrate estimate.
	 */
	private static Integer mp3Duration(Path path) throws IOException {
		long fileSize = Files.size(path);
		try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
			long audioStart = id3v2Size(file);
			byte[] buf = new byte[16384];
			file.seek(audioStart);
			int read = file.read(buf);
			if (read < 4) {
				return null;
			}

			int sync = findValidFrame(buf, read);
			if (sync < 0) {
				// Some writers put junk between the tag and the first frame; retry on a wider window.
				int wider = (int) Math.min(fileSize, 256 * 1024);
				buf = new byte[wider];
				file.seek(0);
				read = file.read(buf);
				sync = findValidFrame(buf, read);
				if (sync < 0) {
					return null;
				}
				audioStart = sync;
			}

			int header = readIntBE(buf, sync);
			boolean mpeg1 = ((header >> 19) & 0x3) == 3;
			int sampleRateIndex = (header >> 10) & 0x3;
			int sampleRate = (mpeg1 ? MP3_RATES_V1 : MP3_RATES_V2)[sampleRateIndex];
			if (sampleRate <= 0) {
				return null;
			}
			int bitrateIndex = (header >> 12) & 0xF;
			int bitrateKbps = (mpeg1 ? MP3_BITRATES_V1_L3 : MP3_BITRATES_V2_L3)[bitrateIndex];
			int samplesPerFrame = mpeg1 ? 1152 : 576;

			// Xing / Info header (VBR): a frame count is the cheapest exact answer.
			int scanEnd = Math.min(read, sync + 2048);
			for (int i = sync + 4; i < scanEnd - 8; i++) {
				if (!isTagAt(buf, i, "Xing") && !isTagAt(buf, i, "Info")) {
					continue;
				}
				int flags = readIntBE(buf, i + 4);
				int offset = i + 8;
				if ((flags & 0x1) != 0 && offset + 4 <= read) {
					long frames = readIntBE(buf, offset) & 0xFFFFFFFFL;
					long seconds = Math.round(frames * (double) samplesPerFrame / sampleRate);
					if (seconds > 0) {
						return (int) seconds;
					}
				}
				break;
			}

			Integer scanned = mp3DurationByFrames(path, audioStart, sampleRate);
			if (scanned != null) {
				return scanned;
			}

			if (bitrateKbps <= 0) {
				return null;
			}
			long seconds = (fileSize - audioStart) * 8 / (bitrateKbps * 1000L);
			return seconds > 0 ? (int) seconds : null;
		}
	}

	/** Size of the ID3v2 tag at the start of the file (0 when there is none). */
	private static long id3v2Size(RandomAccessFile file) throws IOException {
		file.seek(0);
		byte[] header = new byte[10];
		if (file.read(header) < 10 || header[0] != 'I' || header[1] != 'D' || header[2] != '3') {
			return 0L;
		}
		int size = ((header[6] & 0x7F) << 21) | ((header[7] & 0x7F) << 14)
				| ((header[8] & 0x7F) << 7) | (header[9] & 0x7F);
		boolean footer = (header[5] & 0x10) != 0;
		return 10L + size + (footer ? 10 : 0);
	}

	private static boolean isTagAt(byte[] data, int offset, String tag) {
		return offset + 4 <= data.length
				&& data[offset] == tag.charAt(0)
				&& data[offset + 1] == tag.charAt(1)
				&& data[offset + 2] == tag.charAt(2)
				&& data[offset + 3] == tag.charAt(3);
	}

	/** First offset in {@code data} that holds a plausible MPEG-1/2 Layer III frame header. */
	private static int findValidFrame(byte[] data, int length) {
		for (int i = 0; i + 4 <= length; i++) {
			if ((data[i] & 0xFF) != 0xFF || (data[i + 1] & 0xE0) != 0xE0) {
				continue;
			}
			int header = readIntBE(data, i);
			int version = (header >> 19) & 0x3;
			int layer = (header >> 17) & 0x3;
			int bitrate = (header >> 12) & 0xF;
			int rate = (header >> 10) & 0x3;
			if (version != 1 && layer == 1 && bitrate != 0 && bitrate != 15 && rate != 3) {
				return i;
			}
		}
		return -1;
	}

	/** Walks every frame header - no decoding - and sums the sample counts. */
	private static Integer mp3DurationByFrames(Path path, long audioStart, int fallbackSampleRate) {
		try (InputStream raw = Files.newInputStream(path);
				BufferedInputStream in = new BufferedInputStream(raw, 64 * 1024)) {
			long skipped = 0L;
			while (skipped < audioStart) {
				long step = in.skip(audioStart - skipped);
				if (step <= 0) {
					return null;
				}
				skipped += step;
			}

			byte[] header = new byte[4];
			long samples = 0L;
			int frames = 0;
			while (true) {
				if (in.readNBytes(header, 0, 4) < 4) {
					break;
				}
				int h = readIntBE(header, 0);
				if ((h & 0xFFE00000) != 0xFFE00000) {
					// ID3v1 tag or garbage at the end; keep whatever we counted.
					break;
				}
				boolean mpeg1 = ((h >> 19) & 0x3) == 3;
				int rateIndex = (h >> 10) & 0x3;
				int bitrateIndex = (h >> 12) & 0xF;
				int sampleRate = (mpeg1 ? MP3_RATES_V1 : MP3_RATES_V2)[rateIndex];
				int bitrate = (mpeg1 ? MP3_BITRATES_V1_L3 : MP3_BITRATES_V2_L3)[bitrateIndex];
				if (sampleRate <= 0 || bitrate <= 0) {
					break;
				}
				int padding = (h >> 9) & 0x1;
				long frameLength = (mpeg1 ? 144L : 72L) * bitrate * 1000L / sampleRate + padding;
				if (frameLength <= 4L) {
					break;
				}
				samples += mpeg1 ? 1152 : 576;
				frames++;

				long remaining = frameLength - 4L;
				while (remaining > 0) {
					long step = in.skip(remaining);
					if (step <= 0) {
						remaining = 0;
					} else {
						remaining -= step;
					}
				}
			}

			if (frames < 8) {
				return null;
			}
			int rate = fallbackSampleRate > 0 ? fallbackSampleRate : 44100;
			// round, not floor: a 1 s short duration makes the HUD bar finish early
			long seconds = Math.round(samples / (double) rate);
			return seconds > 0 ? (int) seconds : null;
		} catch (IOException e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ helpers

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

	private static long readLongLE(byte[] data, int offset) {
		long value = 0L;
		for (int i = 0; i < 8; i++) {
			value |= (long) (data[offset + i] & 0xFF) << (8 * i);
		}
		return value;
	}
}
