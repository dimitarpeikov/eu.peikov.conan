package org.eclipse.cmt.conan.core.testing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.model.ConanRecipeVersionBumper;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Executes Conan test_package (`conan create` / `conan test`), GoogleTest/GMock tests (via CTest or binary),
 * and Google Benchmark suites locally or remotely over SSH, returning structured results.
 */
public class ConanTestService {

    private final ConanCliService cliService;
    private final BuildTargetManager targetManager;
    private final ConanTestResultsStore resultsStore;

    public ConanTestService(ConanCliService cliService, BuildTargetManager targetManager) {
        this(cliService, targetManager, null);
    }

    public ConanTestService(ConanCliService cliService, BuildTargetManager targetManager, Path stateDir) {
        this.cliService = cliService;
        this.targetManager = targetManager;
        this.resultsStore = new ConanTestResultsStore(stateDir);
    }

    public ConanTestResultsStore getResultsStore() {
        return resultsStore;
    }

    public Optional<ProjectTestResults> getProjectResults(String projectName) {
        return resultsStore.getResults(projectName);
    }

    public Map<String, ProjectTestResults> getAllProjectResults() {
        return resultsStore.getAllResults();
    }

    public String getLastActiveProject() {
        return resultsStore.getLastActiveProject();
    }

    public void clearProjectResults(String projectName) {
        resultsStore.clearProjectResults(projectName);
    }

    public void clearAllResults() {
        resultsStore.clearAllResults();
    }

    /**
     * Runs `conan create .` which builds the package and runs `test_package/conanfile.py`
     * (including GTest/GMock and Google Benchmark targets) locally or over SSH.
     */
    public ConanTestRunSummary runConanCreateTestPackage(IProject project, IProgressMonitor monitor)
            throws IOException {
        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        boolean bumped = false;
        if (cfg.versionBumpMode().shouldBumpOnConanCreate()) {
            bumped = ConanRecipeVersionBumper.bumpProjectPatchVersion(project, "conan create", monitor).isPresent();
        }
        ConanInstallOptions opts = ConanInstallOptions.fromConfig(cfg);
        List<String> args = new ArrayList<>();
        args.add("create");
        args.add(".");
        if (opts.hostProfile() != null && !opts.hostProfile().isBlank()) {
            args.add("-pr:h=" + opts.hostProfile().trim());
        }
        if (opts.buildProfile() != null && !opts.buildProfile().isBlank()) {
            args.add("-pr:b=" + opts.buildProfile().trim());
        }
        if (opts.buildPolicy() != null && !opts.buildPolicy().isBlank()) {
            args.add("--build=" + opts.buildPolicy().trim());
        }
        args.add("-c");
        args.add("tools.cmake.cmaketoolchain:generator=" + cfg.toolchain().cmakeGenerator().getCmakeName());
        args.add("-s");
        args.add("build_type=" + cfg.toolchain().buildType());

        Path projectDir = project.getLocation().toFile().toPath();
        ConanCommandResult res = cliService.execute(project, projectDir, args, monitor);
        String combined = res.combinedOutput();
        ConanTestRunSummary summary = new ConanTestRunSummary(
                project.getName(),
                "conan create (test_package)",
                res.exitCode(),
                TestOutputParser.parseGTestConsole(combined),
                TestOutputParser.parseGoogleBenchmarkAuto(combined),
                combined);
        boolean hasBench = !summary.benchmarks().isEmpty();
        boolean updatesTests = !summary.testCases().isEmpty() || !hasBench;
        resultsStore.recordRun(summary, updatesTests, hasBench);
        if (bumped && ConanCorePlugin.getDefault() != null
                && ConanCorePlugin.getDefault().getWorkspaceManager() != null) {
            ConanCorePlugin.getDefault().getWorkspaceManager().refreshLight();
        }
        return summary;
    }

    /**
     * Runs `conan test test_package <name>/<version>` against an already created package
     * (locally or over SSH).
     */
    public ConanTestRunSummary runConanTestOnly(IProject project, ConanProjectModel model, IProgressMonitor monitor)
            throws IOException {
        Path projectDir = project.getLocation().toFile().toPath();
        if (!Files.isDirectory(projectDir.resolve("test_package"))) {
            throw new IOException("No 'test_package/' folder found in project '" + project.getName()
                    + "'. Run 'Conan C++ > Scaffold test_package/' first.");
        }
        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        String pkgRef = model != null ? model.getPackageIdentifier() : project.getName() + "/0.1.0";
        List<String> args = buildConanTestArgs(pkgRef, cfg);

        ConanCommandResult res = cliService.execute(project, projectDir, args, monitor);
        String combined = res.combinedOutput();
        ConanTestRunSummary summary = new ConanTestRunSummary(
                project.getName(),
                "conan test test_package (" + pkgRef + ")",
                res.exitCode(),
                TestOutputParser.parseGTestConsole(combined),
                TestOutputParser.parseGoogleBenchmarkAuto(combined),
                combined);
        boolean hasBench = !summary.benchmarks().isEmpty();
        boolean updatesTests = !summary.testCases().isEmpty() || !hasBench;
        resultsStore.recordRun(summary, updatesTests, hasBench);
        return summary;
    }

