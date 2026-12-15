package org.eclipse.cmt.conan.core.env;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.extensions.ConanExtensionRegistry;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;

/**
 * Built-in Python &amp; virtual environment (venv) manager for Conan 2.x.
 * Supports detecting system Python installations and venvs, verifying venv support,
 * creating new venvs, installing/upgrading Conan 2.x via pip, and switching active environments.
 */
public class PythonVenvManager {

    private static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    public List<PythonEnvironment> getEnvironments() {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        String json = prefs.get(ConanPreferenceConstants.PREF_ENVIRONMENTS_JSON, "");
        List<PythonEnvironment> result = new ArrayList<>();
        if (!json.isBlank()) {
            try {
                for (Object item : ConanJson.parseArray(json)) {
                    Map<String, Object> map = ConanJson.asObject(item);
                    if (!map.isEmpty()) {
                        result.add(PythonEnvironment.fromMap(map));
                    }
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed to parse saved Python environments", e);
            }
        }
        if (result.isEmpty()) {
            result = discoverEnvironments();
            if (!result.isEmpty()) {
                saveEnvironments(result);
                if (getActiveEnvironmentId().isBlank()) {
                    PythonEnvironment preferred = result.stream()
                            .filter(PythonEnvironment::hasValidConan)
                            .findFirst()
                            .orElse(result.get(0));
                    setActiveEnvironmentId(preferred.getId());
                }
            }
        }
        return result;
    }

    public void saveEnvironments(List<PythonEnvironment> environments) {
        List<Map<String, Object>> serialized = new ArrayList<>();
        for (PythonEnvironment env : environments) {
            serialized.add(env.toMap());
        }
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_ENVIRONMENTS_JSON, ConanJson.stringify(serialized));
        ConanPreferenceStore.flush(prefs);
    }

    public String getActiveEnvironmentId() {
        return ConanPreferenceStore.getGlobalPreferences()
                .get(ConanPreferenceConstants.PREF_ACTIVE_ENVIRONMENT_ID, "");
    }

