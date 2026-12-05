package com.tuneswap.system;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tuneswap.TuneSwap;
import com.tuneswap.config.TuneSwapConfig;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Long lived sidecar process speaking newline delimited JSON (PLAN §5.14.2).
 * <p>
 * The sidecar is deliberately a plain script (PowerShell or Python) instead of a native library:
 * it can be audited, disabled with one config flag and replaced by the user via the
 * {@code external} backend.
 */
public final class SmtcBridge {
	private static final int MAX_RESTARTS = 3;

	private final Consumer<JsonObject> messageHandler;
	private final Consumer<String> errorHandler;

	private Process process;
	private BufferedWriter stdin;
	private Thread readerThread;
	private Thread pollThread;
	private volatile boolean running;
	private volatile boolean stopping;
	private int restarts;

	public SmtcBridge(Consumer<JsonObject> messageHandler, Consumer<String> errorHandler) {
		this.messageHandler = messageHandler;
		this.errorHandler = errorHandler;
	}

	public boolean isRunning() {
		return running;
	}

	public synchronized boolean start() {
		if (running) {
			return true;
		}
		stopping = false;

		List<String> command = buildCommand();
		if (command.isEmpty()) {
			errorHandler.accept("No usable sidecar backend configured");
			return false;
		}

		try {
			ProcessBuilder builder = new ProcessBuilder(command);
			builder.redirectErrorStream(false);
			builder.redirectError(ProcessBuilder.Redirect.DISCARD);
			process = builder.start();
			stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
			running = true;

			readerThread = new Thread(this::readLoop, "TuneSwap-SMTC-Reader");
			readerThread.setDaemon(true);
			readerThread.start();

			pollThread = new Thread(this::pollLoop, "TuneSwap-SMTC-Poller");
			pollThread.setDaemon(true);
			pollThread.start();

			TuneSwap.LOG.info("SMTC sidecar started: {}", String.join(" ", command));
			return true;
		} catch (IOException e) {
			errorHandler.accept("Cannot start sidecar: " + e.getMessage());
			TuneSwap.LOG.warn("Cannot start SMTC sidecar", e);
			cleanup();
			return false;
		}
	}

	public synchronized void stop() {
		stopping = true;
		running = false;
		try {
			if (stdin != null) {
				stdin.write("quit\n");
				stdin.flush();
			}
		} catch (IOException ignored) {
			// process is already gone
		}
		cleanup();
	}

	private void cleanup() {
		if (process != null) {
			process.destroy();
			process = null;
		}
		stdin = null;
	}

	private List<String> buildCommand() {
		TuneSwapConfig.System config = com.tuneswap.TuneSwapClient.CONFIG.system;
		String backend = config.backend == null ? "auto" : config.backend.toLowerCase();
		List<String> command = new ArrayList<>();

		if (backend.equals("external")) {
			if (config.external_command == null || config.external_command.isBlank()) {
				return List.of();
			}
			for (String part : config.external_command.trim().split("\\s+")) {
				command.add(part);
			}
			return command;
		}

		if (backend.equals("python") || backend.equals("py")) {
			Path script = extractScript("smtc-bridge.py");
			if (script == null) {
				return List.of();
			}
			command.add(isWindows() ? "python" : "python3");
			command.add(script.toAbsolutePath().toString());
			return command;
		}

		if (!isWindows()) {
			return List.of();
		}
		Path script = extractScript("smtc-bridge.ps1");
		if (script == null) {
			return List.of();
		}
		command.add("powershell");
		command.add("-NoProfile");
		command.add("-NonInteractive");
		command.add("-ExecutionPolicy");
		command.add("Bypass");
		command.add("-File");
		command.add(script.toAbsolutePath().toString());
		return command;
	}

