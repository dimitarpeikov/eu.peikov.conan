package org.eclipse.cmt.conan.builder;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.cmt.conan.builder.hooks.ConanBuildHookRegistry;
import org.eclipse.cmt.conan.builder.hooks.IConanBuildHook;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.cmt.conan.core.extensions.ConanExtensionRegistry;
import org.eclipse.cmt.conan.core.extensions.IConanBuildIntegration;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.toolchain.CompilerDiagnosticParser;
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
 * Supports local and remote SSH targets with CMake + Ninja + GCC/Clang:
 * 1. Runs `conan install` when recipes/profiles change (syncing to SSH host if remote)
 * 2. Runs CMake configure + Ninja/Make build when enabled and CMakeLists.txt/sources change
 * 3. Parses GCC/Clang/CMake diagnostics into clickable workspace problem markers
 */
public class ConanIncrementalBuilder extends IncrementalProjectBuilder {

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
        if (kind == AUTO_BUILD && !config.autoInstall()) {
            return null;
        }

        IResourceDelta delta = (kind == FULL_BUILD) ? null : getDelta(project);
        boolean runInstall = (kind == FULL_BUILD) || (delta == null) || containsConanRelevantChange(delta);
        boolean runCmake = config.toolchain().runCmakeBuild()
                && project.getFile("CMakeLists.txt").exists()
                && (runInstall || containsCppSourceChange(delta));

        SubMonitor sub = SubMonitor.convert(monitor, "Conan C++ Build (" + project.getName() + ")", 100);
        if (runInstall) {
            boolean installOk = runConanInstall(project, recipe, config, sub.split(runCmake ? 55 : 100));
            if (!installOk) {
                return null;
            }
        }
        if (runCmake) {
            runCmakeNinjaBuild(project, config, sub.split(45));
        }
        return null;
    }

    @Override
    protected void clean(IProgressMonitor monitor) throws CoreException {
        IProject project = getProject();
        if (project != null) {
            project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE);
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
                if (project.findMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IResource.DEPTH_INFINITE).length == 0) {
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

    private boolean containsConanRelevantChange(IResourceDelta delta) throws CoreException {
        AtomicBoolean relevant = new AtomicBoolean(false);
        delta.accept(d -> {
            IResource res = d.getResource();
            String name = res.getName();
            if ("conanfile.py".equals(name)
                    || "conanfile.txt".equals(name)
                    || "conan.lock".equals(name)
                    || res.getProjectRelativePath().toString().startsWith(".conan/")
                    || res.getProjectRelativePath().toString().contains("org.eclipse.cmt.conan.core.prefs")) {
                relevant.set(true);
                return false;
            }
            return true;
        });
        return relevant.get();
    }

    private boolean containsCppSourceChange(IResourceDelta delta) throws CoreException {
        if (delta == null) {
            return true;
        }
        AtomicBoolean changed = new AtomicBoolean(false);
        delta.accept(d -> {
            IResource res = d.getResource();
            String rel = res.getProjectRelativePath().toString();
            if (rel.startsWith("build/") || rel.startsWith(".git/")) {
                return false;
            }
            String name = res.getName();
            if ("CMakeLists.txt".equals(name)
                    || name.endsWith(".cmake")
                    || name.endsWith(".cpp")
                    || name.endsWith(".cc")
                    || name.endsWith(".cxx")
                    || name.endsWith(".c")
                    || name.endsWith(".hpp")
                    || name.endsWith(".h")
                    || name.endsWith(".hh")) {
                changed.set(true);
                return false;
            }
            return true;
        });
        return changed.get();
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
                .reduce((first, second) -> second)
                .orElse("See Conan C++ Console for details.");
    }
}
