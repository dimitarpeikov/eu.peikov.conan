package org.eclipse.cmt.conan.builder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.builder.hooks.ConanBuildHookRegistry;
import org.eclipse.cmt.conan.builder.hooks.IConanBuildHook;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.cmt.conan.core.extensions.ConanExtensionRegistry;
import org.eclipse.cmt.conan.core.extensions.IConanBuildIntegration;
import org.eclipse.cmt.conan.core.model.ConanRecipeParser;
import org.eclipse.cmt.conan.core.model.ConanRecipeVersionBumper;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CMakeNinjaBuildService;
import org.eclipse.cmt.conan.core.toolchain.CompilerDiagnosticParser;
import org.eclipse.cmt.conan.core.toolchain.ConanBuildMode;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IResourceDelta;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.SubMonitor;

/**
 * Eclipse IncrementalProjectBuilder for Conan 2.x C++ projects.
 * Handles Workspace Build ({@code Ctrl-B}), Project Build ({@code Project -> Build Project}),
 * Clean/Full Build ({@code Project -> Clean...}), and Auto Build on save:
 * <ol>
 *   <li>Runs {@code conan build .} directly for {@code conanfile.py} recipes (in {@code CONAN_BUILD} mode
 *       or for non-CMake recipes such as Meson/Autotools/Bazel)</li>
 *   <li>Or runs {@code conan install .} + CMake/Ninja/Make configure &amp; build (in {@code CMAKE_NINJA} mode
 *       or for {@code conanfile.txt} / consumer-only recipes)</li>
 *   <li>Parses GCC/Clang/CMake compiler diagnostics into clickable Eclipse workspace problem markers</li>
 * </ol>
 */
public class ConanIncrementalBuilder extends IncrementalProjectBuilder {

    /**
     * Execution plan computed for a single Eclipse builder invocation.
     */
    public record BuildPlan(
            boolean runConanBuild,
            boolean runConanInstall,
            boolean runCmakeBuild) {

        public static final BuildPlan NONE = new BuildPlan(false, false, false);

        public boolean isNoOp() {
            return !runConanBuild && !runConanInstall && !runCmakeBuild;
        }
    }

    @Override
    protected IProject[] build(int kind, Map<String, String> args, IProgressMonitor monitor) throws CoreException {
        IProject project = getProject();
        if (project == null || !project.isOpen()) {
            return null;
        }
        IFile recipe = ConanWorkspaceManager.findRecipeFile(project);
        if (recipe == null) {
            return null;
        }

        ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);
        IResourceDelta delta = (kind == FULL_BUILD) ? null : getDelta(project);
        boolean hasDelta = delta != null && delta.getAffectedChildren().length > 0;
        String outputFolder = effectiveOutputFolder(config);
        boolean conanChanged = hasDelta && containsConanRelevantChange(delta, outputFolder);
        boolean sourceChanged = hasDelta && containsSourceOrBuildFileChange(delta, outputFolder);

        Path projectDir = project.getLocation() != null ? project.getLocation().toFile().toPath() : null;
        if (kind == AUTO_BUILD
                && conanChanged
                && !sourceChanged
                && projectDir != null
                && isOnlyConanfilePyChanged(delta, outputFolder)
                && ConanRecipeVersionBumper.consumeIfMatchesLastAutoBump(projectDir.resolve("conanfile.py"))) {
            return null;
        }
        boolean hasConanfilePy = project.getFile("conanfile.py").exists();
        boolean hasBuildMethod = hasConanfilePy && ConanRecipeParser.hasBuildMethod(projectDir);
        boolean hasCMakeLists = project.getFile("CMakeLists.txt").exists();
        boolean toolchainPresent = isToolchainPresent(projectDir, outputFolder, config);
        boolean hasPreviousErrors = hasErrorProblemMarkers(project);

        BuildPlan plan = determineBuildPlan(
                kind,
                config.autoInstall(),
                config.toolchain().runCmakeBuild(),
                config.buildMode(),
                hasDelta,
                conanChanged,
                sourceChanged,
                hasConanfilePy,
                hasBuildMethod,
                hasCMakeLists,
                toolchainPresent,
                hasPreviousErrors);