	private void readLoop() {
		Process current = process;
		if (current == null) {
			return;
		}
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(current.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.isBlank()) {
					continue;
				}
				try {
					messageHandler.accept(JsonParser.parseString(line).getAsJsonObject());
				} catch (Exception e) {
					TuneSwap.LOG.debug("Ignoring malformed sidecar line: {}", line);
				}
			}
		} catch (IOException e) {
			if (!stopping) {
				errorHandler.accept("Sidecar stream closed: " + e.getMessage());
			}
		}

		running = false;
		if (!stopping) {
			maybeRestart();
		}
	}

	private void pollLoop() {
		int pollMs = Math.max(250, com.tuneswap.TuneSwapClient.CONFIG.system.poll_ms);
		while (running) {
			try {
				BufferedWriter writer = stdin;
				if (writer == null) {
					break;
				}
				writer.write("poll\n");
				writer.flush();
				Thread.sleep(pollMs);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			} catch (IOException e) {
				break;
			}
		}
	}

	private void maybeRestart() {
		if (restarts >= MAX_RESTARTS) {
			errorHandler.accept("Sidecar stopped after " + restarts + " restarts");
			return;
		}
		restarts++;
		int delayMs = 1000 << (restarts - 1);
		TuneSwap.LOG.warn("Restarting SMTC sidecar in {} ms (attempt {}/{})", delayMs, restarts, MAX_RESTARTS);
		Thread thread = new Thread(() -> {
			try {
				Thread.sleep(delayMs);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
			start();
		}, "TuneSwap-SMTC-Restart");
		thread.setDaemon(true);
		thread.start();
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	/**
	 * Copies a bundled script next to the config so the user can inspect / replace it.
	 * <p>
	 * Scripts that carry a {@code tuneswap-sidecar-version: N} header are refreshed when the bundled
	 * version is newer: the 26.3 artwork fix lives in the sidecar, and an old copy sitting in
	 * {@code config/tuneswap/bin} would otherwise keep it disabled forever. Scripts without the
	 * header are only written when missing, so a hand written {@code external} backend is safe.
	 */
	private static Path extractScript(String name) {
		Path target = com.tuneswap.config.TuneSwapConfig.configDir().resolve("bin").resolve(name);
		try (InputStream in = SmtcBridge.class.getResourceAsStream("/assets/tuneswap/scripts/" + name)) {
			if (in == null) {
				TuneSwap.LOG.warn("Bundled sidecar script {} is missing", name);
				return null;
			}
			byte[] bundled = in.readAllBytes();
			if (Files.isRegularFile(target) && !isOutdated(target, bundled)) {
				return target;
			}
			Files.createDirectories(target.getParent());
			Files.write(target, bundled);
			TuneSwap.LOG.info("Sidecar script {} extracted to {}", name, target);
			return target;
		} catch (IOException e) {
			TuneSwap.LOG.warn("Cannot extract sidecar script {}", name, e);
			return null;
		}
	}

	private static boolean isOutdated(Path file, byte[] bundled) {
		int bundledVersion = sidecarVersion(bundled);
		if (bundledVersion <= 0) {
			return false; // no version marker: never clobber an existing script
		}
		try {
			return sidecarVersion(Files.readAllBytes(file)) != bundledVersion;
		} catch (IOException e) {
			return true;
		}
	}

	/** Reads the {@code tuneswap-sidecar-version: N} header, or 0 when the script has none. */
	private static int sidecarVersion(byte[] content) {
		String text = new String(content, 0, Math.min(content.length, 4096), StandardCharsets.UTF_8);
		int marker = text.indexOf("tuneswap-sidecar-version:");
		if (marker < 0) {
			return 0;
		}
		int index = marker + "tuneswap-sidecar-version:".length();
		while (index < text.length() && (text.charAt(index) == ' ' || text.charAt(index) == '\t')) {
			index++;
		}
		int start = index;
		while (index < text.length() && Character.isDigit(text.charAt(index))) {
			index++;
		}
		try {
			return Integer.parseInt(text.substring(start, index));
		} catch (NumberFormatException e) {
			return 0;
		}
	}
}
