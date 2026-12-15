package org.eclipse.cmt.conan.launch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.cmt.conan.launch.gdb.RemoteGdbCommandBuilder;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtensionRegistry;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.SubMonitor;
import org.eclipse.debug.core.DebugPlugin;
import org.eclipse.debug.core.ILaunch;
import org.eclipse.debug.core.ILaunchConfiguration;
import org.eclipse.debug.core.ILaunchConfigurationType;
import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;
import org.eclipse.debug.core.ILaunchManager;
import org.eclipse.debug.core.model.IProcess;
import org.eclipse.debug.core.model.LaunchConfigurationDelegate;

/**
 * Eclipse LaunchConfigurationDelegate supporting:
 * - Local Run &amp; Local GDB Debug
 * - Remote SSH Run (streaming stdout/stderr to Eclipse Console)
 * - Remote SSH GDB Debugging via gdbserver + SSH local port forwarding (-L) + CDT DSF-GDB
 */
public class ConanLaunchDelegate extends LaunchConfigurationDelegate {

    @Override
    public void launch(ILaunchConfiguration configuration, String mode, ILaunch launch, IProgressMonitor monitor)
            throws CoreException {
        SubMonitor sub = SubMonitor.convert(monitor, "Launching Conan C++ Application", 100);

        String projectName = configuration.getAttribute(ConanLaunchConstants.ATTR_PROJECT_NAME, "");
        IProject project = projectName.isBlank() ? null : ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
        if (project == null || !project.exists() || !project.isOpen()) {
            abort("Select an open Conan C++ project in the launch configuration.", null);
        }

        String executablePath = configuration.getAttribute(ConanLaunchConstants.ATTR_EXECUTABLE_PATH, "");
        if (executablePath.isBlank()) {
            executablePath = "build/" + project.getName();
        }
        String programArgs = configuration.getAttribute(ConanLaunchConstants.ATTR_PROGRAM_ARGUMENTS, "");
        String workingDirOverride = configuration.getAttribute(ConanLaunchConstants.ATTR_WORKING_DIRECTORY, "");
        boolean buildBeforeLaunch = configuration.getAttribute(ConanLaunchConstants.ATTR_BUILD_BEFORE_LAUNCH, true);

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanProjectConfig projectCfg = ConanPreferenceStore.loadProjectConfig(project);
        BuildTargetManager targetManager = core.getBuildTargetManager();
        BuildTarget target = resolveLaunchTarget(configuration, project, targetManager);

        if (buildBeforeLaunch) {
            sub.subTask("Building Conan C++ project (" + target.getName() + ")...");
            IFile recipe = ConanWorkspaceManager.findRecipeFile(project);
            if (recipe != null) {
                boolean installOk = ConanIncrementalBuilder.runConanInstall(project, recipe, projectCfg, sub.split(25));
                if (!installOk) {
                    abort("Conan install failed. Fix errors before launching.", null);
                }
            }
            if (project.getFile("CMakeLists.txt").exists()) {
                boolean buildOk = ConanIncrementalBuilder.runCmakeNinjaBuild(project, projectCfg, sub.split(30));
                if (!buildOk) {
                    abort("CMake/Ninja build failed. Fix compiler errors before launching.", null);
                }
            }
        }

        Map<String, String> launchEnv = configuration.getAttribute(
                ILaunchManager.ATTR_ENVIRONMENT_VARIABLES, Collections.emptyMap());

        boolean isDebug = ILaunchManager.DEBUG_MODE.equals(mode);
        if (target.isRemoteSsh()) {
            if (isDebug) {
                launchRemoteGdb(configuration, project, projectCfg, target, targetManager,
                        executablePath, programArgs, workingDirOverride, launchEnv, launch, sub.split(45));
            } else {
                launchRemoteRun(project, projectCfg, target, executablePath, programArgs,
                        workingDirOverride, launchEnv, launch, sub.split(45));
            }
        } else {
            if (isDebug) {
                launchLocalDebug(configuration, project, executablePath, programArgs,
                        workingDirOverride, launchEnv, launch, sub.split(45));
            } else {
                launchLocalRun(project, executablePath, programArgs, workingDirOverride, launchEnv, launch);
            }
        }
    }