    public static List<String> buildConanTestArgs(String packageRef, ConanProjectConfig cfg) {
        List<String> args = new ArrayList<>();
        args.add("test");
        args.add("test_package");
        args.add(packageRef);
        if (cfg != null) {
            if (cfg.hostProfile() != null && !cfg.hostProfile().isBlank()) {
                args.add("-pr:h=" + cfg.hostProfile().trim());
            }
            if (cfg.buildProfile() != null && !cfg.buildProfile().isBlank()) {
                args.add("-pr:b=" + cfg.buildProfile().trim());
            }
            if (cfg.buildPolicy() != null && !cfg.buildPolicy().isBlank()) {
                args.add("--build=" + cfg.buildPolicy().trim());
            }
            if (cfg.toolchain() != null) {
                args.add("-c");
                args.add("tools.cmake.cmaketoolchain:generator=" + cfg.toolchain().cmakeGenerator().getCmakeName());
                args.add("-s");
                args.add("build_type=" + cfg.toolchain().buildType());
            }
        }
        return args;
    }

    /**
     * Runs GoogleTest / GMock tests directly via discovered test executable or CTest, locally or over SSH.
     */
    public ConanTestRunSummary runGTest(IProject project, String gtestFilter, IProgressMonitor monitor)
            throws IOException {
        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        BuildTarget target = targetManager.getEffectiveTarget(project);
        String filter = (gtestFilter == null || gtestFilter.isBlank()) ? "*" : gtestFilter.trim();

        ConanCommandResult res;
        if (target.isRemoteSsh()) {
            String remoteDir = target.resolveRemoteProjectDir(project.getName(), cfg.remoteProjectDir());
            String outDir = (cfg.outputFolder() == null || cfg.outputFolder().isBlank()) ? "build" : cfg.outputFolder().trim();
            String script = "TEST_BIN=$(find test_package/build build " + BuildTargetManager.shellQuote(outDir)
                    + " -maxdepth 6 -not -path '*/CMakeFiles/*' -type f -executable "
                    + "\\( -name 'test_*' -o -name '*_test' -o -name '*_tests' -o -name '*gtest*' \\) 2>/dev/null | head -n1); "
                    + "if [ -n \"$TEST_BIN\" ]; then \"$TEST_BIN\" --gtest_color=no --gtest_filter="
                    + BuildTargetManager.shellQuote(filter)
                    + "; else CTEST_DIR=$(find test_package/build build " + BuildTargetManager.shellQuote(outDir)
                    + " -maxdepth 6 -name 'CTestTestfile.cmake' -printf '%h\\n' 2>/dev/null | head -n1); "
                    + "if [ -n \"$CTEST_DIR\" ]; then ctest --test-dir \"$CTEST_DIR\" --output-on-failure -V; "
                    + "else echo 'ERROR: No GTest/GMock binary or CTest build found. Run Conan test_package (conan create) or conan test first.' >&2; exit 1; fi; fi";
            res = targetManager.executeOverSsh(target, remoteDir, List.of("bash", "-lc", script), Map.of(), monitor);
        } else {
            Path projectDir = project.getLocation().toFile().toPath();
            Optional<Path> testBin = findExecutable(projectDir, cfg.outputFolder(), List.of("test_", "_test", "_tests", "gtest"));
            List<String> cmd;
            if (testBin.isPresent()) {
                cmd = List.of(testBin.get().toAbsolutePath().toString(), "--gtest_color=no", "--gtest_filter=" + filter);
            } else {
                Optional<Path> ctestDir = findCTestDirectory(projectDir, cfg.outputFolder());
                if (ctestDir.isEmpty()) {
                    throw new IOException("No GTest/GMock test executable or CTest build found under test_package/build/ or "
                            + cfg.outputFolder()
                            + "/. Run 'Conan C++ > Run Conan test_package (conan create)' or 'Run Conan test (test_package only)' first.");
                }
                cmd = List.of("ctest", "--test-dir", ctestDir.get().toAbsolutePath().toString(), "--output-on-failure", "-V");
            }
            res = targetManager.executeLocally(projectDir.toString(), cmd, Map.of(), monitor);
        }

        String combined = res.combinedOutput();
        ConanTestRunSummary summary = new ConanTestRunSummary(
                project.getName(),
                "GTest / GMock (" + filter + ")",
                res.exitCode(),
                TestOutputParser.parseGTestConsole(combined),
                List.of(),
                combined);
        resultsStore.recordRun(summary, true, false);
        return summary;
    }

