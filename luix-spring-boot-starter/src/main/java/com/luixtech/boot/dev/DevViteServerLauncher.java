package com.luixtech.boot.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Automatically starts the Vite frontend dev server once Spring Boot is ready in the {@code dev} profile,
 * providing a single-launch full-stack development workflow with zero production impact.
 */
public class DevViteServerLauncher {

    private static final Logger log = LoggerFactory.getLogger(DevViteServerLauncher.class);
    private static final AtomicReference<Process> MANAGED_PROCESS = new AtomicReference<>();

    private final Path uiDir;
    private final int port;
    private final List<String> command;

    public DevViteServerLauncher(LuixDevViteProperties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.uiDir = resolveUiDir(properties.getDir());
        this.port = properties.getPort();
        this.command = List.copyOf(properties.getCommand());
    }

    private static Path resolveUiDir(String dir) {
        Path direct = Path.of(dir).toAbsolutePath().normalize();
        if (Files.exists(direct.resolve("package.json")) || Path.of(dir).isAbsolute()) {
            return direct;
        }
        Path sibling = Path.of("..").resolve(dir).toAbsolutePath().normalize();
        if (Files.exists(sibling.resolve("package.json"))) {
            return sibling;
        }
        return direct;
    }

    public Path getUiDir() {
        return uiDir;
    }

    public int getPort() {
        return port;
    }

    public List<String> getCommand() {
        return command;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startViteIfNeeded() {
        if (!Files.exists(uiDir.resolve("package.json"))) {
            log.warn("Skipping Vite auto-start: package.json not found under {}", uiDir);
            return;
        }

        if (isPortOpen(port)) {
            log.info("Vite dev server is already running at http://localhost:{}.", port);
            return;
        }

        Process existing = MANAGED_PROCESS.get();
        if (existing != null && existing.isAlive()) {
            return;
        }

        List<String> resolvedCommand = resolveCommandForOs(command);
        ProcessBuilder pb = new ProcessBuilder(resolvedCommand);
        pb.directory(uiDir.toFile());
        pb.redirectErrorStream(true);

        try {
            log.info("Starting Vite dev server in {} (http://localhost:{})...", uiDir, port);
            Process process = pb.start();
            if (!MANAGED_PROCESS.compareAndSet(existing, process)) {
                terminateProcessTree(process);
                return;
            }

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Process p = MANAGED_PROCESS.getAndSet(null);
                if (p != null && p.isAlive()) {
                    log.info("Stopping Vite dev server...");
                    terminateProcessTree(p);
                }
            }, "vite-dev-shutdown"));

            Thread.ofVirtual().name("vite-dev-log").start(() -> streamLogs(process));
        } catch (IOException ex) {
            log.warn("Failed to auto-start Vite dev server: {}", ex.getMessage());
        }
    }

    private void streamLogs(Process process) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isBlank()) {
                    log.info("[vite] {}", line);
                }
            }
        } catch (IOException ignored) {
            // Stream closed on shutdown
        }
    }

    static List<String> resolveCommandForOs(List<String> rawCommand) {
        List<String> resolved = new ArrayList<>(rawCommand);
        if (!resolved.isEmpty() && isWindows()) {
            String exe = resolved.getFirst();
            if ("npm".equals(exe) || "pnpm".equals(exe) || "yarn".equals(exe)) {
                resolved.set(0, exe + ".cmd");
            }
        }
        return resolved;
    }

    private static boolean isPortOpen(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 200);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void terminateProcessTree(Process process) {
        try {
            process.descendants().forEach(child -> child.destroy());
            process.destroy();
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.descendants().forEach(child -> child.destroyForcibly());
                process.destroyForcibly();
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }
}