    private void launchLocalRun(
            IProject project,
            String executablePath,
            String programArgs,
            String workingDirOverride,
            Map<String, String> env,
            ILaunch launch) throws CoreException {
        Path projectDir = project.getLocation().toFile().toPath();
        Path exePath = Path.of(executablePath).isAbsolute()
                ? Path.of(executablePath)
                : projectDir.resolve(executablePath);
        Path workDir = workingDirOverride.isBlank()
                ? projectDir
                : (Path.of(workingDirOverride).isAbsolute() ? Path.of(workingDirOverride) : projectDir.resolve(workingDirOverride));

        List<String> cmd = new ArrayList<>();
        cmd.add(exePath.toAbsolutePath().toString());
        if (!programArgs.isBlank()) {
            Collections.addAll(cmd, programArgs.trim().split("\\s+"));
        }

        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(workDir.toFile());
            if (!env.isEmpty()) {
                pb.environment().putAll(env);
            }
            Process process = pb.start();
            DebugPlugin.newProcess(launch, process, project.getName() + " (Local)");
        } catch (IOException e) {
            abort("Failed to launch local executable '" + exePath + "': " + e.getMessage(), e);
        }
    }

    private void launchLocalDebug(
            ILaunchConfiguration configuration,
            IProject project,
            String executablePath,
            String programArgs,
            String workingDirOverride,
            Map<String, String> env,
            ILaunch launch,
            IProgressMonitor monitor) throws CoreException {
        String gdbExe = configuration.getAttribute(ConanLaunchConstants.ATTR_GDB_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDB);
        boolean stopAtMain = configuration.getAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, true);

        ILaunchManager lm = DebugPlugin.getDefault().getLaunchManager();
        ILaunchConfigurationType cdtLocalType = lm.getLaunchConfigurationType(ConanLaunchConstants.CDT_LOCAL_LAUNCH_TYPE);
        if (cdtLocalType != null) {
            ILaunchConfigurationWorkingCopy wc = cdtLocalType.newInstance(null, project.getName() + " [Conan Local GDB]");
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PROJECT_NAME, project.getName());
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PROGRAM_NAME, executablePath);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PROGRAM_ARGS, programArgs);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_DEBUG_NAME, gdbExe);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_STOP_AT_MAIN, stopAtMain);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_STOP_AT_MAIN_SYMBOL, "main");
            if (!env.isEmpty()) {
                wc.setAttribute(ILaunchManager.ATTR_ENVIRONMENT_VARIABLES, env);
            }
            wc.launch(ILaunchManager.DEBUG_MODE, monitor);
            return;
        }

        // Fallback interactive GDB process in Eclipse Console
        Path projectDir = project.getLocation().toFile().toPath();
        Path exePath = Path.of(executablePath).isAbsolute() ? Path.of(executablePath) : projectDir.resolve(executablePath);
        List<String> cmd = new ArrayList<>(List.of(gdbExe, exePath.toAbsolutePath().toString()));
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(projectDir.toFile());
            DebugPlugin.newProcess(launch, pb.start(), "GDB (" + project.getName() + ")");
        } catch (IOException e) {
            abort("Failed to start local GDB: " + e.getMessage(), e);
        }
    }

    private void launchRemoteRun(
            IProject project,
            ConanProjectConfig projectCfg,
            BuildTarget target,
            String executablePath,
            String programArgs,
            String workingDirOverride,
            Map<String, String> env,
            ILaunch launch,
            IProgressMonitor monitor) throws CoreException {
        String remoteDir = workingDirOverride.isBlank()
                ? target.resolveRemoteProjectDir(project.getName(), projectCfg.remoteProjectDir())
                : workingDirOverride;
        List<String> sshCmd = RemoteGdbCommandBuilder.buildRemoteRunCommand(
                target, remoteDir, executablePath, programArgs, env);
        for (IConanLaunchCustomizer customizer : getCustomizers()) {
            customizer.customizeRemoteRunCommand(project, target, sshCmd);
        }

        ConanCorePlugin.getDefault().fireOutput("$ " + String.join(" ", sshCmd), false);
        try {
            Process process = new ProcessBuilder(sshCmd).start();
            DebugPlugin.newProcess(launch, process, project.getName() + " [SSH: " + target.getName() + "]");
        } catch (IOException e) {
            abort("Failed to launch remote application over SSH: " + e.getMessage(), e);
        }
    }

    private void launchRemoteGdb(
            ILaunchConfiguration configuration,
            IProject project,
            ConanProjectConfig projectCfg,
            BuildTarget target,
            BuildTargetManager targetManager,
            String executablePath,
            String programArgs,
            String workingDirOverride,
            Map<String, String> env,
            ILaunch launch,
            IProgressMonitor monitor) throws CoreException {
        SubMonitor sub = SubMonitor.convert(monitor, "Starting Remote GDB Debugging over SSH", 100);

        String gdbExe = configuration.getAttribute(ConanLaunchConstants.ATTR_GDB_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDB);
        String gdbServerExe = configuration.getAttribute(ConanLaunchConstants.ATTR_GDBSERVER_EXECUTABLE, ConanLaunchConstants.DEFAULT_GDBSERVER);
        int remotePort = configuration.getAttribute(ConanLaunchConstants.ATTR_GDBSERVER_PORT, ConanLaunchConstants.DEFAULT_GDB_PORT);
        boolean useTunnel = configuration.getAttribute(ConanLaunchConstants.ATTR_USE_SSH_TUNNEL, true);
        int localPort = configuration.getAttribute(ConanLaunchConstants.ATTR_LOCAL_TUNNEL_PORT, remotePort);
        boolean fetchBinary = configuration.getAttribute(ConanLaunchConstants.ATTR_FETCH_REMOTE_BINARY, true);
        boolean autoSubPath = configuration.getAttribute(ConanLaunchConstants.ATTR_AUTO_SUBSTITUTE_PATH, true);
        boolean stopAtMain = configuration.getAttribute(ConanLaunchConstants.ATTR_STOP_AT_MAIN, true);
        String extraGdbRaw = configuration.getAttribute(ConanLaunchConstants.ATTR_EXTRA_GDB_COMMANDS, "");

        String remoteProjectDir = workingDirOverride.isBlank()
                ? target.resolveRemoteProjectDir(project.getName(), projectCfg.remoteProjectDir())
                : workingDirOverride;
        String resolvedRemoteDir = resolveRemoteAbsolutePath(target, targetManager, remoteProjectDir, sub.split(10));

        Path localProjectDir = project.getLocation().toFile().toPath();
        Path localSymbolBinary = localProjectDir.resolve(executablePath);

        if (fetchBinary) {
            sub.subTask("Fetching remote debug binary for local GDB symbols...");
            String remoteExePath = executablePath.startsWith("/")
                    ? executablePath
                    : resolvedRemoteDir + "/" + executablePath;
            String binName = Path.of(executablePath).getFileName().toString();
            localSymbolBinary = localProjectDir.resolve(".conan").resolve("symbols").resolve(binName);
            try {
                targetManager.downloadFileFromRemote(target, remoteExePath, localSymbolBinary, sub.split(20));
            } catch (IOException e) {
                ConanCorePlugin.logWarning("Could not fetch remote binary for symbols; continuing without local copy", e);
            }
        }

        // Write generated .gdbinit with substitute-path mapping remoteDir -> localProjectDir
        List<String> extraCommands = new ArrayList<>();
        extraGdbRaw.lines().map(String::trim).filter(l -> !l.isEmpty()).forEach(extraCommands::add);
        for (IConanLaunchCustomizer customizer : getCustomizers()) {
            customizer.customizeGdbInitCommands(project, target, extraCommands);
        }

        Path gdbInitFile = localProjectDir.resolve(".conan").resolve("remote-debug.gdbinit");
        try {
            Files.createDirectories(gdbInitFile.getParent());
            String gdbInitContent = RemoteGdbCommandBuilder.generateGdbInitContent(
                    resolvedRemoteDir, localProjectDir.toAbsolutePath().toString(), autoSubPath, extraCommands);
            Files.writeString(gdbInitFile, gdbInitContent, StandardCharsets.UTF_8);
        } catch (IOException e) {
            abort("Failed writing .gdbinit: " + e.getMessage(), e);
        }

        // Start remote gdbserver (+ optional SSH -L tunnel)
        List<String> gdbServerCmd = RemoteGdbCommandBuilder.buildRemoteGdbServerCommand(
                target,
                resolvedRemoteDir,
                gdbServerExe,
                remotePort,
                useTunnel,
                localPort,
                executablePath,
                programArgs,
                env);
        ConanCorePlugin.getDefault().fireOutput("$ " + String.join(" ", gdbServerCmd), false);

        IProcess serverProcess;
        try {
            Process proc = new ProcessBuilder(gdbServerCmd).start();
            serverProcess = DebugPlugin.newProcess(launch, proc,
                    "gdbserver [" + target.getName() + ":" + remotePort + "]");
            // Give gdbserver + SSH tunnel a brief moment to bind before GDB connects
            waitForGdbServerStartup(proc, sub.split(20));
        } catch (IOException e) {
            abort("Failed to start remote gdbserver over SSH: " + e.getMessage(), e);
            return;
        }

        String connectHost = useTunnel ? "127.0.0.1" : target.getSshHost();
        int connectPort = useTunnel ? localPort : remotePort;

        // Delegate to CDT DSF-GDB Remote Application Launch if CDT is installed
        ILaunchManager lm = DebugPlugin.getDefault().getLaunchManager();
        ILaunchConfigurationType cdtRemoteType = lm.getLaunchConfigurationType(ConanLaunchConstants.CDT_REMOTE_LAUNCH_TYPE);
        if (cdtRemoteType != null && serverProcess != null && !serverProcess.isTerminated()) {
            sub.subTask("Connecting Eclipse CDT DSF-GDB to " + connectHost + ":" + connectPort + "...");
            ILaunchConfigurationWorkingCopy wc = cdtRemoteType.newInstance(
                    null, project.getName() + " [Conan Remote GDB]");
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PROJECT_NAME, project.getName());
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PROGRAM_NAME,
                    localSymbolBinary.toAbsolutePath().toString());
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_REMOTE_TCP, true);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_HOST, connectHost);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_PORT, String.valueOf(connectPort));
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_DEBUG_NAME, gdbExe);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_GDB_INIT, gdbInitFile.toAbsolutePath().toString());
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_STOP_AT_MAIN, stopAtMain);
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_STOP_AT_MAIN_SYMBOL, "main");
            wc.setAttribute(ConanLaunchConstants.CDT_ATTR_DEBUGGER_START_MODE, "remote");
            wc.launch(ILaunchManager.DEBUG_MODE, sub.split(50));
            return;
        }

        // Fallback: attach local GDB directly in Eclipse Console
        List<String> gdbClientCmd = RemoteGdbCommandBuilder.buildFallbackGdbClientCommand(
                gdbExe,
                gdbInitFile.toAbsolutePath().toString(),
                connectHost,
                connectPort,
                Files.isRegularFile(localSymbolBinary) ? localSymbolBinary.toAbsolutePath().toString() : "",
                stopAtMain);
        try {
            Process gdbProc = new ProcessBuilder(gdbClientCmd).directory(localProjectDir.toFile()).start();
            DebugPlugin.newProcess(launch, gdbProc, "GDB -> " + connectHost + ":" + connectPort);
        } catch (IOException e) {
            abort("Failed to start local GDB client '" + gdbExe + "': " + e.getMessage(), e);
        }
    }

    private String resolveRemoteAbsolutePath(
            BuildTarget target,
            BuildTargetManager targetManager,
            String remoteDir,
            IProgressMonitor monitor) {
        if (remoteDir.startsWith("/")) {
            return remoteDir;
        }
        try {
            ConanCommandResult res = targetManager.executeOverSsh(
                    target, remoteDir, List.of("pwd"), Map.of(), monitor);
            if (res.isSuccess() && !res.stdout().isBlank()) {
                return res.stdout().lines().findFirst().orElse(remoteDir).trim();
            }
        } catch (IOException ignored) {
        }
        return remoteDir;
    }

    private void waitForGdbServerStartup(Process proc, IProgressMonitor monitor) {
        long deadline = System.currentTimeMillis() + 2000;
        while (System.currentTimeMillis() < deadline) {
            if (!proc.isAlive() || (monitor != null && monitor.isCanceled())) {
                break;
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private BuildTarget resolveLaunchTarget(
            ILaunchConfiguration configuration,
            IProject project,
            BuildTargetManager targetManager) throws CoreException {
        String overrideId = configuration.getAttribute(ConanLaunchConstants.ATTR_BUILD_TARGET_ID, "");
        if (!overrideId.isBlank()) {
            return targetManager.getTargets().stream()
                    .filter(t -> t.getId().equals(overrideId))
                    .findFirst()
                    .orElseGet(() -> targetManager.getEffectiveTarget(project));
        }
        return targetManager.getEffectiveTarget(project);
    }

    private List<IConanLaunchCustomizer> getCustomizers() {
        List<IConanLaunchCustomizer> list = new ArrayList<>();
        IExtensionRegistry reg = Platform.getExtensionRegistry();
        if (reg == null) {
            return list;
        }
        for (IConfigurationElement el : reg.getConfigurationElementsFor(ConanLaunchPlugin.PLUGIN_ID + ".launchCustomizers")) {
            try {
                Object obj = el.createExecutableExtension("class");
                if (obj instanceof IConanLaunchCustomizer c) {
                    list.add(c);
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Failed loading launch customizer", e);
            }
        }
        return list;
    }

    private void abort(String message, Throwable cause) throws CoreException {
        throw new CoreException(new Status(IStatus.ERROR, ConanLaunchPlugin.PLUGIN_ID, message, cause));
    }
}