    /**
     * Runs Google Benchmark binary with JSON output locally or over SSH.
     */
    public ConanTestRunSummary runGoogleBenchmark(IProject project, String benchmarkFilter, IProgressMonitor monitor)
            throws IOException {
        ConanProjectConfig cfg = ConanPreferenceStore.loadProjectConfig(project);
        BuildTarget target = targetManager.getEffectiveTarget(project);
        String filter = (benchmarkFilter == null || benchmarkFilter.isBlank()) ? "." : benchmarkFilter.trim();

        ConanCommandResult res;
        if (target.isRemoteSsh()) {
            String remoteDir = target.resolveRemoteProjectDir(project.getName(), cfg.remoteProjectDir());
            String outDir = (cfg.outputFolder() == null || cfg.outputFolder().isBlank()) ? "build" : cfg.outputFolder().trim();
            String script = "BENCH_BIN=$(find test_package/build build " + BuildTargetManager.shellQuote(outDir)
                    + " -maxdepth 6 -not -path '*/CMakeFiles/*' -type f -executable "
                    + "\\( -name 'bench_*' -o -name '*_bench' -o -name '*_benchmark' \\) 2>/dev/null | head -n1); "
                    + "if [ -z \"$BENCH_BIN\" ]; then echo 'ERROR: No Google Benchmark executable found. Run conan create or conan test first.' >&2; exit 1; fi; "
                    + "\"$BENCH_BIN\" --benchmark_format=json --benchmark_filter="
                    + BuildTargetManager.shellQuote(filter);
            res = targetManager.executeOverSsh(target, remoteDir, List.of("bash", "-lc", script), Map.of(), monitor);
        } else {
            Path projectDir = project.getLocation().toFile().toPath();
            Optional<Path> benchBin = findExecutable(projectDir, cfg.outputFolder(), List.of("bench_", "_bench", "_benchmark"));
            if (benchBin.isEmpty()) {
                throw new IOException("No Google Benchmark executable found under test_package/build/ or "
                        + cfg.outputFolder() + "/. Run 'conan create' or 'conan test' first.");
            }
            List<String> cmd = List.of(
                    benchBin.get().toAbsolutePath().toString(),
                    "--benchmark_format=json",
                    "--benchmark_filter=" + filter);
            res = targetManager.executeLocally(projectDir.toString(), cmd, Map.of(), monitor);
        }

        String combined = res.combinedOutput();
        ConanTestRunSummary summary = new ConanTestRunSummary(
                project.getName(),
                "Google Benchmark (" + filter + ")",
                res.exitCode(),
                List.of(),
                TestOutputParser.parseGoogleBenchmarkAuto(combined),
                combined);
        resultsStore.recordRun(summary, false, true);
        return summary;
    }

    private Optional<Path> findExecutable(Path projectDir, String outputFolder, List<String> namePatterns) {
        for (Path root : searchRoots(projectDir, outputFolder)) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(root, 6)) {
                Optional<Path> found = walk
                        .filter(p -> !p.toString().contains("CMakeFiles"))
                        .filter(p -> Files.isRegularFile(p) && Files.isExecutable(p))
                        .filter(p -> {
                            String name = p.getFileName().toString();
                            return namePatterns.stream().anyMatch(name::contains);
                        })
                        .findFirst();
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException ignored) {
            }
        }
        return Optional.empty();
    }

    private Optional<Path> findCTestDirectory(Path projectDir, String outputFolder) {
        for (Path root : searchRoots(projectDir, outputFolder)) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(root, 6)) {
                Optional<Path> found = walk
                        .filter(p -> Files.isRegularFile(p) && "CTestTestfile.cmake".equals(p.getFileName().toString()))
                        .map(Path::getParent)
                        .findFirst();
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException ignored) {
            }
        }
        return Optional.empty();
    }

    private static List<Path> searchRoots(Path projectDir, String outputFolder) {
        List<Path> roots = new ArrayList<>();
        roots.add(projectDir.resolve("test_package").resolve("build"));
        if (outputFolder != null && !outputFolder.isBlank()) {
            Path out = projectDir.resolve(outputFolder.trim());
            if (!roots.contains(out)) {
                roots.add(out);
            }
        }
        Path defaultBuild = projectDir.resolve("build");
        if (!roots.contains(defaultBuild)) {
            roots.add(defaultBuild);
        }
        return roots;
    }
}
