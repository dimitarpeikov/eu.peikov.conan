package org.eclipse.cmt.conan.core.cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.cmt.conan.core.IConanOutputListener;
import org.eclipse.cmt.conan.core.env.PythonEnvironment;
import org.eclipse.cmt.conan.core.env.PythonVenvManager;
import org.eclipse.cmt.conan.core.model.ConanRecipeParser;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Executes Conan 2.x CLI commands either locally (using the active Python/venv environment)
 * or remotely on an SSH build host (with automatic project source synchronization).
 */
public class ConanCliService {

    private final PythonVenvManager venvManager;
    private final BuildTargetManager buildTargetManager;

    public ConanCliService(
            PythonVenvManager venvManager,
            BuildTargetManager buildTargetManager,
            IConanOutputListener outputListener) {
        this.venvManager = venvManager;
        this.buildTargetManager = buildTargetManager;
    }

    public ConanCommandResult execute(
            IProject project,
            Path workingDirectory,
            List<String> conanArgs,
            IProgressMonitor monitor) throws IOException {
        return executeWithEnv(project, workingDirectory, conanArgs, Map.of(), monitor);
    }

    public ConanCommandResult executeWithEnv(
            IProject project,
            Path workingDirectory,
            List<String> conanArgs,
            Map<String, String> extraEnv,
            IProgressMonitor monitor) throws IOException {
        return executeWithEnv(project, workingDirectory, conanArgs, extraEnv, true, monitor);
    }

    public ConanCommandResult executeWithEnv(
            IProject project,
            Path workingDirectory,
            List<String> conanArgs,
            Map<String, String> extraEnv,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        BuildTarget target = buildTargetManager.getEffectiveTarget(project);
        if (target != null && target.isRemoteSsh()) {
            return executeRemote(project, target, workingDirectory, conanArgs, extraEnv, streamStdout, monitor);
        }
        return executeLocal(project, workingDirectory, conanArgs, extraEnv, streamStdout, monitor);
    }

    private ConanCommandResult executeRemote(
            IProject project,
            BuildTarget target,
            Path localWorkingDirectory,
            List<String> conanArgs,
            Map<String, String> extraEnv,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        String remoteDir = null;
        if (project != null) {
            ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
            remoteDir = target.resolveRemoteProjectDir(project.getName(), cfg.remoteProjectDir());
            if (localWorkingDirectory != null) {
                buildTargetManager.syncProjectToRemote(target, localWorkingDirectory, remoteDir, monitor);
            }
        }
        List<String> remoteCmd = new ArrayList<>();
        remoteCmd.add("conan");
        remoteCmd.addAll(conanArgs);
        return buildTargetManager.executeOverSsh(target, remoteDir, remoteCmd, extraEnv, streamStdout, monitor);
    }

    private ConanCommandResult executeLocal(
            IProject project,
            Path workingDirectory,
            List<String> conanArgs,
            Map<String, String> extraEnv,
            IProgressMonitor monitor) throws IOException {
        return executeLocal(project, workingDirectory, conanArgs, extraEnv, true, monitor);
    }

    private ConanCommandResult executeLocal(
            IProject project,
            Path workingDirectory,
            List<String> conanArgs,
            Map<String, String> extraEnv,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        Optional<PythonEnvironment> envOpt = venvManager.getActiveEnvironment(project);
        if (envOpt.isEmpty()) {
            throw new IOException("No Python/Conan environment configured. Configure one in Preferences > Conan C++ > Python & Virtual Environments.");
        }
        PythonEnvironment env = envOpt.get();
        List<String> command = new ArrayList<>();
        if (env.hasValidConan()) {
            command.add(env.getConanExecutable());
        } else if (env.hasValidPython()) {
            command.add(env.getPythonExecutable());
            command.add("-m");
            command.add("conans.conan");
        } else {
            throw new IOException("Active environment '" + env.getName() + "' does not have a valid Conan executable.");
        }
        command.addAll(conanArgs);

        Map<String, String> procEnv = new LinkedHashMap<>();
        if (env.isVirtualEnv() && !env.getVenvRoot().isBlank()) {
            procEnv.put("VIRTUAL_ENV", env.getVenvRoot());
            Path binDir = PythonVenvManager.getVenvBinDirectory(Path.of(env.getVenvRoot()));
            String currentPath = System.getenv("PATH");
            String sep = System.getProperty("path.separator");
            procEnv.put("PATH", binDir + (currentPath != null ? sep + currentPath : ""));
        }
        String conanHome = ConanPreferenceStore.getGlobalPreferences()
                .get(ConanPreferenceConstants.PREF_CONAN_HOME, "");
        if (!conanHome.isBlank()) {
            procEnv.put("CONAN_HOME", conanHome);
        }
        if (extraEnv != null && !extraEnv.isEmpty()) {
            procEnv.putAll(extraEnv);
        }

        String workDir = workingDirectory != null ? workingDirectory.toAbsolutePath().toString() : null;
        return buildTargetManager.executeLocally(workDir, command, procEnv, streamStdout, monitor);
    }

    public ConanCommandResult install(
            IProject project,
            Path projectDir,
            ConanInstallOptions options,
            IProgressMonitor monitor) throws IOException {
        return execute(project, projectDir, buildInstallArgs(projectDir, options), monitor);
    }

