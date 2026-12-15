package org.eclipse.cmt.conan.core.remote;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Manages a local Conan registry server (`conan_server`) using the active Python virtual environment
 * so developers can push, test, and consume Conan packages locally before publishing to Nexus.
 */
public class LocalConanRegistryService {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 9300;
    public static final String DEFAULT_USER = "demo";
    public static final String DEFAULT_PASSWORD = "demo";

    private final PythonVenvManager venvManager;
    private volatile Process serverProcess;
    private volatile String activeHost = DEFAULT_HOST;
    private volatile int activePort = DEFAULT_PORT;

    public LocalConanRegistryService(PythonVenvManager venvManager) {
        this.venvManager = venvManager;
    }

    public boolean isRunning() {
        return serverProcess != null && serverProcess.isAlive();
    }

    public String getActiveHost() {
        return activeHost;
    }

    public int getActivePort() {
        return activePort;
    }

    public synchronized void startLocalServer(
            String host,
            int port,
            String username,
            String password,
            IProgressMonitor monitor) throws IOException {
        if (isRunning()) {
            return;
        }
        String bindHost = (host == null || host.isBlank()) ? DEFAULT_HOST : host.trim();
        int bindPort = port > 0 ? port : DEFAULT_PORT;
        String user = (username == null || username.isBlank()) ? DEFAULT_USER : username.trim();
        String pass = (password == null || password.isBlank()) ? DEFAULT_PASSWORD : password;

        Optional<PythonEnvironment> envOpt = venvManager.getActiveEnvironment(null);
        if (envOpt.isEmpty() || !envOpt.get().hasValidPython()) {
            throw new IOException("No active Python environment found. Configure one in Python & Virtual Environments.");
        }
        PythonEnvironment env = envOpt.get();
        Path serverExe = resolveConanServerExecutable(env);
        if (serverExe == null) {
            throw new IOException("conan_server executable was not found in environment '" + env.getName()
                    + "'. Install it inside the venv (e.g., pip install conan-server) or configure an external local registry URL.");
        }

        // Write ~/.conan_server/server.conf if missing
        Path serverHome = Path.of(System.getProperty("user.home"), ".conan_server");
        Files.createDirectories(serverHome.resolve("data"));
        Path confFile = serverHome.resolve("server.conf");
        if (!Files.exists(confFile)) {
            Files.writeString(confFile, generateServerConf(bindHost, bindPort, user, pass, serverHome.resolve("data")),
                    StandardCharsets.UTF_8);
        }

        ProcessBuilder pb = new ProcessBuilder(List.of(serverExe.toAbsolutePath().toString()));
        pb.redirectErrorStream(true);
        pb.environment().put("CONAN_SERVER_HOME", serverHome.toAbsolutePath().toString());
        if (env.isVirtualEnv() && !env.getVenvRoot().isBlank()) {
            pb.environment().put("VIRTUAL_ENV", env.getVenvRoot());
        }
        ConanCorePlugin pluginRef = ConanCorePlugin.getDefault();
        if (pluginRef != null) {
            pluginRef.fireOutput(
                    "[Local Conan Registry] Starting conan_server on http://" + bindHost + ":" + bindPort + " ...", false);
        }
        Process proc = pb.start();
        StringBuilder startupLog = new StringBuilder();

        Thread logPump = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized (startupLog) {
                        if (startupLog.length() < 4096) {
                            if (!startupLog.isEmpty()) {
                                startupLog.append('\n');
                            }
                            startupLog.append(line);
                        }
                    }
                    ConanCorePlugin plugin = ConanCorePlugin.getDefault();
                    if (plugin != null) {
                        plugin.fireOutput("[conan_server] " + line, false);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "conan-local-registry-log");
        logPump.setDaemon(true);
        logPump.start();

        // Verify the server process did not exit immediately (e.g. missing conan_server runtime module)
        try {
            if (proc.waitFor(600, TimeUnit.MILLISECONDS)) {
                logPump.join(500);
                String details;
                synchronized (startupLog) {
                    details = startupLog.toString().trim();
                }
                throw new IOException("Local conan_server exited immediately (code " + proc.exitValue() + ")."
                        + (details.isEmpty() ? "" : "\n" + details)
                        + "\nEnsure a Conan 2.x compatible server (conan_server, Artifactory CE, or Sonatype Nexus 3) is installed.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            proc.destroyForcibly();
            throw new IOException("Interrupted while starting local conan_server.", e);
        }

        this.serverProcess = proc;
        this.activeHost = bindHost;
        this.activePort = bindPort;
    }

    public synchronized void stopLocalServer() {
        if (serverProcess != null) {
            serverProcess.destroy();
            serverProcess = null;
            ConanCorePlugin plugin = ConanCorePlugin.getDefault();
            if (plugin != null) {
                plugin.fireOutput("[Local Conan Registry] Stopped local conan_server.", false);
            }
        }
    }

    public static String generateServerConf(String host, int port, String user, String password, Path storageDir) {
        return """
                [server]
                jwt_secret: cmt-conan-local-registry-secret
                jwt_expire_minutes: 120
                ssl_enabled: False
                port: %d
                public_port: %d
                host_name: %s
                authorize_timeout: 1800
                disk_storage_path: %s
                disk_authorize_timeout: 1800
                updown_secret: cmt-conan-updown-secret

                [write_permissions]
                */*@*/*: %s

                [read_permissions]
                */*@*/*: *

                [users]
                %s: %s
                """.formatted(port, port, host, storageDir.toAbsolutePath(), user, user, password);
    }

    private Path resolveConanServerExecutable(PythonEnvironment env) {
        boolean win = System.getProperty("os.name", "").toLowerCase().contains("win");
        String exeName = win ? "conan_server.exe" : "conan_server";
        if (env.isVirtualEnv() && !env.getVenvRoot().isBlank()) {
            Path candidate = PythonVenvManager.getVenvBinary(Path.of(env.getVenvRoot()), exeName);
            if (Files.isExecutable(candidate)) {
                return candidate;
            }
        }
        return PythonVenvManager.findExecutableInPath(exeName).orElse(null);
    }
}
