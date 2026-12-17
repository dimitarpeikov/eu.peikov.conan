package org.eclipse.cmt.conan.core.target;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.IConanOutputListener;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;

/**
 * Manages local and remote SSH build targets, executes commands locally or via OpenSSH,
 * syncs project trees with rsync/scp, probes CMake/Ninja/GCC/Clang/Python/Conan availability,
 * and provisions remote Python venvs with Conan 2.x over SSH.
 */
public class BuildTargetManager {

    private final IConanOutputListener outputListener;

    public BuildTargetManager(IConanOutputListener outputListener) {
        this.outputListener = outputListener;
    }

    public List<BuildTarget> getTargets() {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        String json = prefs.get(ConanPreferenceConstants.PREF_BUILD_TARGETS_JSON, "");
        List<BuildTarget> targets = parseTargetsJson(json);
        boolean hasLocal = targets.stream().anyMatch(t -> BuildTarget.LOCAL_ID.equals(t.getId()));
        if (!hasLocal) {
            targets.add(0, BuildTarget.localDefault());
        }
        return targets;
    }

    public void saveTargets(List<BuildTarget> targets) {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_BUILD_TARGETS_JSON, serializeTargets(targets));
        ConanPreferenceStore.flush(prefs);
    }

    public String getActiveTargetId() {
        return ConanPreferenceStore.getGlobalPreferences()
                .get(ConanPreferenceConstants.PREF_ACTIVE_BUILD_TARGET_ID, BuildTarget.LOCAL_ID);
    }

    public void setActiveTargetId(String id) {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_ACTIVE_BUILD_TARGET_ID,
                (id == null || id.isBlank()) ? BuildTarget.LOCAL_ID : id);
        ConanPreferenceStore.flush(prefs);
    }

    public BuildTarget getEffectiveTarget(IProject project) {
        String targetId = getActiveTargetId();
        if (project != null) {
            ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
            if (cfg.buildTargetId() != null && !cfg.buildTargetId().isBlank()) {
                targetId = cfg.buildTargetId();
            }
        }
        String finalId = targetId;
        return getTargets().stream()
                .filter(t -> t.getId().equals(finalId))
                .findFirst()
                .orElseGet(BuildTarget::localDefault);
    }

    /**
     * Executes a command either locally or on a remote SSH build target.
     */
    public ConanCommandResult executeCommand(
            BuildTarget target,
            String workingDirectory,
            List<String> command,
            Map<String, String> environment,
            IProgressMonitor monitor) throws IOException {
        if (target != null && target.isRemoteSsh()) {
            return executeOverSsh(target, workingDirectory, command, environment, monitor);
        }
        return executeLocally(workingDirectory, command, environment, monitor);
    }

    public ConanCommandResult executeLocally(
            String workingDirectory,
            List<String> command,
            Map<String, String> environment,
            IProgressMonitor monitor) throws IOException {
        return executeLocally(workingDirectory, command, environment, true, monitor);
    }

    public ConanCommandResult executeLocally(
            String workingDirectory,
            List<String> command,
            Map<String, String> environment,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDirectory != null && !workingDirectory.isBlank()) {
            pb.directory(Path.of(workingDirectory).toFile());
        }
        if (environment != null && !environment.isEmpty()) {
            pb.environment().putAll(environment);
        }
        return runProcess(pb, command, streamStdout, monitor);
    }

    public ConanCommandResult executeOverSsh(
            BuildTarget target,
            String remoteWorkingDir,
            List<String> remoteCommand,
            Map<String, String> environment,
            IProgressMonitor monitor) throws IOException {
        return executeOverSsh(target, remoteWorkingDir, remoteCommand, environment, true, monitor);
    }

    public ConanCommandResult executeOverSsh(
            BuildTarget target,
            String remoteWorkingDir,
            List<String> remoteCommand,
            Map<String, String> environment,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        List<String> sshCmd = buildSshCommand(target, remoteWorkingDir, remoteCommand, environment);
        ProcessBuilder pb = new ProcessBuilder(sshCmd);
        return runProcess(pb, sshCmd, streamStdout, monitor);
    }

    /**
     * Builds a safe OpenSSH invocation activating the remote Python venv (if configured),
     * exporting environment variables, cd'ing to the remote working directory, and running the command.
     */
    public static List<String> buildSshCommand(
            BuildTarget target,
            String remoteWorkingDir,
            List<String> remoteCommand,
            Map<String, String> environment) {
        List<String> ssh = new ArrayList<>();
        ssh.add("ssh");
        ssh.add("-o");
        ssh.add("BatchMode=yes");
        ssh.add("-o");
        ssh.add("ConnectTimeout=10");
        if (target.getSshPort() > 0 && target.getSshPort() != 22) {
            ssh.add("-p");
            ssh.add(String.valueOf(target.getSshPort()));
        }
        if (!target.getIdentityFile().isBlank()) {
            ssh.add("-i");
            ssh.add(target.getIdentityFile().trim());
        }
        if (!target.getExtraSshOptions().isBlank()) {
            for (String token : target.getExtraSshOptions().trim().split("\\s+")) {
                if (!token.isBlank()) {
                    ssh.add(token);
                }
            }
        }
        ssh.add(target.getSshDestination());

        StringBuilder script = new StringBuilder("set -e; ");
        if (!target.getRemoteVenvPath().isBlank()) {
            String venv = expandHomeSafe(target.getRemoteVenvPath().trim());
            script.append("if [ -f ").append(venv).append("/bin/activate ]; then . ")
                    .append(venv).append("/bin/activate; fi; ");
        }
        if (environment != null) {
            for (Map.Entry<String, String> e : environment.entrySet()) {
                script.append("export ").append(e.getKey()).append('=')
                        .append(shellQuote(e.getValue())).append("; ");
            }
        }
        if (remoteWorkingDir != null && !remoteWorkingDir.isBlank()) {
            String dirExpr = expandHomeSafe(remoteWorkingDir.trim());
            script.append("mkdir -p ").append(dirExpr).append(" && cd ").append(dirExpr).append(" && ");
        }
        for (int i = 0; i < remoteCommand.size(); i++) {
            if (i > 0) {
                script.append(' ');
            }
            script.append(shellQuote(remoteCommand.get(i)));
        }
        ssh.add(script.toString());
        return ssh;
    }

    /**
     * Syncs a local project directory to the remote SSH build host using rsync (or scp).
     */
    public void syncProjectToRemote(
            BuildTarget target,
            Path localProjectDir,
            String remoteProjectDir,
            IProgressMonitor monitor) throws IOException {
        if (target == null || !target.isRemoteSsh() || target.getSyncStrategy() == BuildTarget.SyncStrategy.SHARED_MOUNT) {
            return;
        }
        // Ensure remote directory exists
        executeOverSsh(target, null, List.of("bash", "-lc", "mkdir -p " + expandHomeSafe(remoteProjectDir)), Map.of(), monitor);

        if (target.getSyncStrategy() == BuildTarget.SyncStrategy.RSYNC) {
            List<String> cmd = buildRsyncCommand(target, localProjectDir, remoteProjectDir);
            ConanCommandResult res = runProcess(new ProcessBuilder(cmd), cmd, monitor);
            if (!res.isSuccess()) {
                throw new IOException("rsync to " + target.getSshDestination() + " failed: " + res.combinedOutput());
            }
        } else {
            List<String> cmd = new ArrayList<>();
            cmd.add("scp");
            cmd.add("-r");
            if (target.getSshPort() > 0 && target.getSshPort() != 22) {
                cmd.add("-P");
                cmd.add(String.valueOf(target.getSshPort()));
            }
            if (!target.getIdentityFile().isBlank()) {
                cmd.add("-i");
                cmd.add(target.getIdentityFile().trim());
            }
            cmd.add(localProjectDir.toAbsolutePath() + "/.");
            cmd.add(target.getSshDestination() + ":" + remoteProjectDir);
            ConanCommandResult res = runProcess(new ProcessBuilder(cmd), cmd, monitor);
            if (!res.isSuccess()) {
                throw new IOException("scp to " + target.getSshDestination() + " failed: " + res.combinedOutput());
            }
        }
    }

    public static List<String> buildRsyncCommand(BuildTarget target, Path localProjectDir, String remoteProjectDir) {
        StringBuilder sshTransport = new StringBuilder("ssh -o BatchMode=yes -o ConnectTimeout=10");
        if (target.getSshPort() > 0 && target.getSshPort() != 22) {
            sshTransport.append(" -p ").append(target.getSshPort());
        }
        if (!target.getIdentityFile().isBlank()) {
            sshTransport.append(" -i ").append(shellQuote(target.getIdentityFile().trim()));
        }
        List<String> cmd = new ArrayList<>();
        cmd.add("rsync");
        cmd.add("-az");
        cmd.add("--delete");
        cmd.add("--exclude=.git/");
        cmd.add("--exclude=build/");
        cmd.add("--exclude=.venv/");
        cmd.add("-e");
        cmd.add(sshTransport.toString());
        String src = localProjectDir.toAbsolutePath().toString();
        if (!src.endsWith("/")) {
            src += "/";
        }
        cmd.add(src);
        cmd.add(target.getSshDestination() + ":" + remoteProjectDir + "/");
        return cmd;
    }

    /**
     * Downloads a remote file (such as a compiled debug binary for GDB symbols) from an SSH target.
     */
    public void downloadFileFromRemote(
            BuildTarget target,
            String remoteFilePath,
            Path localDestination,
            IProgressMonitor monitor) throws IOException {
        if (target == null || !target.isRemoteSsh()) {
            return;
        }
        if (localDestination.getParent() != null) {
            java.nio.file.Files.createDirectories(localDestination.getParent());
        }
        List<String> cmd = buildScpDownloadCommand(target, remoteFilePath, localDestination);
        ConanCommandResult res = runProcess(new ProcessBuilder(cmd), cmd, monitor);
        if (!res.isSuccess()) {
            throw new IOException("Failed to fetch remote binary '" + remoteFilePath + "': " + res.combinedOutput());
        }
    }

    public static List<String> buildScpDownloadCommand(
            BuildTarget target,
            String remoteFilePath,
            Path localDestination) {
        List<String> cmd = new ArrayList<>();
        cmd.add("scp");
        cmd.add("-o");
        cmd.add("BatchMode=yes");
        cmd.add("-o");
        cmd.add("ConnectTimeout=10");
        if (target.getSshPort() > 0 && target.getSshPort() != 22) {
            cmd.add("-P");
            cmd.add(String.valueOf(target.getSshPort()));
        }
        if (!target.getIdentityFile().isBlank()) {
            cmd.add("-i");
            cmd.add(target.getIdentityFile().trim());
        }
        cmd.add(target.getSshDestination() + ":" + remoteFilePath);
        cmd.add(localDestination.toAbsolutePath().toString());
        return cmd;
    }

    /**
     * Probes OS, Python, venv, Conan, CMake, Ninja, GCC, and Clang on a local or remote SSH machine.
     */
    public ToolchainProbeResult probeToolchain(BuildTarget target, IProgressMonitor monitor) {
        String probeScript = """
                echo "OS=$(uname -srm 2>/dev/null || echo unknown)"
                echo "PY=$(python3 --version 2>&1 | head -n1 || true)"
                if python3 -m venv --help >/dev/null 2>&1; then echo "VENV=yes"; else echo "VENV=no"; fi
                echo "CONAN=$(conan --version 2>&1 | head -n1 || true)"
                echo "CMAKE=$(cmake --version 2>&1 | head -n1 || true)"
                echo "NINJA=$(ninja --version 2>&1 | head -n1 || true)"
                echo "GCC=$(gcc --version 2>&1 | head -n1 || true)"
                echo "CLANG=$(clang --version 2>&1 | head -n1 || true)"
                echo "GDB=$(gdb --version 2>&1 | head -n1 || true)"
                echo "GDBSERVER=$(gdbserver --version 2>&1 | head -n1 || true)"
                """;
        try {
            ConanCommandResult res = executeCommand(
                    target,
                    null,
                    List.of("bash", "-lc", probeScript),
                    Map.of(),
                    monitor);
            if (!res.isSuccess() && res.stdout().isBlank()) {
                return new ToolchainProbeResult(false, "", "", false, "", "", "", "", "", "", "", res.combinedOutput());
            }
            Map<String, String> kv = new LinkedHashMap<>();
            for (String line : res.stdout().split("\\R")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    kv.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
            return new ToolchainProbeResult(
                    true,
                    kv.getOrDefault("OS", ""),
                    cleanToolOutput(kv.getOrDefault("PY", "")),
                    "yes".equalsIgnoreCase(kv.getOrDefault("VENV", "no")),
                    cleanToolOutput(kv.getOrDefault("CONAN", "")),
                    cleanToolOutput(kv.getOrDefault("CMAKE", "")),
                    cleanToolOutput(kv.getOrDefault("NINJA", "")),
                    cleanToolOutput(kv.getOrDefault("GCC", "")),
                    cleanToolOutput(kv.getOrDefault("CLANG", "")),
                    cleanToolOutput(kv.getOrDefault("GDB", "")),
                    cleanToolOutput(kv.getOrDefault("GDBSERVER", "")),
                    "");
        } catch (Exception e) {
            return new ToolchainProbeResult(false, "", "", false, "", "", "", "", "", "", "", e.getMessage());
        }
    }

    /**
     * Creates a Python virtual environment and installs Conan 2.x on a remote SSH host.
     */
    public ConanCommandResult provisionRemoteVenvAndConan(BuildTarget target, IProgressMonitor monitor) throws IOException {
        if (target == null || !target.isRemoteSsh()) {
            throw new IOException("Target must be an SSH remote machine.");
        }
        String venv = expandHomeSafe(target.getRemoteVenvPath().isBlank()
                ? "~/.cmt-conan/venvs/conan2"
                : target.getRemoteVenvPath().trim());
        String script = "python3 -m venv " + venv
                + " && " + venv + "/bin/pip install --upgrade pip 'conan>=2.0.0'"
                + " && " + venv + "/bin/conan profile detect --force";
        return executeOverSsh(target, null, List.of("bash", "-lc", script), Map.of(), monitor);
    }

    private ConanCommandResult runProcess(
            ProcessBuilder pb,
            List<String> command,
            IProgressMonitor monitor) throws IOException {
        return runProcess(pb, command, true, monitor);
    }

    private ConanCommandResult runProcess(
            ProcessBuilder pb,
            List<String> command,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        emit("$ " + redactSensitiveCommand(String.join(" ", command)), false);
        Instant start = Instant.now();
        Process process = pb.start();
        StringBuilder stdout = new StringBuilder();
        StringBuilder stderr = new StringBuilder();

        Thread outReader = new Thread(() -> readStream(process.getInputStream(), stdout, false, streamStdout, monitor, process),
                "target-stdout");
        Thread errReader = new Thread(() -> readStream(process.getErrorStream(), stderr, true, true, monitor, process),
                "target-stderr");
        outReader.start();
        errReader.start();

        int exitCode;
        try {
            exitCode = process.waitFor();
            outReader.join(5000);
            errReader.join(5000);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Process interrupted", e);
        }
        return new ConanCommandResult(exitCode, stdout.toString(), stderr.toString(), command,
                Duration.between(start, Instant.now()));
    }

    private void readStream(
            InputStream in,
            StringBuilder buf,
            boolean error,
            boolean streamToListener,
            IProgressMonitor monitor,
            Process proc) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (monitor != null && monitor.isCanceled()) {
                    proc.destroyForcibly();
                    break;
                }
                if (!buf.isEmpty()) {
                    buf.append('\n');
                }
                buf.append(line);
                if (streamToListener) {
                    emit(line, error);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private void emit(String line, boolean error) {
        if (outputListener != null) {
            outputListener.onOutput(line, error);
        }
    }

    private static String cleanToolOutput(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("not found") || raw.contains("No such file")) {
            return "";
        }
        return raw.trim();
    }

    public static String shellQuote(String value) {
        if (value == null) {
            return "''";
        }
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    /**
     * Redacts sensitive environment variable values (such as CONAN_PASSWORD_*) before logging commands.
     */
    public static String redactSensitiveCommand(String commandText) {
        if (commandText == null || commandText.isEmpty()) {
            return "";
        }
        return commandText
                .replaceAll("(export\\s+[A-Z0-9_]*(?:PASSWORD|TOKEN|SECRET)[A-Z0-9_]*=)'(?:[^']|'\"'\"')*'", "$1'***'")
                .replaceAll("(--password|-p)(\\s+|=)([^\\s]+)", "$1$2***");
    }

    private static String expandHomeSafe(String path) {
        if (path.startsWith("~/")) {
            return "$HOME/" + shellQuote(path.substring(2));
        }
        if ("~".equals(path)) {
            return "$HOME";
        }
        return shellQuote(path);
    }

    public static List<BuildTarget> parseTargetsJson(String json) {
        List<BuildTarget> result = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        try {
            for (Object item : ConanJson.parseArray(json)) {
                Map<String, Object> map = ConanJson.asObject(item);
                if (!map.isEmpty()) {
                    result.add(BuildTarget.fromMap(map));
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed to parse build targets JSON", e);
        }
        return result;
    }

    public static String serializeTargets(List<BuildTarget> targets) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (BuildTarget t : targets) {
            list.add(t.toMap());
        }
        return ConanJson.stringify(list);
    }
}