        if (plan.isNoOp()) {
            return null;
        }

        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null) {
            core.fireOutput(
                    "[Conan Builder] === " + buildKindLabel(kind) + ": " + project.getName()
                            + " (" + describePlan(plan) + ") ===",
                    false);
        }

        SubMonitor sub = SubMonitor.convert(monitor, "Conan C++ Build (" + project.getName() + ")", 100);
        boolean ok = true;
        try {
            maybeBumpPatchVersionForBuild(project, config, sub.newChild(0));
            if (plan.runConanBuild()) {
                ok = runConanBuild(project, recipe, config, sub.split(100));
            } else {
                if (plan.runConanInstall()) {
                    ok = runConanInstall(project, recipe, config, sub.split(plan.runCmakeBuild() ? 55 : 100));
                }
                if (ok && plan.runCmakeBuild()) {
                    ok = runCmakeNinjaBuild(project, config, sub.split(plan.runConanInstall() ? 45 : 100));
                }
            }
        } finally {
            sub.done();
        }

        if (core != null) {
            core.fireOutput(
                    "[Conan Builder] === Build " + (ok ? "succeeded" : "failed") + ": " + project.getName() + " ===",
                    !ok);
        }
        return null;
    }

    /**
     * Pure decision function determining which Conan/CMake steps to run for an Eclipse build event.
     * <ul>
     *   <li>{@code AUTO_BUILD}: runs only when {@code autoInstall} is enabled AND relevant project files changed
     *       (never triggers on empty deltas caused by edits in other projects).</li>
     *   <li>{@code INCREMENTAL_BUILD} (Workspace Build {@code Ctrl-B} or {@code Project -> Build Project}):
     *       always triggers a build, even when Eclipse's resource delta is empty.</li>
     *   <li>{@code FULL_BUILD} (e.g. after {@code Project -> Clean...}): always performs a full install + build
     *       or {@code conan build .}.</li>
     * </ul>
     */
    public static BuildPlan determineBuildPlan(
            int kind,
            boolean autoInstall,
            boolean runCmakeBuildEnabled,
            ConanBuildMode buildMode,
            boolean hasDelta,
            boolean conanChanged,
            boolean sourceChanged,
            boolean hasConanfilePy,
            boolean hasBuildMethod,
            boolean hasCMakeLists,
            boolean toolchainPresent,
            boolean hasPreviousErrorMarkers) {
        ConanBuildMode effectiveMode = buildMode != null ? buildMode : ConanBuildMode.CONAN_BUILD;

        // Conan 2.x only supports `conan build .` with conanfile.py (not conanfile.txt).
        // For consumer-only conanfile.py without def build(self): that has CMakeLists.txt,
        // fall back to conan install + CMake/Ninja so C++ targets still compile.
        boolean useConanBuild = hasConanfilePy && switch (effectiveMode) {
            case CONAN_BUILD -> hasBuildMethod || !hasCMakeLists;
            case CMAKE_NINJA -> !hasCMakeLists;
        };

        if (kind == AUTO_BUILD) {
            if (!autoInstall || !hasDelta || (!conanChanged && !sourceChanged)) {
                return BuildPlan.NONE;
            }
            if (useConanBuild) {
                return new BuildPlan(true, false, false);
            }
            boolean runInstall = conanChanged || !toolchainPresent;
            boolean runCmake = runCmakeBuildEnabled && hasCMakeLists && (runInstall || sourceChanged);
            return new BuildPlan(false, runInstall, runCmake);
        }

        if (kind == FULL_BUILD) {
            if (useConanBuild) {
                return new BuildPlan(true, false, false);
            }
            boolean runCmake = runCmakeBuildEnabled && hasCMakeLists;
            return new BuildPlan(false, true, runCmake);
        }

        if (kind == INCREMENTAL_BUILD) {
            if (useConanBuild) {
                return new BuildPlan(true, false, false);
            }
            boolean runCmake = runCmakeBuildEnabled && hasCMakeLists;
            boolean runInstall = conanChanged || !toolchainPresent || hasPreviousErrorMarkers || !runCmake;
            return new BuildPlan(false, runInstall, runCmake);
        }

        return BuildPlan.NONE;
    }

    @Override
    protected void clean(IProgressMonitor monitor) throws CoreException {
        IProject project = getProject();
        if (project == null || !project.isOpen()) {
            return;
        }
        SubMonitor sub = SubMonitor.convert(monitor, "Cleaning Conan build: " + project.getName(), 100);
        try {
            project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);
            sub.worked(20);

            ConanProjectConfig config = ConanPreferenceStore.loadProjectConfig(project);
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            BuildTarget target = core != null && core.getBuildTargetManager() != null
                    ? core.getBuildTargetManager().getEffectiveTarget(project)
                    : null;

            if (project.getLocation() != null && (target == null || !target.isRemoteSsh())) {
                Path projectDir = project.getLocation().toFile().toPath();
                Optional<Path> cleanDir = resolveCleanableBuildDirectory(projectDir, effectiveOutputFolder(config));
                if (cleanDir.isPresent() && Files.isDirectory(cleanDir.get())) {
                    deleteRecursively(cleanDir.get());
                    if (core != null) {
                        core.fireOutput(
                                "[Conan Builder] Cleaned build directory: " + cleanDir.get(), false);
                    }
                }
            }
            sub.worked(50);

            forgetLastBuiltState();
            project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(30));
        } catch (IOException e) {
            ConanCorePlugin.logWarning("Failed cleaning Conan build directory for " + project.getName(), e);
        } finally {
            sub.done();
        }
    }

    /**
     * Resolves a safe build output directory to delete during {@code Project -> Clean...}.
     * Refuses blank paths, project root ({@code .}), parent traversals ({@code ..}), or any path
     * outside {@code projectDir}.
     */
    public static Optional<Path> resolveCleanableBuildDirectory(Path projectDir, String outputFolder) {
        if (projectDir == null || outputFolder == null || outputFolder.isBlank()) {
            return Optional.empty();
        }
        String normalized = outputFolder.trim().replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty() || ".".equals(normalized)) {
            return Optional.empty();
        }
        Path root = projectDir.toAbsolutePath().normalize();
        Path candidate = root.resolve(normalized).normalize();
        if (candidate.equals(root) || !candidate.startsWith(root)) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    /**
     * Auto-increments the patch version in {@code conanfile.py} before a Conan/CMake build when
     * configured via {@link ConanProjectConfig#versionBumpMode()}.
     */
    public static Optional<ConanRecipeVersionBumper.BumpResult> maybeBumpPatchVersionForBuild(
            IProject project,
            ConanProjectConfig config,
            IProgressMonitor monitor) {
        if (project == null || config == null || !config.versionBumpMode().shouldBumpOnBuild()) {
            return Optional.empty();
        }
        return ConanRecipeVersionBumper.bumpProjectPatchVersion(project, "build", monitor);
    }

    /**
     * Runs {@code conan build .} (installing dependencies and invoking the recipe's {@code build()} method),
     * maps compiler diagnostics to workspace problem markers, applies build integrations, and refreshes the project.
     */
    public static boolean runConanBuild(
            IProject project,
            IFile recipe,
            ConanProjectConfig config,
            IProgressMonitor monitor) throws CoreException {
        SubMonitor sub = SubMonitor.convert(monitor, "Conan build: " + project.getName(), 100);
        project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);

        if (project.getLocation() == null) {
            return false;
        }
        Path projectDir = project.getLocation().toFile().toPath();
        ConanInstallOptions options = ConanInstallOptions.fromConfig(config);
        List<IConanBuildHook> hooks = ConanBuildHookRegistry.getHooks();

        for (IConanBuildHook hook : hooks) {
            try {
                hook.preInstall(project, options, sub.split(5));
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Conan preInstall hook failed", e);
            }
        }

        try {
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            BuildTarget target = core.getBuildTargetManager().getEffectiveTarget(project);
            ConanCommandResult result = core.getCliService().build(project, projectDir, options, sub.split(70));

            for (IConanBuildHook hook : hooks) {
                try {
                    hook.postInstall(project, result, sub.split(5));
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Conan postInstall hook failed", e);
                }
            }

            String baseToStrip = target.isRemoteSsh()
                    ? target.resolveRemoteProjectDir(project.getName(), config.remoteProjectDir())
                    : projectDir.toString();
            publishCompilerDiagnostics(project, result.combinedOutput(), baseToStrip);

            if (!result.isSuccess()) {
                if (!hasErrorProblemMarkers(project)) {
                    createProblemMarker(
                            recipe != null ? recipe : project,
                            1,
                            "Conan build failed (exit " + result.exitCode() + "): " + summarizeError(result),
                            IMarker.SEVERITY_ERROR);
                }
                return false;
            }

            Path outputDir = options.outputFolder() != null && !options.outputFolder().isBlank()
                    ? projectDir.resolve(options.outputFolder())
                    : projectDir;

            for (IConanBuildIntegration integration : ConanExtensionRegistry.getBuildIntegrations()) {
                try {
                    if (integration.supports(project, outputDir)) {
                        integration.apply(project, outputDir, result, sub.split(5));
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Build integration failed: " + integration.getName(), e);
                }
            }

            if (!target.isRemoteSsh()) {
                project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(10));
            }
            core.getWorkspaceManager().refreshLight();
            return true;
        } catch (Exception e) {
            for (IConanBuildHook hook : hooks) {
                try {
                    hook.onBuildError(project, e, sub.newChild(0));
                } catch (Exception ignored) {
                }
            }
            createProblemMarker(
                    recipe != null ? recipe : project,
                    1,
                    "Conan build error: " + e.getMessage(),
                    IMarker.SEVERITY_ERROR);
            return false;
        } finally {
            sub.done();
        }
    }

    public static boolean runConanInstall(
            IProject project,
            IFile recipe,
            ConanProjectConfig config,
            IProgressMonitor monitor) throws CoreException {
        SubMonitor sub = SubMonitor.convert(monitor, "Conan install: " + project.getName(), 100);
        project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);

        if (project.getLocation() == null) {
            return false;
        }
        Path projectDir = project.getLocation().toFile().toPath();
        ConanInstallOptions options = ConanInstallOptions.fromConfig(config);
        List<IConanBuildHook> hooks = ConanBuildHookRegistry.getHooks();

        for (IConanBuildHook hook : hooks) {
            try {
                hook.preInstall(project, options, sub.split(5));
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Conan preInstall hook failed", e);
            }
        }

        try {
            ConanCorePlugin core = ConanCorePlugin.getDefault();
            ConanCommandResult result = core.getCliService().install(project, projectDir, options, sub.split(70));

            for (IConanBuildHook hook : hooks) {
                try {
                    hook.postInstall(project, result, sub.split(5));
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Conan postInstall hook failed", e);
                }
            }

            if (!result.isSuccess()) {
                createProblemMarker(
                        recipe != null ? recipe : project,
                        1,
                        "Conan install failed (exit " + result.exitCode() + "): " + summarizeError(result),
                        IMarker.SEVERITY_ERROR);
                return false;
            }

            Path outputDir = options.outputFolder() != null && !options.outputFolder().isBlank()
                    ? projectDir.resolve(options.outputFolder())
                    : projectDir;

            for (IConanBuildIntegration integration : ConanExtensionRegistry.getBuildIntegrations()) {
                try {
                    if (integration.supports(project, outputDir)) {
                        integration.apply(project, outputDir, result, sub.split(5));
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Build integration failed: " + integration.getName(), e);
                }
            }

            project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(10));
            core.getWorkspaceManager().refreshLight();
            return true;
        } catch (Exception e) {
            for (IConanBuildHook hook : hooks) {
                try {
                    hook.onBuildError(project, e, sub.newChild(0));
                } catch (Exception ignored) {
                }
            }
            createProblemMarker(
                    recipe != null ? recipe : project,
                    1,
                    "Conan build error: " + e.getMessage(),
                    IMarker.SEVERITY_ERROR);
            return false;
        } finally {
            sub.done();
        }
    }

    /**
     * Runs CMake configure + Ninja/Make build locally or on the project's configured SSH remote host,
     * and maps GCC/Clang/CMake diagnostics back to Eclipse workspace problem markers.
     */
    public static boolean runCmakeNinjaBuild(
            IProject project,
            ConanProjectConfig config,
            IProgressMonitor monitor) throws CoreException {
        SubMonitor sub = SubMonitor.convert(monitor, "CMake + Ninja Build: " + project.getName(), 100);
        project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        BuildTarget target = core.getBuildTargetManager().getEffectiveTarget(project);

        try {
            if (target.isRemoteSsh() && project.getLocation() != null) {
                String remoteDir = target.resolveRemoteProjectDir(project.getName(), config.remoteProjectDir());
                core.getBuildTargetManager().syncProjectToRemote(
                        target, project.getLocation().toFile().toPath(), remoteDir, sub.split(20));
            }
            ConanCommandResult result = core.getCmakeBuildService().configureAndBuild(project, config, sub.split(75));

            String baseToStrip = target.isRemoteSsh()
                    ? target.resolveRemoteProjectDir(project.getName(), config.remoteProjectDir())
                    : (project.getLocation() != null ? project.getLocation().toOSString() : "");
            publishCompilerDiagnostics(project, result.combinedOutput(), baseToStrip);

            if (!result.isSuccess()) {
                if (!hasErrorProblemMarkers(project)) {
                    IResource fallback = project.getFile("CMakeLists.txt").exists()
                            ? project.getFile("CMakeLists.txt")
                            : project;
                    createProblemMarker(fallback, 1,
                            "CMake/Ninja build failed (exit " + result.exitCode() + "): " + summarizeError(result),
                            IMarker.SEVERITY_ERROR);
                }
                return false;
            }
            if (!target.isRemoteSsh()) {
                project.refreshLocal(IResource.DEPTH_INFINITE, sub.split(5));
            }
            return true;
        } catch (Exception e) {
            createProblemMarker(project, 1, "CMake/Ninja build error: " + e.getMessage(), IMarker.SEVERITY_ERROR);
            return false;
        } finally {
            sub.done();
        }
    }

    private static boolean isToolchainPresent(Path projectDir, String outputFolder, ConanProjectConfig config) {
        if (projectDir == null) {
            return false;
        }
        String buildType = config.toolchain() != null ? config.toolchain().buildType() : "";
        if (CMakeNinjaBuildService.locateToolchainFile(projectDir.resolve(outputFolder), buildType).isPresent()) {
            return true;
        }
        return CMakeNinjaBuildService.locateToolchainFile(projectDir.resolve("build"), buildType).isPresent();
    }

    private static boolean hasErrorProblemMarkers(IProject project) throws CoreException {
        IMarker[] markers = project.findMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);
        for (IMarker marker : markers) {
            if (marker.getAttribute(IMarker.SEVERITY, IMarker.SEVERITY_INFO) == IMarker.SEVERITY_ERROR) {
                return true;
            }
        }
        return false;
    }

    private static String effectiveOutputFolder(ConanProjectConfig config) {
        if (config == null || config.outputFolder() == null || config.outputFolder().isBlank()) {
            return ConanPreferenceConstants.DEFAULT_OUTPUT_FOLDER;
        }
        return config.outputFolder().trim();
    }

    private static String buildKindLabel(int kind) {
        return switch (kind) {
            case FULL_BUILD -> "Full Build";
            case INCREMENTAL_BUILD -> "Workspace/Project Build";
            case AUTO_BUILD -> "Auto Build";
            case CLEAN_BUILD -> "Clean";
            default -> "Build";
        };
    }

    private static String describePlan(BuildPlan plan) {
        if (plan.runConanBuild()) {
            return "conan build .";
        }
        if (plan.runConanInstall() && plan.runCmakeBuild()) {
            return "conan install + CMake/Ninja";
        }
        if (plan.runConanInstall()) {
            return "conan install";
        }
        if (plan.runCmakeBuild()) {
            return "CMake/Ninja";
        }
        return "none";
    }

    private static void publishCompilerDiagnostics(IProject project, String combinedOutput, String baseToStrip)
            throws CoreException {
        List<CompilerDiagnosticParser.Diagnostic> diags = CompilerDiagnosticParser.parse(combinedOutput, baseToStrip);
        for (CompilerDiagnosticParser.Diagnostic d : diags) {
            IResource target = project;
            if (d.filePath() != null && !d.filePath().isBlank() && !d.filePath().startsWith("/")) {
                IFile candidate = project.getFile(d.filePath());
                if (candidate.exists()) {
                    target = candidate;
                }
            }
            int severity = d.severity() == CompilerDiagnosticParser.Severity.WARNING
                    ? IMarker.SEVERITY_WARNING
                    : IMarker.SEVERITY_ERROR;
            createProblemMarker(target, d.lineNumber(), d.message(), severity);
        }
    }

    private static boolean isContentOrStructureChange(IResourceDelta d) {
        int kind = d.getKind();
        if (kind == IResourceDelta.ADDED || kind == IResourceDelta.REMOVED) {
            return true;
        }
        if (kind == IResourceDelta.CHANGED) {
            int flags = d.getFlags();
            return (flags & (IResourceDelta.CONTENT
                    | IResourceDelta.REPLACED
                    | IResourceDelta.MOVED_FROM
                    | IResourceDelta.MOVED_TO
                    | IResourceDelta.LOCAL_CHANGED)) != 0;
        }
        return false;
    }

    private static boolean isInIgnoredBuildDir(String relPath, String outputFolder) {
        if (relPath == null || relPath.isEmpty()) {
            return false;
        }
        if (relPath.startsWith(".git/") || relPath.startsWith("build/")) {
            return true;
        }
        String normOut = outputFolder.replace('\\', '/');
        while (normOut.startsWith("./")) {
            normOut = normOut.substring(2);
        }
        while (normOut.endsWith("/")) {
            normOut = normOut.substring(0, normOut.length() - 1);
        }
        return !normOut.isEmpty() && !".".equals(normOut)
                && (relPath.equals(normOut) || relPath.startsWith(normOut + "/"));
    }

    private boolean containsConanRelevantChange(IResourceDelta delta, String outputFolder) throws CoreException {
        AtomicBoolean relevant = new AtomicBoolean(false);
        delta.accept(d -> {
            IResource res = d.getResource();
            String rel = res.getProjectRelativePath().toString();
            if (isInIgnoredBuildDir(rel, outputFolder)) {
                return false;
            }
            if (res.getType() == IResource.FILE && isContentOrStructureChange(d)) {
                String name = res.getName();
                if ("conanfile.py".equals(name)
                        || "conanfile.txt".equals(name)
                        || "conan.lock".equals(name)
                        || rel.startsWith(".conan/")
                        || rel.contains("org.eclipse.cmt.conan.core.prefs")) {
                    relevant.set(true);
                    return false;
                }
            }
            return true;
        });
        return relevant.get();
    }

    private boolean isOnlyConanfilePyChanged(IResourceDelta delta, String outputFolder) throws CoreException {
        AtomicBoolean sawConanfilePy = new AtomicBoolean(false);
        AtomicBoolean sawOtherChange = new AtomicBoolean(false);
        delta.accept(d -> {
            IResource res = d.getResource();
            String rel = res.getProjectRelativePath().toString();
            if (isInIgnoredBuildDir(rel, outputFolder)) {
                return false;
            }
            if (res.getType() == IResource.FILE && isContentOrStructureChange(d)) {
                if ("conanfile.py".equals(rel)) {
                    sawConanfilePy.set(true);
                } else {
                    sawOtherChange.set(true);
                    return false;
                }
            }
            return true;
        });
        return sawConanfilePy.get() && !sawOtherChange.get();
    }

    private boolean containsSourceOrBuildFileChange(IResourceDelta delta, String outputFolder) throws CoreException {
        if (delta == null) {
            return true;
        }
        AtomicBoolean changed = new AtomicBoolean(false);
        delta.accept(d -> {
            IResource res = d.getResource();
            String rel = res.getProjectRelativePath().toString();
            if (isInIgnoredBuildDir(rel, outputFolder)) {
                return false;
            }
            if (res.getType() == IResource.FILE && isContentOrStructureChange(d)) {
                String name = res.getName();
                if ("CMakeLists.txt".equals(name)
                        || "meson.build".equals(name)
                        || "meson_options.txt".equals(name)
                        || "BUILD".equals(name)
                        || "BUILD.bazel".equals(name)
                        || "MODULE.bazel".equals(name)
                        || "Makefile".equals(name)
                        || "Makefile.am".equals(name)
                        || "configure.ac".equals(name)
                        || name.endsWith(".cmake")
                        || name.endsWith(".cpp")
                        || name.endsWith(".cc")
                        || name.endsWith(".cxx")
                        || name.endsWith(".c")
                        || name.endsWith(".hpp")
                        || name.endsWith(".hxx")
                        || name.endsWith(".h")
                        || name.endsWith(".hh")
                        || name.endsWith(".inl")
                        || name.endsWith(".tpp")
                        || name.endsWith(".S")
                        || name.endsWith(".s")) {
                    changed.set(true);
                    return false;
                }
            }
            return true;
        });
        return changed.get();
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static void createProblemMarker(IResource target, int lineNumber, String message, int severity)
            throws CoreException {
        IMarker marker = target.createMarker(ConanBuilderPlugin.PROBLEM_MARKER_ID);
        marker.setAttribute(IMarker.MESSAGE, message);
        marker.setAttribute(IMarker.SEVERITY, severity);
        marker.setAttribute(IMarker.LINE_NUMBER, Math.max(1, lineNumber));
    }

    private static String summarizeError(ConanCommandResult result) {
        String err = result.stderr();
        if (err == null || err.isBlank()) {
            err = result.stdout();
        }
        if (err == null || err.isBlank()) {
            return "See Conan C++ Console for details.";
        }
        return err.lines()
                .map(String::trim)
                .filter(l -> !l.isEmpty())
                .reduce((_, second) -> second)
                .orElse("See Conan C++ Console for details.");
    }
}