    public static List<String> buildInstallArgs(Path projectDir, ConanInstallOptions options) {
        List<String> args = new ArrayList<>();
        args.add("install");
        args.add(".");
        if (options != null) {
            boolean recipeDefinesLayout = ConanRecipeParser.hasRecipeLayout(projectDir);
            args.addAll(options.toCliArgs(recipeDefinesLayout));
        }
        return args;
    }

    /**
     * Executes {@code conan build .} (installing dependencies and invoking the recipe's
     * {@code build()} method) using the project's configured profiles, build policy, and toolchain.
     */
    public ConanCommandResult build(
            IProject project,
            Path projectDir,
            ConanInstallOptions options,
            IProgressMonitor monitor) throws IOException {
        return execute(project, projectDir, buildConanBuildArgs(projectDir, options), monitor);
    }

    public static List<String> buildConanBuildArgs(Path projectDir, ConanInstallOptions options) {
        List<String> args = new ArrayList<>();
        args.add("build");
        args.add(".");
        if (options != null) {
            boolean recipeDefinesLayout = ConanRecipeParser.hasRecipeLayout(projectDir);
            args.addAll(options.toCliArgs(recipeDefinesLayout));
        }
        return args;
    }

    public ConanCommandResult graphInfo(
            IProject project,
            Path projectDir,
            ConanInstallOptions options,
            IProgressMonitor monitor) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("graph");
        args.add("info");
        args.add(".");
        args.add("--format=json");
        if (options != null) {
            if (options.hostProfile() != null && !options.hostProfile().isBlank()) {
                args.add("-pr:h=" + options.hostProfile().trim());
            }
            if (options.buildProfile() != null && !options.buildProfile().isBlank()) {
                args.add("-pr:b=" + options.buildProfile().trim());
            }
        }
        return execute(project, projectDir, args, monitor);
    }

    public ConanCommandResult listRemotePackages(
            IProject project,
            String pattern,
            String remoteName,
            IProgressMonitor monitor) throws IOException {
        return listRemotePackages(project, pattern, remoteName, true, monitor);
    }

    public ConanCommandResult listRemotePackagesQuiet(
            IProject project,
            String pattern,
            String remoteName,
            IProgressMonitor monitor) throws IOException {
        return listRemotePackages(project, pattern, remoteName, false, monitor);
    }

    public ConanCommandResult downloadRecipeOnlyQuiet(
            String reference,
            String remoteName,
            IProgressMonitor monitor) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("download");
        args.add(reference);
        args.add("--only-recipe");
        if (remoteName != null && !remoteName.isBlank()) {
            args.add("-r=" + remoteName);
        }
        args.add("--format=json");
        return executeWithEnv(null, null, args, Map.of(), false, monitor);
    }

    public ConanCommandResult cachePathQuiet(String reference, IProgressMonitor monitor) throws IOException {
        return executeWithEnv(null, null, List.of("cache", "path", reference), Map.of(), false, monitor);
    }

    public ConanCommandResult inspectRecipeQuiet(Path recipePath, IProgressMonitor monitor) throws IOException {
        return executeWithEnv(
                null,
                null,
                List.of("inspect", recipePath.toAbsolutePath().toString(), "--format=json"),
                Map.of(),
                false,
                monitor);
    }

    private ConanCommandResult listRemotePackages(
            IProject project,
            String pattern,
            String remoteName,
            boolean streamStdout,
            IProgressMonitor monitor) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("list");
        args.add(pattern);
        if (remoteName != null && !remoteName.isBlank()) {
            args.add("-r=" + remoteName);
        }
        args.add("--format=json");
        return executeWithEnv(project, null, args, Map.of(), streamStdout, monitor);
    }

    public ConanCommandResult listRemotes(IProject project, IProgressMonitor monitor) throws IOException {
        return execute(project, null, List.of("remote", "list", "--format=json"), monitor);
    }

    public ConanCommandResult listProfiles(IProject project, IProgressMonitor monitor) throws IOException {
        return execute(project, null, List.of("profile", "list", "--format=json"), monitor);
    }

    public ConanCommandResult detectProfile(IProject project, String name, IProgressMonitor monitor) throws IOException {
        List<String> args = new ArrayList<>(List.of("profile", "detect", "--force"));
        if (name != null && !name.isBlank()) {
            args.add("--name=" + name);
        }
        return execute(project, null, args, monitor);
    }

    public ConanCommandResult profilePath(IProject project, String name, IProgressMonitor monitor) throws IOException {
        return execute(project, null, List.of("profile", "path", name), monitor);
    }

    /**
     * Runs `conan new <template> ...` locally inside the target project directory so files are
     * generated directly in the Eclipse workspace regardless of whether the project builds over SSH.
     */
    public ConanCommandResult scaffoldWithConanNew(
            IProject project,
            Path projectDir,
            ConanNewTemplate template,
            String customTemplateRef,
            String packageName,
            String version,
            List<String> requires,
            Map<String, String> extraDefines,
            IProgressMonitor monitor) throws IOException {
        List<String> args = ConanNewTemplate.buildConanNewArgs(
                template, customTemplateRef, packageName, version, requires, extraDefines, true);
        ConanCommandResult result = executeLocal(project, projectDir, args, Map.of(), monitor);
        if (result.isSuccess()) {
            ConanNewTemplate.patchGeneratedSources(projectDir, packageName, version, requires);
        }
        return result;
    }
}