    public void setActiveEnvironmentId(String id) {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_ACTIVE_ENVIRONMENT_ID, id == null ? "" : id);
        ConanPreferenceStore.flush(prefs);
    }

    public Optional<PythonEnvironment> getActiveEnvironment(IProject project) {
        List<PythonEnvironment> all = getEnvironments();
        String targetId = "";
        if (project != null) {
            ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
            targetId = cfg.environmentId();
        }
        if (targetId == null || targetId.isBlank()) {
            targetId = getActiveEnvironmentId();
        }
        String finalId = targetId;
        Optional<PythonEnvironment> match = all.stream()
                .filter(e -> e.getId().equals(finalId))
                .findFirst();
        if (match.isPresent()) {
            return match;
        }
        return all.stream().filter(PythonEnvironment::hasValidConan).findFirst()
                .or(() -> all.stream().findFirst());
    }

    public List<PythonEnvironment> discoverEnvironments() {
        Map<String, PythonEnvironment> discoveredByPythonPath = new LinkedHashMap<>();

        // 1. Check standard CMT managed venv directory (~/.cmt-conan/venvs)
        Path managedRoot = getDefaultVenvsRoot();
        if (Files.isDirectory(managedRoot)) {
            scanVenvDirectory(managedRoot, discoveredByPythonPath);
        }

        // 2. Check workspace-level venvs (.venv, venv, .conan-venv)
        try {
            Path wsRoot = ResourcesPlugin.getWorkspace().getRoot().getLocation().toFile().toPath();
            for (String name : List.of(".venv", "venv", ".conan-venv")) {
                Path candidate = wsRoot.resolve(name);
                if (Files.isDirectory(candidate)) {
                    inspectVenv(candidate, "Workspace " + name)
                            .ifPresent(env -> discoveredByPythonPath.putIfAbsent(env.getPythonExecutable(), env));
                }
            }
        } catch (Exception ignored) {
            // Workspace may not be active during unit tests
        }

        // 3. Check VIRTUAL_ENV environment variable if active
        String activeVenv = System.getenv("VIRTUAL_ENV");
        if (activeVenv != null && !activeVenv.isBlank()) {
            Path venvPath = Path.of(activeVenv);
            inspectVenv(venvPath, "Active VIRTUAL_ENV (" + venvPath.getFileName() + ")")
                    .ifPresent(env -> discoveredByPythonPath.putIfAbsent(env.getPythonExecutable(), env));
        }

        // 4. Discover system Python executables from PATH
        for (String exeName : IS_WINDOWS ? List.of("python.exe", "python3.exe") : List.of("python3", "python")) {
            findExecutableInPath(exeName).ifPresent(pyPath -> {
                String canonical = pyPath.toAbsolutePath().normalize().toString();
                if (!discoveredByPythonPath.containsKey(canonical)) {
                    PythonEnvironment env = probeEnvironment(
                            "sys-" + exeName.replace('.', '-'),
                            "System Python (" + exeName + ")",
                            pyPath,
                            false,
                            "");
                    discoveredByPythonPath.putIfAbsent(canonical, env);
                }
            });
        }

        // 5. Query registered IPythonEnvironmentProvider extensions
        for (IPythonEnvironmentProvider provider : ConanExtensionRegistry.getEnvironmentProviders()) {
            try {
                for (PythonEnvironment env : provider.discoverEnvironments()) {
                    if (env != null && !env.getPythonExecutable().isBlank()) {
                        discoveredByPythonPath.putIfAbsent(env.getPythonExecutable(), env);
                    }
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Environment provider failed", e);
            }
        }

        return new ArrayList<>(discoveredByPythonPath.values());
    }

    public boolean isVenvModuleAvailable(String pythonExecutable) {
        if (pythonExecutable == null || pythonExecutable.isBlank()) {
            return false;
        }
        String output = runQuickCommand(List.of(pythonExecutable, "-m", "venv", "--help"));
        return output != null && !output.isBlank();
    }

    public PythonEnvironment createVenv(
            String basePythonExecutable,
            Path targetDirectory,
            String displayName,
            boolean installConan,
            IProgressMonitor monitor) throws IOException {
        SubMonitor sub = SubMonitor.convert(monitor, "Creating Python virtual environment", installConan ? 100 : 50);

        if (basePythonExecutable == null || basePythonExecutable.isBlank()) {
            throw new IOException("No base Python executable selected. Please install Python 3.8+ with venv support.");
        }
        if (!isVenvModuleAvailable(basePythonExecutable)) {
            throw new IOException("Python 'venv' module is not available for " + basePythonExecutable
                    + ". On Debian/Ubuntu install python3-venv.");
        }

        Files.createDirectories(targetDirectory.getParent());
        sub.subTask("Running python -m venv " + targetDirectory);
        runStreamingCommand(List.of(basePythonExecutable, "-m", "venv", targetDirectory.toString()), null, sub.split(45));

        Path venvPython = getVenvBinary(targetDirectory, IS_WINDOWS ? "python.exe" : "python");
        if (!Files.isExecutable(venvPython)) {
            throw new IOException("Virtual environment created, but Python binary not found at " + venvPython);
        }

        if (installConan) {
            sub.subTask("Installing Conan 2.x into virtual environment...");
            installOrUpgradeConan(targetDirectory, sub.split(50));
        }

        PythonEnvironment env = probeEnvironment(
                "venv-" + UUID.randomUUID().toString().substring(0, 8),
                displayName != null && !displayName.isBlank() ? displayName : targetDirectory.getFileName().toString(),
                venvPython,
                true,
                targetDirectory.toAbsolutePath().normalize().toString());

        List<PythonEnvironment> existing = new ArrayList<>(getEnvironments());
        existing.removeIf(e -> e.getPythonExecutable().equals(env.getPythonExecutable()));
        existing.add(0, env);
        saveEnvironments(existing);
        setActiveEnvironmentId(env.getId());
        sub.done();
        return env;
    }

    public PythonEnvironment installOrUpgradeConan(Path venvRoot, IProgressMonitor monitor) throws IOException {
        SubMonitor sub = SubMonitor.convert(monitor, "Installing/Upgrading Conan 2.x via pip", 100);
        Path pip = getVenvBinary(venvRoot, IS_WINDOWS ? "pip.exe" : "pip");
        Path python = getVenvBinary(venvRoot, IS_WINDOWS ? "python.exe" : "python");
        List<String> cmd;
        if (Files.isExecutable(pip)) {
            cmd = List.of(pip.toString(), "install", "--upgrade", "conan>=2.0.0");
        } else if (Files.isExecutable(python)) {
            cmd = List.of(python.toString(), "-m", "pip", "install", "--upgrade", "conan>=2.0.0");
        } else {
            throw new IOException("Neither pip nor python found in virtual environment: " + venvRoot);
        }

        Map<String, String> extraEnv = Collections.singletonMap("VIRTUAL_ENV", venvRoot.toString());
        runStreamingCommand(cmd, extraEnv, sub.split(90));

        PythonEnvironment refreshed = probeEnvironment(
                "venv-" + venvRoot.getFileName(),
                venvRoot.getFileName().toString(),
                python,
                true,
                venvRoot.toAbsolutePath().normalize().toString());

        List<PythonEnvironment> all = new ArrayList<>(getEnvironments());
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).getVenvRoot().equals(refreshed.getVenvRoot())) {
                refreshed.setName(all.get(i).getName());
                all.set(i, new PythonEnvironment(
                        all.get(i).getId(),
                        all.get(i).getName(),
                        refreshed.getPythonExecutable(),
                        true,
                        refreshed.getVenvRoot(),
                        refreshed.getPythonVersion(),
                        refreshed.getConanExecutable(),
                        refreshed.getConanVersion()));
                saveEnvironments(all);
                return all.get(i);
            }
        }
        return refreshed;
    }

    public PythonEnvironment probeEnvironment(
            String id,
            String name,
            Path pythonExecutable,
            boolean isVenv,
            String venvRoot) {
        String pyExeStr = pythonExecutable.toAbsolutePath().normalize().toString();
        String pyVer = extractVersion(runQuickCommand(List.of(pyExeStr, "--version")));

        Path conanExe = null;
        if (isVenv && venvRoot != null && !venvRoot.isBlank()) {
            Path candidate = getVenvBinary(Path.of(venvRoot), IS_WINDOWS ? "conan.exe" : "conan");
            if (Files.isExecutable(candidate)) {
                conanExe = candidate;
            }
        } else {
            conanExe = findExecutableInPath(IS_WINDOWS ? "conan.exe" : "conan").orElse(null);
        }

        String conanExeStr = conanExe != null ? conanExe.toAbsolutePath().normalize().toString() : "";
        String conanVer = conanExe != null ? extractVersion(runQuickCommand(List.of(conanExeStr, "--version"))) : "";

        return new PythonEnvironment(id, name, pyExeStr, isVenv, venvRoot, pyVer, conanExeStr, conanVer);
    }

    public Optional<PythonEnvironment> inspectVenv(Path venvRoot, String displayName) {
        Path py = getVenvBinary(venvRoot, IS_WINDOWS ? "python.exe" : "python");
        if (!Files.isExecutable(py)) {
            py = getVenvBinary(venvRoot, IS_WINDOWS ? "python3.exe" : "python3");
        }
        if (!Files.isExecutable(py)) {
            return Optional.empty();
        }
        String id = "venv-" + Integer.toHexString(venvRoot.toAbsolutePath().normalize().toString().hashCode());
        return Optional.of(probeEnvironment(id, displayName, py, true, venvRoot.toAbsolutePath().normalize().toString()));
    }

    public static Path getDefaultVenvsRoot() {
        return Path.of(System.getProperty("user.home"), ".cmt-conan", "venvs");
    }

    public static Path getVenvBinDirectory(Path venvRoot) {
        return venvRoot.resolve(IS_WINDOWS ? "Scripts" : "bin");
    }

    public static Path getVenvBinary(Path venvRoot, String name) {
        return getVenvBinDirectory(venvRoot).resolve(name);
    }

    private void scanVenvDirectory(Path dir, Map<String, PythonEnvironment> map) {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                if (Files.isDirectory(child)) {
                    inspectVenv(child, "Conan venv (" + child.getFileName() + ")")
                            .ifPresent(env -> map.putIfAbsent(env.getPythonExecutable(), env));
                }
            }
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Error scanning venv directory " + dir, e);
        }
    }

    public static Optional<Path> findExecutableInPath(String executableName) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isBlank()) {
            return Optional.empty();
        }
        String sep = IS_WINDOWS ? ";" : ":";
        for (String dir : pathEnv.split(sep)) {
            if (dir.isBlank()) {
                continue;
            }
            Path candidate = Path.of(dir, executableName);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private String runQuickCommand(List<String> command) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!out.isEmpty()) {
                        out.append('\n');
                    }
                    out.append(line);
                }
            }
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return "";
            }
            return process.exitValue() == 0 ? out.toString().trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void runStreamingCommand(List<String> command, Map<String, String> extraEnv, IProgressMonitor monitor)
            throws IOException {
        ConanCorePlugin plugin = ConanCorePlugin.getDefault();
        if (plugin != null) {
            plugin.fireOutput("$ " + String.join(" ", command), false);
        }
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        if (extraEnv != null) {
            pb.environment().putAll(extraEnv);
        }
        Process process = pb.start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (monitor != null && monitor.isCanceled()) {
                    process.destroyForcibly();
                    throw new IOException("Operation canceled by user");
                }
                output.append(line).append('\n');
                if (plugin != null) {
                    plugin.fireOutput(line, false);
                }
            }
        }
        try {
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IOException("Command failed (exit " + exitCode + "): " + output);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Command interrupted", e);
        }
    }

    static String extractVersion(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return "";
        }
        String firstLine = rawOutput.lines().findFirst().orElse("").trim();
        for (String token : firstLine.split("\\s+")) {
            if (!token.isEmpty() && Character.isDigit(token.charAt(0)) && token.contains(".")) {
                return token;
            }
        }
        return firstLine;
    }
}
