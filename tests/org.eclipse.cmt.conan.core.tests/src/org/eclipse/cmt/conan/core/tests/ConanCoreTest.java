package org.eclipse.cmt.conan.core.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.cmt.conan.builder.ConanIncrementalBuilder;
import org.eclipse.cmt.conan.builder.ConanNatureHelper;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanInstallOptions;
import org.eclipse.cmt.conan.core.cli.ConanNewTemplate;
import org.eclipse.cmt.conan.core.extensions.ConanExtensionRegistry;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.model.ConanDependencyNode;
import org.eclipse.cmt.conan.core.model.ConanRecipeInfo;
import org.eclipse.cmt.conan.core.model.ConanRecipeParser;
import org.eclipse.cmt.conan.core.model.ConanRecipeVersionBumper;
import org.eclipse.cmt.conan.core.model.ConanRequirement;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.cmt.conan.core.preferences.ConanNewProjectDefaults;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.remote.ConanPublishService;
import org.eclipse.cmt.conan.core.remote.ConanRemote;
import org.eclipse.cmt.conan.core.remote.ConanRemoteManager;
import org.eclipse.cmt.conan.core.remote.LocalConanRegistryService;
import org.eclipse.cmt.conan.core.target.BuildTarget;
import org.eclipse.cmt.conan.core.target.BuildTargetManager;
import org.eclipse.cmt.conan.core.testing.ConanBenchmarkResult;
import org.eclipse.cmt.conan.core.testing.ConanTestCaseResult;
import org.eclipse.cmt.conan.core.testing.ConanTestResultsStore;
import org.eclipse.cmt.conan.core.testing.ConanTestRunSummary;
import org.eclipse.cmt.conan.core.testing.ConanTestService;
import org.eclipse.cmt.conan.core.testing.ProjectTestResults;
import org.eclipse.cmt.conan.core.testing.TestOutputParser;
import org.eclipse.cmt.conan.core.testing.TestPackageScaffolder;
import org.eclipse.cmt.conan.core.testing.WorkspaceTestReport;
import org.eclipse.cmt.conan.core.toolchain.CMakeGeneratorKind;
import org.eclipse.cmt.conan.core.toolchain.CMakeNinjaBuildService;
import org.eclipse.cmt.conan.core.toolchain.CompilerDiagnosticParser;
import org.eclipse.cmt.conan.core.toolchain.CompilerKind;
import org.eclipse.cmt.conan.core.toolchain.ConanBuildMode;
import org.eclipse.cmt.conan.core.toolchain.ConanVersionBumpMode;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;
import org.eclipse.cmt.conan.core.updates.ConanConflictDetector;
import org.eclipse.cmt.conan.core.updates.ConanDependencyConflict;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanPackageUpdate;
import org.eclipse.cmt.conan.core.updates.ConanUpdateService;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.cmt.conan.editors.assist.ConanContentAssistProcessor;
import org.eclipse.cmt.conan.editors.quickfix.ConanQuickAssistProcessor;
import org.eclipse.cmt.conan.editors.quickfix.ConanRecipeValidator;
import org.eclipse.cmt.conan.editors.syntax.ConanColorManager;
import org.eclipse.cmt.conan.launch.gdb.RemoteGdbCommandBuilder;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.swt.graphics.RGB;
import org.junit.jupiter.api.Test;

class ConanCoreTest {

    @Test
    void parsesConanJsonAndRoundTripsRemotes() {
        List<ConanRemote> remotes = List.of(
                new ConanRemote("conancenter", "https://center2.conan.io", true, true),
                new ConanRemote("internal", "https://artifactory.local/conan", false, false));

        String json = ConanRemoteManager.serializeRemotes(remotes);
        List<ConanRemote> parsed = ConanRemoteManager.parseRemotesJson(json);

        assertEquals(2, parsed.size());
        assertEquals("conancenter", parsed.get(0).getName());
        assertTrue(parsed.get(0).isVerifySsl());
        assertEquals("internal", parsed.get(1).getName());
        assertEquals(false, parsed.get(1).isEnabled());

        Map<String, Object> obj = ConanJson.parseObject("{\"a\":1,\"b\":[\"x\",true,null]}");
        assertEquals(1L, obj.get("a"));
        assertEquals(3, ConanJson.asArray(obj.get("b")).size());
    }

    @Test
    void parsesConanfileTxtAndRewritesVersion() {
        String txt = """
                [requires]
                fmt/10.2.1
                spdlog/1.13.0

                [tool_requires]
                cmake/3.28.1

                [generators]
                CMakeDeps
                CMakeToolchain

                [layout]
                cmake_layout
                """;
        ConanRecipeInfo info = ConanRecipeParser.parseTxt(txt);
        assertEquals(3, info.requirements().size());
        assertEquals("fmt", info.requirements().get(0).name());
        assertEquals("10.2.1", info.requirements().get(0).version());
        assertEquals(2, info.requirements().get(0).lineNumber());
        assertEquals(ConanRequirement.Kind.TOOL_REQUIRES, info.requirements().get(2).kind());
        assertEquals(List.of("CMakeDeps", "CMakeToolchain"), info.generators());
        assertEquals("cmake_layout", info.layout());

        String upgraded = ConanUpdateService.rewriteRecipeVersion(txt, info.requirements().get(0), "11.0.2");
        assertTrue(upgraded.contains("fmt/11.0.2"));
        assertTrue(upgraded.contains("spdlog/1.13.0"));
    }

    @Test
    void parsesConanfilePy() {
        String py = """
                from conan import ConanFile
                from conan.tools.cmake import CMakeDeps, CMakeToolchain, cmake_layout

                class DemoConan(ConanFile):
                    name = "demo_app"
                    version = "1.2.0"

                    def layout(self):
                        cmake_layout(self)

                    def requirements(self):
                        self.requires("fmt/11.0.2")
                        self.test_requires("catch2/3.7.1")

                    def generate(self):
                        CMakeDeps(self).generate()
                        CMakeToolchain(self).generate()
                """;
        ConanRecipeInfo info = ConanRecipeParser.parsePython(py);
        assertEquals("demo_app", info.packageName());
        assertEquals("1.2.0", info.packageVersion());
        assertEquals(2, info.requirements().size());
        assertEquals("catch2", info.requirements().get(1).name());
        assertEquals(ConanRequirement.Kind.TEST_REQUIRES, info.requirements().get(1).kind());
        assertEquals("cmake_layout", info.layout());
        assertTrue(info.generators().contains("CMakeDeps"));
        assertTrue(info.generators().contains("CMakeToolchain"));
    }

    @Test
    void parsesConan2GraphAndListJson() {
        String graphJson = """
                {
                  "graph": {
                    "nodes": {
                      "0": {
                        "ref": "myapp/0.1.0",
                        "name": "myapp",
                        "version": "0.1.0",
                        "context": "host",
                        "dependencies": { "1": {} }
                      },
                      "1": {
                        "ref": "spdlog/1.14.1#abc123",
                        "name": "spdlog",
                        "version": "1.14.1",
                        "context": "host",
                        "binary": "Cache",
                        "dependencies": { "2": {} }
                      },
                      "2": {
                        "ref": "fmt/11.0.2#def456",
                        "name": "fmt",
                        "version": "11.0.2",
                        "context": "host",
                        "binary": "Cache",
                        "dependencies": {}
                      }
                    }
                  }
                }
                """;
        ConanDependencyNode root = ConanWorkspaceManager.parseConan2GraphJson(graphJson, "myapp");
        assertNotNull(root);
        assertEquals("myapp", root.getName());
        assertEquals(1, root.getChildren().size());
        assertEquals("spdlog", root.getChildren().get(0).getName());
        assertEquals("fmt", root.getChildren().get(0).getChildren().get(0).getName());

        String listJson = """
                {
                  "conancenter": {
                    "fmt/10.2.1": {},
                    "fmt/11.0.0": {},
                    "fmt/11.0.2": {}
                  }
                }
                """;
        List<String> versions = ConanUpdateService.parseConan2ListVersions(listJson, "fmt");
        assertEquals(List.of("10.2.1", "11.0.0", "11.0.2"), versions);
    }

    @Test
    void comparesSemVerAndValidatesLegacyConanRecipes() {
        SemVer v1 = SemVer.parse("10.2.1");
        SemVer v2 = SemVer.parse("11.0.2");
        SemVer v3 = SemVer.parse("10.3.0");
        assertNotNull(v1);
        assertNotNull(v2);
        assertNotNull(v3);
        assertEquals(SemVer.ChangeType.MAJOR, v1.classifyUpgradeTo(v2));
        assertEquals(SemVer.ChangeType.MINOR, v1.classifyUpgradeTo(v3));

        var txtIssues = ConanRecipeValidator.validateTxt("""
                [requires]
                invalid_pkg_no_version

                [build_requires]
                cmake/3.28.0

                [generators]
                cmake_find_package
                """);
        assertEquals(3, txtIssues.size());
        assertTrue(txtIssues.stream().anyMatch(i -> ConanRecipeValidator.FIX_TOOL_REQUIRES_SECTION.equals(i.fixId())));
        assertTrue(txtIssues.stream().anyMatch(i -> ConanRecipeValidator.FIX_CMAKE_GENERATORS.equals(i.fixId())));
        assertTrue(txtIssues.stream().anyMatch(i -> ConanRecipeValidator.FIX_APPEND_VERSION.equals(i.fixId())));

        var pyIssues = ConanRecipeValidator.validatePy("from conans import ConanFile\n");
        assertEquals(1, pyIssues.size());
        assertEquals(ConanRecipeValidator.FIX_CONAN2_IMPORT, pyIssues.get(0).fixId());
    }

    @Test
    void buildsSshAndRsyncCommandsAndRoundTripsTargets() {
        BuildTarget ssh = new BuildTarget(
                "ssh-build01",
                "Linux Build01",
                BuildTarget.Kind.SSH_REMOTE,
                "build01.internal",
                2222,
                "ciuser",
                "/home/user/.ssh/id_ed25519",
                "~/conan-ws",
                "~/.cmt-conan/venvs/conan2",
                "",
                BuildTarget.SyncStrategy.RSYNC);

        String json = BuildTargetManager.serializeTargets(List.of(BuildTarget.localDefault(), ssh));
        List<BuildTarget> parsed = BuildTargetManager.parseTargetsJson(json);
        assertEquals(2, parsed.size());
        assertTrue(parsed.get(1).isRemoteSsh());
        assertEquals("ciuser@build01.internal", parsed.get(1).getSshDestination());
        assertEquals(2222, parsed.get(1).getSshPort());
        assertEquals("~/conan-ws/myproj", parsed.get(1).resolveRemoteProjectDir("myproj", ""));

        List<String> sshCmd = BuildTargetManager.buildSshCommand(
                ssh, "~/conan-ws/myproj", List.of("conan", "install", "."), Map.of("CC", "clang"));
        assertEquals("ssh", sshCmd.get(0));
        assertTrue(sshCmd.contains("-p"));
        assertTrue(sshCmd.contains("2222"));
        assertTrue(sshCmd.contains("ciuser@build01.internal"));
        String remoteScript = sshCmd.get(sshCmd.size() - 1);
        assertTrue(remoteScript.contains("bin/activate"));
        assertTrue(remoteScript.contains("export CC='clang'"));
        assertTrue(remoteScript.contains("'conan' 'install' '.'"));

        List<String> rsyncCmd = BuildTargetManager.buildRsyncCommand(ssh, Path.of("/tmp/demo"), "~/conan-ws/demo");
        assertEquals("rsync", rsyncCmd.get(0));
        assertTrue(rsyncCmd.contains("ciuser@build01.internal:~/conan-ws/demo/"));
    }

    @Test
    void generatesNinjaGccClangProfilesAndParsesDiagnostics() {
        ToolchainConfig clangNinja = new ToolchainConfig(
                CompilerKind.CLANG, "18", "gnu20", "Debug", CMakeGeneratorKind.NINJA, "", "", true);
        String profile = clangNinja.generateConan2Profile("Linux", "x86_64");
        assertTrue(profile.contains("compiler=clang"));
        assertTrue(profile.contains("tools.cmake.cmaketoolchain:generator=Ninja"));
        assertTrue(profile.contains("\"cpp\": \"clang++\""));

        List<String> cmakeCmd = CMakeNinjaBuildService.buildLocalConfigureCommand(
                Path.of("/ws/app"),
                Path.of("/ws/app/build"),
                Path.of("/ws/app/build/conan_toolchain.cmake"),
                clangNinja);
        assertTrue(cmakeCmd.contains("-G"));
        assertTrue(cmakeCmd.contains("Ninja"));
        assertTrue(cmakeCmd.contains("-DCMAKE_CXX_COMPILER=clang++"));
        assertTrue(cmakeCmd.contains("-DCMAKE_C_COMPILER=clang"));

        String compilerLog = """
                /home/ci/conan-ws/app/src/main.cpp:17:9: error: use of undeclared identifier 'foo'
                /home/ci/conan-ws/app/src/util.cpp:42:5: warning: unused variable 'x' [-Wunused-variable]
                CMake Error at CMakeLists.txt:8 (find_package):
                  Could not find a package configuration file provided by "fmt"
                """;
        var diags = CompilerDiagnosticParser.parse(compilerLog, "/home/ci/conan-ws/app");
        assertEquals(3, diags.size());
        assertEquals("src/main.cpp", diags.get(0).filePath());
        assertEquals(17, diags.get(0).lineNumber());
        assertEquals(CompilerDiagnosticParser.Severity.ERROR, diags.get(0).severity());
        assertEquals("src/util.cpp", diags.get(1).filePath());
        assertEquals(CompilerDiagnosticParser.Severity.WARNING, diags.get(1).severity());
        assertEquals("CMakeLists.txt", diags.get(2).filePath());
        assertEquals(8, diags.get(2).lineNumber());
    }

    @Test
    void buildsRemoteRunGdbServerTunnelScpAndGdbInit() {
        BuildTarget ssh = new BuildTarget(
                "ssh-dev",
                "Remote Dev",
                BuildTarget.Kind.SSH_REMOTE,
                "devbox.local",
                2222,
                "alice",
                "/home/alice/.ssh/id_ed25519",
                "~/conan-builds",
                "~/.cmt-conan/venvs/conan2",
                "",
                BuildTarget.SyncStrategy.RSYNC);

        List<String> runCmd = RemoteGdbCommandBuilder.buildRemoteRunCommand(
                ssh, "/home/alice/conan-builds/demo", "build/demo", "--verbose", Map.of("LOG_LEVEL", "debug"));
        assertEquals("ssh", runCmd.get(0));
        assertTrue(runCmd.contains("alice@devbox.local"));
        String runScript = runCmd.get(runCmd.size() - 1);
        assertTrue(runScript.contains("build/conanrun.sh"));
        assertTrue(runScript.contains("export LOG_LEVEL='debug'"));
        assertTrue(runScript.contains("exec './build/demo' --verbose"));

        List<String> gdbServerCmd = RemoteGdbCommandBuilder.buildRemoteGdbServerCommand(
                ssh, "/home/alice/conan-builds/demo", "gdbserver", 2345, true, 3345, "build/demo", "--port 8080", Map.of());
        assertTrue(gdbServerCmd.contains("-L"));
        assertTrue(gdbServerCmd.contains("3345:127.0.0.1:2345"));
        assertTrue(gdbServerCmd.contains("ExitOnForwardFailure=yes"));
        String serverScript = gdbServerCmd.get(gdbServerCmd.size() - 1);
        assertTrue(serverScript.contains("exec 'gdbserver' --once '127.0.0.1:2345' './build/demo' --port 8080"));

        String gdbInit = RemoteGdbCommandBuilder.generateGdbInitContent(
                "/home/alice/conan-builds/demo",
                "/home/mitko/workspace/demo",
                true,
                List.of("set print pretty on"));
        assertTrue(gdbInit.contains("set substitute-path /home/alice/conan-builds/demo /home/mitko/workspace/demo"));
        assertTrue(gdbInit.contains("set print pretty on"));

        List<String> scpCmd = BuildTargetManager.buildScpDownloadCommand(
                ssh, "/home/alice/conan-builds/demo/build/demo", Path.of("/tmp/demo"));
        assertEquals("scp", scpCmd.get(0));
        assertTrue(scpCmd.contains("-P"));
        assertTrue(scpCmd.contains("2222"));
        assertTrue(scpCmd.contains("alice@devbox.local:/home/alice/conan-builds/demo/build/demo"));
    }

    @Test
    void parsesGTestGMockAndGoogleBenchmarkAndScaffoldsTestPackage() {
        String gtestOut = """
                [==========] Running 3 tests from 1 test suite.
                [ RUN      ] MathSuite.Addition
                [       OK ] MathSuite.Addition (2 ms)
                [ RUN      ] MathSuite.MockExpectation
                src/test_main.cpp:27: Failure
                Actual function call count doesn't match EXPECT_CALL(mock, compute(21))
                [  FAILED  ] MathSuite.MockExpectation (5 ms)
                [ RUN      ] MathSuite.SlowIntegration
                [  SKIPPED ] MathSuite.SlowIntegration (0 ms)
                [  FAILED  ] MathSuite.MockExpectation
                """;
        List<ConanTestCaseResult> cases = TestOutputParser.parseGTestConsole(gtestOut);
        assertEquals(3, cases.size());
        assertEquals(ConanTestCaseResult.Status.PASSED, cases.get(0).status());
        assertEquals(2L, cases.get(0).durationMs());
        assertEquals(ConanTestCaseResult.Status.FAILED, cases.get(1).status());
        assertEquals("src/test_main.cpp", cases.get(1).filePath());
        assertEquals(27, cases.get(1).lineNumber());
        assertTrue(cases.get(1).failureMessage().contains("EXPECT_CALL"));
        assertEquals(ConanTestCaseResult.Status.SKIPPED, cases.get(2).status());

        String benchJson = """
                {
                  "benchmarks": [
                    {
                      "name": "BM_Demo_VectorPushBack/1024",
                      "iterations": 500000,
                      "real_time": 1245.5,
                      "cpu_time": 1240.0,
                      "time_unit": "ns",
                      "items_per_second": 825000000.0
                    }
                  ]
                }
                """;
        List<ConanBenchmarkResult> benches = TestOutputParser.parseGoogleBenchmarkAuto(benchJson);
        assertEquals(1, benches.size());
        assertEquals("BM_Demo_VectorPushBack/1024", benches.get(0).name());
        assertEquals(500000L, benches.get(0).iterations());
        assertEquals("ns", benches.get(0).timeUnit());

        String benchConsole = """
                --------------------------------------------------------------
                Benchmark                    Time             CPU   Iterations
                --------------------------------------------------------------
                BM_Sort/64                412.5 ns        410.0 ns      1700000
                """;
        List<ConanBenchmarkResult> consoleBenches = TestOutputParser.parseGoogleBenchmarkConsole(benchConsole);
        assertEquals(1, consoleBenches.size());
        assertEquals("BM_Sort/64", consoleBenches.get(0).name());
        assertEquals(1700000L, consoleBenches.get(0).iterations());

        String tpRecipe = TestPackageScaffolder.generateTestPackageConanfile("mylib", true, true);
        assertTrue(tpRecipe.contains("self.requires(self.tested_reference_str)"));
        assertTrue(tpRecipe.contains("gtest/1.15.0"));
        assertTrue(tpRecipe.contains("benchmark/1.9.0"));
        assertTrue(tpRecipe.contains("CMakeToolchain(self, generator=\"Ninja\")"));

        String tpCmake = TestPackageScaffolder.generateTestPackageCMakeLists("mylib", true, true);
        assertTrue(tpCmake.contains("GTest::gmock"));
        assertTrue(tpCmake.contains("benchmark::benchmark_main"));
    }

    @Test
    void supportsNexusAndLocalRegistryPresetsAuthEnvAndUploadCommands() {
        ConanRemote nexus = ConanRemote.nexusPreset("nexus-prod", "https://nexus.corp.local/", "conan-hosted", "deployer");
        assertEquals(ConanRemote.RegistryType.NEXUS, nexus.getRegistryType());
        assertEquals("https://nexus.corp.local/repository/conan-hosted/", nexus.getUrl());
        assertTrue(nexus.isAllowPush());
        assertEquals("deployer", nexus.getUsername());

        ConanRemote localReg = ConanRemote.localConanServerPreset("127.0.0.1", 9300, "demo");
        assertEquals(ConanRemote.RegistryType.LOCAL_CONAN_SERVER, localReg.getRegistryType());
        assertEquals("http://127.0.0.1:9300", localReg.getUrl());
        assertTrue(localReg.isAllowPush());

        String serialized = ConanRemoteManager.serializeRemotes(List.of(ConanRemote.conanCenterDefault(), nexus, localReg));
        List<ConanRemote> roundTripped = ConanRemoteManager.parseRemotesJson(serialized);
        assertEquals(3, roundTripped.size());
        assertEquals(false, roundTripped.get(0).isAllowPush());
        assertEquals(ConanRemote.RegistryType.NEXUS, roundTripped.get(1).getRegistryType());
        assertEquals("deployer", roundTripped.get(1).getUsername());
        assertEquals(ConanRemote.RegistryType.LOCAL_CONAN_SERVER, roundTripped.get(2).getRegistryType());

        Map<String, String> authEnv = ConanPublishService.buildAuthEnvironment("nexus-prod", "deployer", "s3cr3t");
        assertEquals("deployer", authEnv.get("CONAN_LOGIN_USERNAME_NEXUS_PROD"));
        assertEquals("s3cr3t", authEnv.get("CONAN_PASSWORD_NEXUS_PROD"));

        String fullRef = ConanPublishService.fullReferenceWithUserChannel("mylib/1.0.0", "myorg/stable");
        assertEquals("mylib/1.0.0@myorg/stable", fullRef);
        List<String> uploadArgs = ConanPublishService.buildUploadArgs(fullRef, "nexus-prod", true, true);
        assertEquals(List.of("upload", "mylib/1.0.0@myorg/stable", "-r=nexus-prod", "--confirm",
                "--only-recipe", "--force", "-cc", "core:non_interactive=True"), uploadArgs);

        List<String> authArgs = ConanPublishService.buildAuthArgs("nexus-prod");
        assertTrue(authArgs.contains("--with-user"));
        assertTrue(authArgs.contains("--force"));
        assertTrue(authArgs.contains("core:non_interactive=True"));

        ConanProjectConfig cfg = new ConanProjectConfig(
                true, "", "default", "default", "missing", "build", "", true, false,
                BuildTarget.LOCAL_ID, "",
                new ToolchainConfig(CompilerKind.CLANG, "18", "gnu20", "Release", CMakeGeneratorKind.NINJA, "", "", true));
        List<String> createArgs = ConanPublishService.buildCreateArgs(cfg, "myorg/stable", true);
        assertTrue(createArgs.contains("--user=myorg"));
        assertTrue(createArgs.contains("--channel=stable"));
        assertTrue(createArgs.contains("tools.cmake.cmaketoolchain:generator=Ninja"));
        assertTrue(createArgs.contains("build_type=Release"));
        assertTrue(createArgs.contains("--test-folder="));

        String remoteListJson = """
                {
                  "nexus-prod": {
                    "mylib/1.0.0@myorg/stable": {},
                    "coreutils/2.3.1": {}
                  }
                }
                """;
        List<String> remoteRefs = ConanPublishService.parseRemotePackageReferences(remoteListJson);
        assertEquals(List.of("mylib/1.0.0@myorg/stable", "coreutils/2.3.1"), remoteRefs);

        ConanRemote localIndex = new ConanRemote("local-idx", "/opt/conan-recipes", false, true,
                ConanRemote.RegistryType.LOCAL_RECIPES_INDEX, false, "");
        List<String> idxAddArgs = ConanRemoteManager.buildRemoteAddArgs(localIndex);
        assertTrue(idxAddArgs.contains("--type=local-recipes-index"));
        assertFalse(idxAddArgs.contains("--insecure"));

        List<String> nexusUpdateArgs = ConanRemoteManager.buildRemoteUpdateArgs(nexus);
        assertTrue(nexusUpdateArgs.contains("--secure"));

        String sshLogLine = "ssh ci@host set -e; export CONAN_LOGIN_USERNAME_NEXUS_PROD='deployer'; "
                + "export CONAN_PASSWORD_NEXUS_PROD='s3cr3t!'; conan remote auth nexus-prod";
        String redacted = BuildTargetManager.redactSensitiveCommand(sshLogLine);
        assertFalse(redacted.contains("s3cr3t!"));
        assertTrue(redacted.contains("export CONAN_PASSWORD_NEXUS_PROD='***'"));
        assertTrue(redacted.contains("export CONAN_LOGIN_USERNAME_NEXUS_PROD='deployer'"));

        String conf = LocalConanRegistryService.generateServerConf(
                "127.0.0.1", 9300, "demo", "demo", Path.of("/tmp/conan-data"));
        assertTrue(conf.contains("port: 9300"));
        assertTrue(conf.contains("demo: demo"));
    }

    @Test
    void prefersConanfilePyForDefaultProjectScaffoldingAndSnippets() {
        String defaultPy = ConanNatureHelper.generateDefaultConanfilePy("my-service");
        ConanRecipeInfo parsed = ConanRecipeParser.parsePython(defaultPy);
        assertEquals("my-service", parsed.packageName());
        assertEquals("0.1.0", parsed.packageVersion());
        assertEquals("cmake_layout", parsed.layout());
        assertTrue(parsed.generators().contains("CMakeDeps"));
        assertTrue(parsed.generators().contains("CMakeToolchain"));
        assertTrue(defaultPy.contains("def package(self):"));
        assertTrue(defaultPy.contains("exports_sources"));

        var snippets = ConanExtensionRegistry.getBuiltInSnippets();
        assertFalse(snippets.isEmpty());
        assertEquals("conanfile.py", snippets.get(0).targetFileType());
    }

    @Test
    void buildsConanNewArgsForAllTemplatesAndCustomDefines() {
        assertEquals(ConanNewTemplate.CMAKE_EXE, ConanNewTemplate.values()[0]);
        assertTrue(ConanNewTemplate.values().length >= 20);
        assertEquals("my_app", ConanNewTemplate.sanitizePackageName("My App!"));

        List<String> cmakeLibArgs = ConanNewTemplate.buildConanNewArgs(
                ConanNewTemplate.CMAKE_LIB,
                "",
                "MyLib",
                "1.2.3",
                List.of("fmt/11.0.2", "spdlog/1.14.1"),
                Map.of(),
                true);
        assertEquals(List.of(
                "new", "cmake_lib",
                "-d", "name=mylib",
                "-d", "version=1.2.3",
                "-d", "requires=fmt/11.0.2",
                "-d", "requires=spdlog/1.14.1",
                "--force",
                "-cc", "core:non_interactive=True"), cmakeLibArgs);

        List<String> aliasArgs = ConanNewTemplate.buildConanNewArgs(
                ConanNewTemplate.ALIAS,
                "",
                "myalias",
                "latest",
                List.of(),
                ConanNewTemplate.parseExtraDefines("target=2.0.0"),
                true);
        assertTrue(aliasArgs.contains("alias"));
        assertTrue(aliasArgs.contains("target=2.0.0"));

        List<String> workspaceArgs = ConanNewTemplate.buildConanNewArgs(
                ConanNewTemplate.WORKSPACE, "", "ws", "0.1.0", List.of("fmt/11.0.2"), Map.of(), true);
        assertEquals(List.of("new", "workspace", "--force", "-cc", "core:non_interactive=True"), workspaceArgs);

        List<String> mesonArgs = ConanNewTemplate.buildConanNewArgs(
                ConanNewTemplate.MESON_LIB, "", "meshlib", "0.2.0", List.of(), Map.of(), true);
        assertTrue(mesonArgs.contains("meson_lib"));
        assertTrue(mesonArgs.contains("name=meshlib"));

        List<String> customArgs = ConanNewTemplate.buildConanNewArgs(
                ConanNewTemplate.CUSTOM,
                "corp_cpp_template",
                "core_svc",
                "0.5.0",
                List.of(),
                ConanNewTemplate.parseExtraDefines("org=acme, license=MIT"),
                true);
        assertTrue(customArgs.contains("corp_cpp_template"));
        assertTrue(customArgs.contains("org=acme"));
        assertTrue(customArgs.contains("license=MIT"));
    }

    @Test
    void adaptsEditorColorsForDarkThemeAndBuildsConanTestArgs() {
        assertTrue(ConanColorManager.isDarkRgb(new RGB(30, 30, 30)));
        assertFalse(ConanColorManager.isDarkRgb(new RGB(255, 255, 255)));

        // Every dark-theme syntax color must be bright (high contrast on dark background)
        for (ConanColorManager.Role role : ConanColorManager.Role.values()) {
            RGB darkColor = ConanColorManager.resolveRgb(role, true);
            assertFalse(ConanColorManager.isDarkRgb(darkColor), "Dark theme color for " + role + " should be bright");
        }

        ConanProjectConfig cfg = new ConanProjectConfig(
                true, "", "default", "default", "missing", "build", "", true, false,
                BuildTarget.LOCAL_ID, "",
                new ToolchainConfig(CompilerKind.GCC, "13", "gnu20", "Debug", CMakeGeneratorKind.NINJA, "", "", true));
        List<String> testArgs = ConanTestService.buildConanTestArgs("mylib/0.1.0", cfg);
        assertEquals("test", testArgs.get(0));
        assertEquals("test_package", testArgs.get(1));
        assertEquals("mylib/0.1.0", testArgs.get(2));
        assertTrue(testArgs.contains("tools.cmake.cmaketoolchain:generator=Ninja"));
        assertTrue(testArgs.contains("build_type=Debug"));
    }

    @Test
    void checksAndRewritesTestPackageSubprojectDependencyUpdates() {
        String testPkgPy = TestPackageScaffolder.generateTestPackageConanfile("mylib", true, true);
        ConanRecipeInfo tpInfo = ConanRecipeParser.parsePython(testPkgPy);
        // self.requires(self.tested_reference_str) is ignored; gtest and benchmark are parsed
        assertEquals(2, tpInfo.requirements().size());
        assertEquals("gtest", tpInfo.requirements().get(0).name());
        assertEquals("benchmark", tpInfo.requirements().get(1).name());

        List<ConanPackageUpdate> updates = ConanUpdateService.evaluateRecipeUpdates(
                null,
                null,
                tpInfo,
                List.of("conancenter"),
                (pkg, _) -> switch (pkg) {
                    case "gtest" -> List.of("1.15.0", "1.16.0");
                    case "benchmark" -> List.of("1.9.0", "1.9.4");
                    default -> List.of();
                });

        assertEquals(2, updates.size());
        assertEquals("gtest", updates.get(0).requirement().name());
        assertEquals("1.16.0", updates.get(0).latestVersion());
        assertEquals(SemVer.ChangeType.MINOR, updates.get(0).changeType());
        assertEquals("benchmark", updates.get(1).requirement().name());
        assertEquals("1.9.4", updates.get(1).latestVersion());
        assertEquals(SemVer.ChangeType.PATCH, updates.get(1).changeType());

        String upgraded = ConanUpdateService.rewriteRecipeVersion(testPkgPy, updates.get(0).requirement(), "1.16.0");
        upgraded = ConanUpdateService.rewriteRecipeVersion(upgraded, updates.get(1).requirement(), "1.9.4");
        assertTrue(upgraded.contains("self.requires(self.tested_reference_str)"));
        assertTrue(upgraded.contains("gtest/1.16.0"));
        assertTrue(upgraded.contains("benchmark/1.9.4"));
    }

    @Test
    void avoidsNestedBuildBuildGeneratorsWhenRecipeDefinesLayout() throws Exception {
        Path tempDir = Files.createTempDirectory("cmt-conan-layout-test");
        try {
            ConanInstallOptions buildOpts = new ConanInstallOptions(
                    "build", "default", "default", "missing", "", ToolchainConfig.defaultConfig());

            // Without layout -> passes --output-folder=build
            assertTrue(buildOpts.toCliArgs(false).contains("--output-folder=build"));
            // With cmake_layout / basic_layout -> omits --output-folder=build to avoid build/build/generators
            assertFalse(buildOpts.toCliArgs(true).stream().anyMatch(a -> a.startsWith("--output-folder=")));
            assertFalse(ConanInstallOptions.shouldPassOutputFolder("./build/", true));
            assertFalse(ConanInstallOptions.shouldPassOutputFolder(".", true));
            assertTrue(ConanInstallOptions.shouldPassOutputFolder("out", true));
            assertTrue(ConanInstallOptions.shouldPassOutputFolder("build", false));

            // Recipe layout detection on disk
            Path withLayoutDir = Files.createDirectory(tempDir.resolve("with-layout"));
            Files.writeString(withLayoutDir.resolve("conanfile.py"), ConanNatureHelper.generateDefaultConanfilePy("demo"));
            assertTrue(ConanRecipeParser.hasRecipeLayout(withLayoutDir));

            Path withoutLayoutDir = Files.createDirectory(tempDir.resolve("no-layout"));
            Files.writeString(withoutLayoutDir.resolve("conanfile.txt"), "[requires]\nfmt/11.0.2\n[generators]\nCMakeDeps\n");
            assertFalse(ConanRecipeParser.hasRecipeLayout(withoutLayoutDir));

            // Toolchain locator prefers build/<buildType>/generators over stale build/build/<buildType>/generators
            Path buildRoot = Files.createDirectory(tempDir.resolve("build"));
            Path staleNested = Files.createDirectories(buildRoot.resolve("build/Debug/generators"))
                    .resolve("conan_toolchain.cmake");
            Path releaseTc = Files.createDirectories(buildRoot.resolve("Release/generators"))
                    .resolve("conan_toolchain.cmake");
            Path debugTc = Files.createDirectories(buildRoot.resolve("Debug/generators"))
                    .resolve("conan_toolchain.cmake");
            Files.writeString(staleNested, "# stale");
            Files.writeString(releaseTc, "# release");
            Files.writeString(debugTc, "# debug");

            assertEquals(debugTc, CMakeNinjaBuildService.locateToolchainFile(buildRoot, "Debug").orElseThrow());
            assertEquals(releaseTc, CMakeNinjaBuildService.locateToolchainFile(buildRoot, "Release").orElseThrow());
        } finally {
            deleteRecursively(tempDir);
        }
    }

    @Test
    void patchesConanNewPlaceholderIncludesForKnownDependenciesAndResolvesTemplateIds() throws Exception {
        Path tempDir = Files.createTempDirectory("cmt-conan-patch-test");
        try {
            String conanNewCpp = """
                    #include <iostream>
                    #include "ar_classic_canif.hpp"
                    #include "fmt.h"

                    void ar_classic_canif(){
                        fmt();
                        std::cout << "Hello\\n";
                    }
                    """;
            Path srcDir = Files.createDirectories(tempDir.resolve("src"));
            Path cppFile = srcDir.resolve("ar_classic_canif.cpp");
            Files.writeString(cppFile, conanNewCpp);

            Path incDir = Files.createDirectories(tempDir.resolve("include"));
            Path hdrFile = incDir.resolve("myhdr.h");
            Files.writeString(hdrFile, "#pragma once\n#include \"fmt.h\"\nvoid myhdr() {\n    fmt();\n}\n");

            int patchedCount = ConanNewTemplate.patchGeneratedSources(
                    tempDir, "ar_classic_canif", "0.1.0", List.of("fmt/11.0.2"));
            assertEquals(2, patchedCount);

            String patchedCpp = Files.readString(cppFile);
            assertFalse(patchedCpp.contains("#include \"fmt.h\""));
            assertTrue(patchedCpp.contains("#include <fmt/core.h>"));
            assertTrue(patchedCpp.contains("fmt::print(\"ar_classic_canif/0.1.0: Hello from fmt!\\n\");"));

            String patchedHdr = Files.readString(hdrFile);
            assertTrue(patchedHdr.contains("#include <fmt/core.h>"));
            assertTrue(patchedHdr.contains("fmt::print("));

            // Template ID lookup used by Eclipse CDT File -> New -> C/C++ Project wizard variants
            assertEquals(ConanNewTemplate.CMAKE_EXE, ConanNewTemplate.fromTemplateId("cmake_exe"));
            assertEquals(ConanNewTemplate.CMAKE_LIB, ConanNewTemplate.fromTemplateId("cmake_lib"));
            assertEquals(ConanNewTemplate.HEADER_LIB, ConanNewTemplate.fromTemplateId("header_lib"));
            assertEquals(ConanNewTemplate.CONANFILE_TXT, ConanNewTemplate.fromTemplateId("conanfile_txt"));
            assertEquals(ConanNewTemplate.CUSTOM, ConanNewTemplate.fromTemplateId("custom"));
            assertEquals(ConanNewTemplate.CMAKE_EXE, ConanNewTemplate.fromTemplateId("unknown_id"));
        } finally {
            deleteRecursively(tempDir);
        }
    }

    @Test
    void parsesEvaluatesAndProposesConanVersionRanges() {
        // Exact, patch, and bounded ranges
        ConanVersionRange exact = ConanVersionRange.parse("11.0.2");
        assertEquals(ConanVersionRange.FormatKind.EXACT, exact.getFormatKind());
        assertTrue(exact.matches("11.0.2"));
        assertFalse(exact.matches("11.0.3"));

        ConanVersionRange patchShort = ConanVersionRange.parse("11.0");
        assertEquals(ConanVersionRange.FormatKind.PATCH_RANGE, patchShort.getFormatKind());
        assertTrue(patchShort.matches("11.0.0"));
        assertTrue(patchShort.matches("11.0.4"));
        assertFalse(patchShort.matches("11.1.0"));

        ConanVersionRange bounded = ConanVersionRange.parse("[<12.0>=11.0]");
        assertEquals(ConanVersionRange.FormatKind.BOUNDED_RANGE, bounded.getFormatKind());
        assertTrue(bounded.matches("11.0.0"));
        assertTrue(bounded.matches("11.2.1"));
        assertFalse(bounded.matches("10.2.1"));
        assertFalse(bounded.matches("12.0.0"));

        // Indication B only: newer in range, no newer outside range
        var evalB = bounded.evaluate(List.of("11.0.2", "11.1.4", "11.2.0"), "11.0.2");
        assertEquals(ConanVersionRange.UpdateIndication.NEW_IN_RANGE, evalB.indication());
        assertEquals("11.2.0", evalB.latestInRange());
        assertTrue(evalB.proposals().stream().anyMatch(p -> "[<12.0>=11.2]".equals(p.versionSpec())));
        assertTrue(evalB.proposals().stream().anyMatch(p -> "11.2".equals(p.versionSpec())));
        assertTrue(evalB.proposals().stream().anyMatch(p -> "11.2.0".equals(p.versionSpec())));

        // Indication A only: installed matches latest in range, newer major outside range
        var evalA = bounded.evaluate(List.of("11.2.0", "12.0.0", "12.1.0"), "11.2.0");
        assertEquals(ConanVersionRange.UpdateIndication.NEW_OUTSIDE_RANGE, evalA.indication());
        assertEquals("12.1.0", evalA.latestOverall());
        assertTrue(evalA.proposals().stream().anyMatch(p -> "[<13.0>=12.1]".equals(p.versionSpec())));

        // Both A and B simultaneously
        var evalBoth = bounded.evaluate(List.of("11.0.2", "11.2.0", "12.1.0"), "11.0.2");
        assertEquals(ConanVersionRange.UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE, evalBoth.indication());
        assertTrue(evalBoth.hasInRangeUpdate());
        assertTrue(evalBoth.hasOutsideRangeRelease());

        // Selection proposals include exact, patch, and bounded range formats
        var selection = ConanVersionRange.buildSelectionProposals("fmt", List.of("11.0.2", "11.1.0", "12.1.0"));
        assertTrue(selection.stream().anyMatch(p -> p.formatKind() == ConanVersionRange.FormatKind.BOUNDED_RANGE));
        assertTrue(selection.stream().anyMatch(p -> p.formatKind() == ConanVersionRange.FormatKind.PATCH_RANGE));
        assertTrue(selection.stream().anyMatch(p -> p.formatKind() == ConanVersionRange.FormatKind.EXACT));
    }

    @Test
    void parsesCatalogGroupsByRepoAndPackageAndSchedulesRefresh() {
        String catalogJson = """
                {
                  "conancenter": {
                    "fmt/11.0.2": {},
                    "fmt/11.2.0": {},
                    "fmt/12.1.0": {},
                    "spdlog/1.14.1": {}
                  },
                  "nexus-prod": {
                    "fmt/11.0.2": {},
                    "my_can_driver/0.2.0": {}
                  }
                }
                """;
        var parsed = ConanPackageCatalogService.parseConan2CatalogJson(catalogJson, "conancenter");
        assertEquals(2, parsed.size());
        assertEquals(List.of("12.1.0", "11.2.0", "11.0.2"), parsed.get("conancenter").get("fmt"));

        var snap = new ConanPackageCatalogService.CatalogSnapshot(1_700_000_000_000L, parsed);
        String serialized = ConanPackageCatalogService.serializeSnapshot(snap);
        var roundTripped = ConanPackageCatalogService.deserializeSnapshot(serialized);
        assertEquals(snap.fetchedAtEpochMs(), roundTripped.fetchedAtEpochMs());
        assertEquals(List.of("12.1.0", "11.2.0", "11.0.2"), roundTripped.getMergedVersionsForPackage("fmt"));
        assertEquals(2, roundTripped.packagesByName().get("fmt").size());

        // Refresh schedule delay calculation (24h default)
        long period24h = 24L * 3_600_000L;
        long now = 1_700_000_000_000L;
        assertEquals(8_000L, ConanPackageCatalogService.computeNextRefreshDelayMs(now, 0L, period24h, 8_000L));
        assertEquals(8_000L, ConanPackageCatalogService.computeNextRefreshDelayMs(now, now - period24h - 1000L, period24h, 8_000L));
        assertEquals(period24h - 3_600_000L, ConanPackageCatalogService.computeNextRefreshDelayMs(now, now - 3_600_000L, period24h, 8_000L));

        // Workspace status evaluation with range requirement
        ConanRequirement rangeReq = ConanRequirement.parseReference("fmt/[<12.0>=11.0]", 10, ConanRequirement.Kind.REQUIRES);
        var usage = new ConanPackageCatalogService.ProjectRequirementUsage(null, null, rangeReq, "11.0.2");
        var status = ConanPackageCatalogService.evaluatePackageWorkspaceStatus(
                roundTripped.getMergedVersionsForPackage("fmt"), List.of(usage));
        assertEquals(ConanVersionRange.UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE, status.indication());
        assertEquals("11.2.0", status.latestInRange());
        assertEquals("12.1.0", status.latestOverall());
    }

    @Test
    void extractsPythonDependencyContextAndEvaluatesRangeUpdatesInConanfilePy() {
        String line = "        self.requires(\"fmt/[<12.0>=11.0]\")";
        int afterSlashCol = line.indexOf('/') + 1;
        var verCtx = ConanContentAssistProcessor.extractPythonDependencyContext(line, 50, afterSlashCol);
        assertNotNull(verCtx);
        assertTrue(verCtx.inVersionStage());
        assertEquals("fmt", verCtx.packageName());
        assertEquals("[<12.0>=11.0]", verCtx.versionSpec());

        int inPkgCol = line.indexOf("fmt") + 2;
        var pkgCtx = ConanContentAssistProcessor.extractPythonDependencyContext(line, 50, inPkgCol);
        assertNotNull(pkgCtx);
        assertFalse(pkgCtx.inVersionStage());
        assertEquals("fm", pkgCtx.packageName());

        var span = ConanQuickAssistProcessor.findDependencyOnLine(line, 100, true);
        assertNotNull(span);
        assertEquals("fmt", span.packageName());
        assertEquals("[<12.0>=11.0]", span.versionSpec());

        // ConanUpdateService evaluates range requirement in conanfile.py and rewrites to updated range
        String py = """
                from conan import ConanFile
                class Demo(ConanFile):
                    def requirements(self):
                        self.requires("fmt/[<12.0>=11.0]")
                """;
        ConanRecipeInfo info = ConanRecipeParser.parsePython(py);
        var updates = ConanUpdateService.evaluateRecipeUpdates(
                null, null, info, List.of("conancenter"),
                (_, _) -> List.of("11.0.2", "11.2.0", "12.1.0"));
        assertEquals(1, updates.size());
        assertEquals(ConanVersionRange.UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE, updates.get(0).indication());
        assertEquals("11.2.0", updates.get(0).latestInRangeVersion());
        assertEquals("12.1.0", updates.get(0).latestVersion());

        String rewritten = ConanUpdateService.rewriteRecipeVersion(py, info.requirements().get(0), "[<13.0>=12.0]");
        assertTrue(rewritten.contains("self.requires(\"fmt/[<13.0>=12.0]\")"));
    }

    @Test
    void doesNotLeakFmtVersionsIntoGtestOrBenchmarkSupport() {
        // Searching a range like "fmt/[<12.0>=11.0]" normalizes to querying all fmt versions ("fmt/*")
        assertEquals("fmt/*", ConanPackageCatalogService.normalizeCatalogQueryPattern("fmt/[<12.0>=11.0]"));
        assertEquals("gtest/*", ConanPackageCatalogService.normalizeCatalogQueryPattern("gtest"));
        assertEquals("fmt", ConanPackageCatalogService.extractBarePackageName("fmt/[<12.0>=11.0]"));

        // Fallback templates for gtest/1.15.0 and benchmark/1.9.0 must derive from their own versions, never fmt (11.0.2 / [<12.0>=11.0])
        List<String[]> gtestTemplates = ConanContentAssistProcessor.buildFallbackFormatTemplates("gtest", "1.15.0");
        assertTrue(gtestTemplates.stream().anyMatch(t -> "gtest/[<2.0>=1.15]".equals(t[0])));
        assertTrue(gtestTemplates.stream().anyMatch(t -> "gtest/1.15".equals(t[0])));
        assertTrue(gtestTemplates.stream().anyMatch(t -> "gtest/1.15.0".equals(t[0])));
        assertFalse(gtestTemplates.stream().anyMatch(t -> t[0].contains("11.0") || t[0].contains("12.0") || t[0].contains("fmt")));

        List<String[]> benchTemplates = ConanContentAssistProcessor.buildFallbackFormatTemplates("benchmark", "1.9.0");
        assertTrue(benchTemplates.stream().anyMatch(t -> "benchmark/[<2.0>=1.9]".equals(t[0])));
        assertTrue(benchTemplates.stream().anyMatch(t -> "benchmark/1.9".equals(t[0])));
        assertTrue(benchTemplates.stream().anyMatch(t -> "benchmark/1.9.0".equals(t[0])));
        assertFalse(benchTemplates.stream().anyMatch(t -> t[0].contains("11.0") || t[0].contains("12.0") || t[0].contains("fmt")));

        // Verify test_package/conanfile.py lines for gtest and benchmark extract the exact package names
        String gtestLine = "        self.requires(\"gtest/1.15.0\")";
        var gtestCtx = ConanContentAssistProcessor.extractPythonDependencyContext(gtestLine, 0, gtestLine.indexOf('/') + 1);
        assertNotNull(gtestCtx);
        assertEquals("gtest", gtestCtx.packageName());
        assertEquals("1.15.0", gtestCtx.versionSpec());

        String benchLine = "        self.requires(\"benchmark/1.9.0\")";
        var benchCtx = ConanContentAssistProcessor.extractPythonDependencyContext(benchLine, 0, benchLine.indexOf('/') + 1);
        assertNotNull(benchCtx);
        assertEquals("benchmark", benchCtx.packageName());
        assertEquals("1.9.0", benchCtx.versionSpec());

        // Full repository catalog retains both workspace-used and non-workspace packages plus empty configured remotes
        String fullSnapJson = """
                {
                  "fetchedAtEpochMs": 1797495295671,
                  "repositories": {
                    "conancenter": {
                      "7zip": ["26.06", "25.01"],
                      "abseil": ["20240116.2"],
                      "fmt": ["12.1.0", "11.0.2"]
                    },
                    "local-conan": {}
                  }
                }
                """;
        var fullSnap = ConanPackageCatalogService.deserializeSnapshot(fullSnapJson);
        assertEquals(2, fullSnap.packagesByRepository().size());
        assertEquals(3, fullSnap.packagesByRepository().get("conancenter").size());
        assertTrue(fullSnap.packagesByRepository().containsKey("local-conan"));
        var unusedStatus = ConanPackageCatalogService.evaluatePackageWorkspaceStatus(
                fullSnap.getMergedVersionsForPackage("7zip"), List.of());
        assertFalse(unusedStatus.isUsedInWorkspace());
        assertEquals("26.06", unusedStatus.latestOverall());
    }

    @Test
    void parsesPersistsAndScansPackageDescriptionsAndMetadata() throws Exception {
        String inspectJson = """
                {
                  "name": "fmt",
                  "description": "A safe and fast alternative to printf and IOStreams.",
                  "license": "MIT",
                  "homepage": "https://github.com/fmtlib/fmt",
                  "url": "https://github.com/conan-io/conan-center-index",
                  "package_type": "library",
                  "topics": ["format", "iostream", "printf"]
                }
                """;
        var fromInspect = ConanPackageCatalogService.parseConanInspectJson(inspectJson);
        assertEquals("A safe and fast alternative to printf and IOStreams.", fromInspect.description());
        assertEquals("MIT", fromInspect.license());
        assertEquals("https://github.com/fmtlib/fmt", fromInspect.homepage());
        assertEquals("library", fromInspect.packageType());
        assertEquals(List.of("format", "iostream", "printf"), fromInspect.topics());

        String multilinePy = """
                from conan import ConanFile
                class SpdlogConan(ConanFile):
                    name = "spdlog"
                    description = (
                        "Fast C++ logging library "
                        "with fmt support."
                    )
                    license = "MIT"
                    homepage = "https://github.com/gabime/spdlog"
                    package_type = "library"
                    topics = ("logging", "header-only")
                """;
        var fromPy = ConanPackageCatalogService.parseConanfilePyMetadata(multilinePy);
        assertEquals("Fast C++ logging library with fmt support.", fromPy.description());
        assertEquals("MIT", fromPy.license());
        assertEquals("https://github.com/gabime/spdlog", fromPy.homepage());
        assertEquals(List.of("logging", "header-only"), fromPy.topics());

        // Local cache scan + snapshot metadata serialization round-trip
        Path tempConanHome = Files.createTempDirectory("cmt-conan-meta-test");
        try {
            Path recipeDir = Files.createDirectories(tempConanHome.resolve("p/spdlog123/e"));
            Files.writeString(recipeDir.resolve("conanfile.py"), multilinePy);

            Map<String, ConanPackageCatalogService.PackageMetadata> scanned = new java.util.LinkedHashMap<>();
            ConanPackageCatalogService.scanLocalCacheMetadata(tempConanHome, scanned);
            assertTrue(scanned.containsKey("spdlog"));
            assertEquals("Fast C++ logging library with fmt support.", scanned.get("spdlog").description());

            var snap = new ConanPackageCatalogService.CatalogSnapshot(
                    1_700_000_000_000L,
                    Map.of("conancenter", Map.of("spdlog", List.of("1.14.1"))),
                    scanned);
            String json = ConanPackageCatalogService.serializeSnapshot(snap);
            var roundTripped = ConanPackageCatalogService.deserializeSnapshot(json);
            assertEquals("Fast C++ logging library with fmt support.",
                    roundTripped.getMetadata("spdlog").description());
            assertEquals("MIT", roundTripped.getMetadata("spdlog").license());
            assertEquals(List.of("logging", "header-only"), roundTripped.getMetadata("spdlog").topics());
        } finally {
            deleteRecursively(tempConanHome);
        }
    }

    @Test
    void determinesBuildPlanForWorkspaceProjectAndAutoBuilds() {
        // Explicit Workspace Build (Ctrl-B) / Project Build (INCREMENTAL_BUILD) with EMPTY delta:
        // conanfile.py with def build(self) in CONAN_BUILD mode always runs `conan build .`
        var pyEmptyDelta = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, true, ConanBuildMode.CONAN_BUILD,
                false, false, false,
                true, true, true, true, false);
        assertTrue(pyEmptyDelta.runConanBuild());
        assertFalse(pyEmptyDelta.runConanInstall());
        assertFalse(pyEmptyDelta.runCmakeBuild());

        // conanfile.py WITHOUT def build(self) + CMakeLists.txt falls back to install + CMake/Ninja
        var consumerPyNoToolchain = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, true, ConanBuildMode.CONAN_BUILD,
                false, false, false,
                true, false, true, false, false);
        assertFalse(consumerPyNoToolchain.runConanBuild());
        assertTrue(consumerPyNoToolchain.runConanInstall());
        assertTrue(consumerPyNoToolchain.runCmakeBuild());

        // conanfile.txt with toolchain already present and empty delta: fast CMake/Ninja build, never no-op
        var txtEmptyDeltaReady = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, true, ConanBuildMode.CONAN_BUILD,
                false, false, false,
                false, false, true, true, false);
        assertFalse(txtEmptyDeltaReady.runConanBuild());
        assertFalse(txtEmptyDeltaReady.runConanInstall());
        assertTrue(txtEmptyDeltaReady.runCmakeBuild());

        // conanfile.txt with previous error markers and empty delta: re-runs install + CMake/Ninja
        var txtRetryAfterError = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, true, ConanBuildMode.CMAKE_NINJA,
                false, false, false,
                false, false, true, true, true);
        assertTrue(txtRetryAfterError.runConanInstall());
        assertTrue(txtRetryAfterError.runCmakeBuild());

        // conanfile.txt when CMake build is disabled: still runs conan install on Ctrl-B / Build Project
        var txtInstallOnly = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, false, ConanBuildMode.CMAKE_NINJA,
                false, false, false,
                false, false, true, true, false);
        assertTrue(txtInstallOnly.runConanInstall());
        assertFalse(txtInstallOnly.runCmakeBuild());

        // Non-CMake conanfile.py (e.g. Meson/Autotools/Bazel) in CMAKE_NINJA mode falls back to `conan build .`
        var mesonRecipe = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.INCREMENTAL_BUILD,
                true, true, ConanBuildMode.CMAKE_NINJA,
                false, false, false,
                true, true, false, false, false);
        assertTrue(mesonRecipe.runConanBuild());

        // AUTO_BUILD with empty delta (e.g. edit in another project) must be a no-op
        var autoEmpty = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.AUTO_BUILD,
                true, true, ConanBuildMode.CONAN_BUILD,
                false, false, false,
                true, true, true, true, false);
        assertTrue(autoEmpty.isNoOp());

        // AUTO_BUILD with autoInstall=false must be a no-op even when recipe changes
        var autoDisabled = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.AUTO_BUILD,
                false, true, ConanBuildMode.CONAN_BUILD,
                true, true, false,
                true, true, true, true, false);
        assertTrue(autoDisabled.isNoOp());

        // AUTO_BUILD with C++ source change triggers `conan build .` in CONAN_BUILD mode
        var autoSourceEdit = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.AUTO_BUILD,
                true, true, ConanBuildMode.CONAN_BUILD,
                true, false, true,
                true, true, true, true, false);
        assertTrue(autoSourceEdit.runConanBuild());

        // FULL_BUILD (e.g. after Clean) always triggers full install + CMake or `conan build .`
        var fullCmake = ConanIncrementalBuilder.determineBuildPlan(
                IncrementalProjectBuilder.FULL_BUILD,
                false, true, ConanBuildMode.CMAKE_NINJA,
                false, false, false,
                true, true, true, true, false);
        assertFalse(fullCmake.runConanBuild());
        assertTrue(fullCmake.runConanInstall());
        assertTrue(fullCmake.runCmakeBuild());
    }

    @Test
    void buildsConanBuildArgsDetectsBuildMethodAndValidatesCleanDirectory() throws Exception {
        String withBuild = """
                from conan import ConanFile
                from conan.tools.cmake import CMake, cmake_layout
                class Demo(ConanFile):
                    def layout(self):
                        cmake_layout(self)
                    def build(self):
                        CMake(self).build()
                """;
        String commentedBuild = """
                from conan import ConanFile
                class Demo(ConanFile):
                    # def build(self):
                    pass
                """;
        assertTrue(ConanRecipeParser.hasBuildMethod(withBuild));
        assertFalse(ConanRecipeParser.hasBuildMethod(commentedBuild));

        Path tempProj = Files.createTempDirectory("cmt-conan-build-args");
        try {
            Files.writeString(tempProj.resolve("conanfile.py"), withBuild);
            assertTrue(ConanRecipeParser.hasBuildMethod(tempProj));

            ConanInstallOptions defaultOut = new ConanInstallOptions("build", "default", "default", "missing", "");
            List<String> layoutArgs = ConanCliService.buildConanBuildArgs(tempProj, defaultOut);
            assertEquals("build", layoutArgs.get(0));
            assertEquals(".", layoutArgs.get(1));
            assertFalse(layoutArgs.stream().anyMatch(a -> a.startsWith("--output-folder=")));

            ConanInstallOptions customOut = new ConanInstallOptions("out/linux", "default", "default", "missing", "");
            List<String> customArgs = ConanCliService.buildConanBuildArgs(tempProj, customOut);
            assertTrue(customArgs.contains("--output-folder=out/linux"));

            // Safe clean directory resolution
            assertEquals(tempProj.toAbsolutePath().normalize().resolve("build"),
                    ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, "build").orElseThrow());
            assertEquals(tempProj.toAbsolutePath().normalize().resolve("out/debug"),
                    ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, "./out/debug/").orElseThrow());
            assertTrue(ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, ".").isEmpty());
            assertTrue(ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, "").isEmpty());
            assertTrue(ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, "../escape").isEmpty());
            assertTrue(ConanIncrementalBuilder.resolveCleanableBuildDirectory(tempProj, "/tmp/other").isEmpty());
        } finally {
            deleteRecursively(tempProj);
        }
    }

    @Test
    void mergesConsecutiveGTestAndBenchmarkRunsAndPersistsAcrossRestart() throws Exception {
        Path stateDir = Files.createTempDirectory("cmt-conan-test-results");
        try {
            ConanTestResultsStore store = new ConanTestResultsStore(stateDir);

            ConanTestRunSummary gtestRun1 = new ConanTestRunSummary(
                    "ar_classic_canif",
                    "GTest / GMock (*)",
                    0,
                    List.of(
                            new ConanTestCaseResult("CanIfSuite", "TransmitOk",
                                    ConanTestCaseResult.Status.PASSED, 4, "", "", 0),
                            new ConanTestCaseResult("CanIfSuite", "InvalidPdu",
                                    ConanTestCaseResult.Status.FAILED, 2, "Expected E_NOT_OK", "test_canif.cpp", 42)),
                    List.of(),
                    "raw gtest");
            ProjectTestResults afterGTest = store.recordRun(gtestRun1, true, false, 1_700_000_001_000L);
            assertEquals(2, afterGTest.testCases().size());
            assertTrue(afterGTest.benchmarks().isEmpty());

            // Running Google Benchmark next must NOT wipe out GTest results
            ConanTestRunSummary benchRun = new ConanTestRunSummary(
                    "ar_classic_canif",
                    "Google Benchmark (.)",
                    0,
                    List.of(),
                    List.of(new ConanBenchmarkResult("BM_CanIf_Tx", 100000, 12.5, 11.8, "ns", 80_000_000.0, 640_000_000.0)),
                    "raw bench");
            ProjectTestResults afterBench = store.recordRun(benchRun, false, true, 1_700_000_002_000L);
            assertEquals(2, afterBench.testCases().size());
            assertEquals(1, afterBench.benchmarks().size());
            assertEquals(1_700_000_001_000L, afterBench.lastTestRunEpochMs());
            assertEquals(1_700_000_002_000L, afterBench.lastBenchmarkRunEpochMs());

            // Running GTest again must update tests while keeping benchmarks intact
            ConanTestRunSummary gtestRun2 = new ConanTestRunSummary(
                    "ar_classic_canif",
                    "GTest / GMock (*)",
                    0,
                    List.of(new ConanTestCaseResult("CanIfSuite", "TransmitOk",
                            ConanTestCaseResult.Status.PASSED, 3, "", "", 0)),
                    List.of(),
                    "raw gtest 2");
            ProjectTestResults afterGTest2 = store.recordRun(gtestRun2, true, false, 1_700_000_003_000L);
            assertEquals(1, afterGTest2.testCases().size());
            assertEquals(1, afterGTest2.benchmarks().size());
            assertEquals(1_700_000_003_000L, afterGTest2.lastTestRunEpochMs());
            assertEquals(1_700_000_002_000L, afterGTest2.lastBenchmarkRunEpochMs());

            // Simulate Eclipse restart by creating a brand-new store pointing to the same workspace state dir
            ConanTestResultsStore reloaded = new ConanTestResultsStore(stateDir);
            assertEquals("ar_classic_canif", reloaded.getLastActiveProject());
            ProjectTestResults restored = reloaded.getResults("ar_classic_canif").orElseThrow();
            assertEquals(1, restored.testCases().size());
            assertEquals("TransmitOk", restored.testCases().get(0).testName());
            assertEquals(1, restored.benchmarks().size());
            assertEquals("BM_CanIf_Tx", restored.benchmarks().get(0).name());
            assertEquals(12.5, restored.benchmarks().get(0).realTime(), 0.001);
            assertEquals(1_700_000_003_000L, restored.lastTestRunEpochMs());
            assertEquals(1_700_000_002_000L, restored.lastBenchmarkRunEpochMs());

            reloaded.clearProjectResults("ar_classic_canif");
            assertTrue(new ConanTestResultsStore(stateDir).getResults("ar_classic_canif").isEmpty());
        } finally {
            deleteRecursively(stateDir);
        }
    }

    @Test
    void buildsAllProjectsTestAndBenchmarkReportAndClearsAll() throws Exception {
        Path stateDir = Files.createTempDirectory("cmt-conan-workspace-report");
        try {
            ConanTestResultsStore store = new ConanTestResultsStore(stateDir);

            store.recordRun(new ConanTestRunSummary(
                    "proj_alpha",
                    "GTest / GMock (*)",
                    0,
                    List.of(
                            new ConanTestCaseResult("AlphaSuite", "Case1",
                                    ConanTestCaseResult.Status.PASSED, 5, "", "", 0),
                            new ConanTestCaseResult("AlphaSuite", "Case2",
                                    ConanTestCaseResult.Status.PASSED, 3, "", "", 0)),
                    List.of(),
                    ""), true, false, 1_700_000_010_000L);
            store.recordRun(new ConanTestRunSummary(
                    "proj_alpha",
                    "Google Benchmark (.)",
                    0,
                    List.of(),
                    List.of(new ConanBenchmarkResult("BM_Alpha", 50000, 10.0, 9.5, "ns", 1_000_000.0, 0.0)),
                    ""), false, true, 1_700_000_020_000L);

            store.recordRun(new ConanTestRunSummary(
                    "proj_beta",
                    "GTest / GMock (*)",
                    1,
                    List.of(
                            new ConanTestCaseResult("BetaSuite", "InitOk",
                                    ConanTestCaseResult.Status.PASSED, 2, "", "", 0),
                            new ConanTestCaseResult("BetaSuite", "CheckBounds",
                                    ConanTestCaseResult.Status.FAILED, 4, "Expected 42", "beta_test.cpp", 19),
                            new ConanTestCaseResult("BetaSuite", "OptionalHardware",
                                    ConanTestCaseResult.Status.SKIPPED, 0, "", "", 0)),
                    List.of(),
                    ""), true, false, 1_700_000_030_000L);

            WorkspaceTestReport report = WorkspaceTestReport.build(
                    List.of("proj_alpha", "proj_beta", "proj_gamma"),
                    store.getAllResults());

            assertEquals(3, report.totalProjects());
            assertEquals(2, report.projectsWithResults());
            assertEquals(1, report.projectsPassing());
            assertEquals(1, report.projectsFailing());
            assertEquals(1, report.projectsNotRun());
            assertEquals(WorkspaceTestReport.OverallStatus.FAIL, report.overallStatus());

            assertEquals(5L, report.totalTests());
            assertEquals(3L, report.passedTests());
            assertEquals(1L, report.failedTests());
            assertEquals(1L, report.skippedTests());
            assertEquals(1, report.totalBenchmarks());
            assertEquals(5, report.allTestCases().size());
            assertEquals(1, report.allBenchmarks().size());

            assertEquals(WorkspaceTestReport.OverallStatus.PASS, report.projects().get(0).overallStatus());
            assertEquals(WorkspaceTestReport.OverallStatus.FAIL, report.projects().get(1).overallStatus());
            assertEquals(WorkspaceTestReport.OverallStatus.NOT_RUN, report.projects().get(2).overallStatus());

            String summary = report.formatSummaryLine();
            assertTrue(summary.contains("2/3 run"));
            assertTrue(summary.contains("1 pass, 1 fail"));
            assertTrue(summary.contains("Tests: [FAIL] 5 total (3 passed, 1 failed, 1 skipped)"));
            assertTrue(summary.contains("Benchmarks: [PASS] 1"));

            String md = report.formatMarkdownReport();
            assertTrue(md.contains("| proj_alpha | PASS |"));
            assertTrue(md.contains("| proj_beta | FAIL |"));
            assertTrue(md.contains("| proj_gamma | NOT RUN |"));
            assertTrue(md.contains("## Failed Tests (1)"));
            assertTrue(md.contains("BetaSuite.CheckBounds"));

            store.clearAllResults();
            ConanTestResultsStore reloaded = new ConanTestResultsStore(stateDir);
            assertTrue(reloaded.getAllResults().isEmpty());
            assertEquals("", reloaded.getLastActiveProject());
        } finally {
            deleteRecursively(stateDir);
        }
    }

    @Test
    void incrementsConanfilePyPatchVersionAndPreventsSelfTriggeredAutoBuildLoop() throws Exception {
        // Mode parsing & trigger flags
        assertFalse(ConanVersionBumpMode.OFF.shouldBumpOnBuild());
        assertFalse(ConanVersionBumpMode.OFF.shouldBumpOnConanCreate());
        assertTrue(ConanVersionBumpMode.ON_BUILD.shouldBumpOnBuild());
        assertFalse(ConanVersionBumpMode.ON_BUILD.shouldBumpOnConanCreate());
        assertFalse(ConanVersionBumpMode.ON_CONAN_CREATE.shouldBumpOnBuild());
        assertTrue(ConanVersionBumpMode.ON_CONAN_CREATE.shouldBumpOnConanCreate());
        assertTrue(ConanVersionBumpMode.ON_BUILD_AND_CREATE.shouldBumpOnBuild());
        assertTrue(ConanVersionBumpMode.ON_BUILD_AND_CREATE.shouldBumpOnConanCreate());
        assertEquals(ConanVersionBumpMode.ON_CONAN_CREATE,
                ConanVersionBumpMode.fromString(ConanVersionBumpMode.ON_CONAN_CREATE.getDisplayName()));
        assertEquals(ConanVersionBumpMode.ON_BUILD, ConanVersionBumpMode.fromString("on_build"));
        assertEquals(ConanVersionBumpMode.OFF, ConanVersionBumpMode.fromString("unknown"));

        // Version string patch increments
        assertEquals("0.1.1", ConanRecipeVersionBumper.incrementPatchVersion("0.1.0").orElseThrow());
        assertEquals("1.2.10", ConanRecipeVersionBumper.incrementPatchVersion("1.2.9").orElseThrow());
        assertEquals("1.2.1", ConanRecipeVersionBumper.incrementPatchVersion("1.2").orElseThrow());
        assertEquals("2.0.1-rc.1", ConanRecipeVersionBumper.incrementPatchVersion("2.0.0-rc.1").orElseThrow());
        assertEquals("3.4.6+build", ConanRecipeVersionBumper.incrementPatchVersion("3.4.5+build").orElseThrow());
        assertTrue(ConanRecipeVersionBumper.incrementPatchVersion("cci.20240101").isEmpty());
        assertTrue(ConanRecipeVersionBumper.incrementPatchVersion("[>=1.0 <2.0]").isEmpty());

        // Preserves comments, quote style, and CRLF line endings; ignores commented version line
        String py = "from conan import ConanFile\r\n"
                + "class DemoConan(ConanFile):\r\n"
                + "    # version = '9.9.9'\r\n"
                + "    name = 'demo'\r\n"
                + "    version = '0.1.0'  # keep comment\r\n";
        var bumped = ConanRecipeVersionBumper.bumpConanfilePyContent(py).orElseThrow();
        assertEquals("0.1.0", bumped.previousVersion());
        assertEquals("0.1.1", bumped.newVersion());
        assertTrue(bumped.updatedContent().contains("# version = '9.9.9'\r\n"));
        assertTrue(bumped.updatedContent().contains("    version = '0.1.1'  # keep comment\r\n"));

        // Fallback to self.version = "..." in set_version()
        String selfVerPy = """
                from conan import ConanFile
                class DynamicDemo(ConanFile):
                    name = "dyn"
                    def set_version(self):
                        self.version = "1.4.2"
                """;
        var selfBumped = ConanRecipeVersionBumper.bumpConanfilePyContent(selfVerPy).orElseThrow();
        assertEquals("1.4.3", selfBumped.newVersion());
        assertTrue(selfBumped.updatedContent().contains("self.version = \"1.4.3\""));

        // Package ref update for upload after conan create bump
        assertEquals("demo/0.1.1", ConanRecipeVersionBumper.updatePackageReferenceVersion("demo/0.1.0", bumped));
        assertEquals("demo/0.1.1@team/dev",
                ConanRecipeVersionBumper.updatePackageReferenceVersion("demo/0.1.0@team/dev", bumped));
        assertEquals("demo/2.0.0", ConanRecipeVersionBumper.updatePackageReferenceVersion("demo/2.0.0", bumped));

        // File bump + auto-build loop prevention marker
        Path tempDir = Files.createTempDirectory("cmt-conan-version-bump");
        try {
            Path recipe = tempDir.resolve("conanfile.py");
            Files.writeString(recipe, "from conan import ConanFile\nclass X(ConanFile):\n    version = \"0.1.0\"\n");
            var fileBump = ConanRecipeVersionBumper.bumpFilePatchVersion(recipe).orElseThrow();
            assertEquals("0.1.1", fileBump.newVersion());
            assertTrue(Files.readString(recipe).contains("version = \"0.1.1\""));

            // First check consumes the auto-bump marker (prevents self-triggered AUTO_BUILD loop)
            assertTrue(ConanRecipeVersionBumper.consumeIfMatchesLastAutoBump(recipe));
            assertFalse(ConanRecipeVersionBumper.consumeIfMatchesLastAutoBump(recipe));

            // Manual edit after an auto-bump must NOT be suppressed
            var secondBump = ConanRecipeVersionBumper.bumpFilePatchVersion(recipe).orElseThrow();
            assertEquals("0.1.2", secondBump.newVersion());
            Files.writeString(recipe, Files.readString(recipe) + "    # user edit\n");
            assertFalse(ConanRecipeVersionBumper.consumeIfMatchesLastAutoBump(recipe));
        } finally {
            deleteRecursively(tempDir);
        }
    }

    @Test
    void resolvesOwnPackageRecipeFromCachePathAndConanHomeWithoutConsumerConfusion() throws Exception {
        Path tempConanHome = Files.createTempDirectory("cmt-conan-recipe-resolve");
        try {
            // Simulate Conan 2 cache: ar_classic_driver_if/0.1.0 (which requires gtest/1.18.0) and gtest/1.18.0
            Path driverExport = Files.createDirectories(tempConanHome.resolve("p/ar_cl111/e"));
            Path driverRecipe = driverExport.resolve("conanfile.py");
            Files.writeString(driverRecipe, """
                    from conan import ConanFile
                    class ArClassicDriverIfConan(ConanFile):
                        name = "ar_classic_driver_if"
                        version = "0.1.0"
                        def build_requirements(self):
                            self.test_requires("gtest/1.18.0")
                    """);

            Path gtestExport = Files.createDirectories(tempConanHome.resolve("p/gtest222/e"));
            Path gtestRecipe = gtestExport.resolve("conanfile.py");
            Files.writeString(gtestRecipe, """
                    from conan import ConanFile
                    class GTestConan(ConanFile):
                        name = "gtest"
                        version = "1.18.0"
                    """);

            Path txtExport = Files.createDirectories(tempConanHome.resolve("p/txtonly/e"));
            Path txtRecipe = txtExport.resolve("conanfile.txt");
            Files.writeString(txtRecipe, "[requires]\nfmt/11.0.2\n");

            // extractRecipePathFromCacheOutput handles export directories (py/txt) and direct file paths
            assertEquals(driverRecipe, ConanPackageCatalogService.extractRecipePathFromCacheOutput(
                    "\n" + driverExport.toString() + "\n").orElseThrow());
            assertEquals(gtestRecipe, ConanPackageCatalogService.extractRecipePathFromCacheOutput(
                    gtestRecipe.toString()).orElseThrow());
            assertEquals(txtRecipe, ConanPackageCatalogService.extractRecipePathFromCacheOutput(
                    txtExport.toString()).orElseThrow());
            assertTrue(ConanPackageCatalogService.extractRecipePathFromCacheOutput("not/a/real/path").isEmpty());

            // findCachedRecipeInConanHome returns the exact requested package+version, never a consumer
            assertEquals(driverRecipe, ConanPackageCatalogService.findCachedRecipeInConanHome(
                    tempConanHome, "ar_classic_driver_if", "0.1.0").orElseThrow());
            assertEquals(gtestRecipe, ConanPackageCatalogService.findCachedRecipeInConanHome(
                    tempConanHome, "gtest", "1.18.0").orElseThrow());
            assertTrue(ConanPackageCatalogService.findCachedRecipeInConanHome(
                    tempConanHome, "gtest", "1.15.0").isEmpty());
        } finally {
            deleteRecursively(tempConanHome);
        }
    }

    @Test
    void deduplicatesRemoteVersionQueriesAcrossMultipleProjectsDuringUpdateCheck() {
        ConanRecipeInfo proj1 = ConanRecipeParser.parseTxt("[requires]\nfmt/11.0.2\ngtest/1.15.0\nbenchmark/1.9.0\n");
        ConanRecipeInfo proj2 = ConanRecipeParser.parseTxt("[requires]\nfmt/11.0.2\nar_classic_canif_config/0.1.0\ngtest/1.15.0\nbenchmark/1.9.0\n");
        ConanRecipeInfo proj3 = ConanRecipeParser.parseTxt("[requires]\nfmt/11.0.2\ngtest/1.15.0\nbenchmark/1.9.0\n");

        Map<String, Integer> callCounts = new java.util.LinkedHashMap<>();
        var cachedLookup = ConanUpdateService.memoizeVersionLookup((pkg, remote) -> {
            callCounts.merge(pkg + "@" + remote, 1, Integer::sum);
            if ("conancenter".equals(remote)) {
                return switch (pkg) {
                    case "fmt" -> List.of("11.0.2", "12.2.1");
                    case "gtest" -> List.of("1.15.0", "1.18.0");
                    case "benchmark" -> List.of("1.9.0", "1.10.0");
                    default -> List.of();
                };
            }
            return List.of();
        });

        List<String> remotes = List.of("conancenter", "local-conan");
        List<ConanPackageUpdate> allUpdates = new java.util.ArrayList<>();
        allUpdates.addAll(ConanUpdateService.evaluateRecipeUpdates(null, null, proj1, remotes, cachedLookup));
        allUpdates.addAll(ConanUpdateService.evaluateRecipeUpdates(null, null, proj2, remotes, cachedLookup));
        allUpdates.addAll(ConanUpdateService.evaluateRecipeUpdates(null, null, proj3, remotes, cachedLookup));

        // 3 projects * 3 updatable packages = 9 updates reported, but only 4 packages * 2 remotes = 8 unique queries!
        assertEquals(9, allUpdates.size());
        assertEquals(8, callCounts.size());
        for (Map.Entry<String, Integer> entry : callCounts.entrySet()) {
            assertEquals(1, entry.getValue(), "Expected exactly 1 remote query for " + entry.getKey());
        }

        // Reusing an already-collected CatalogSnapshot makes ZERO remote calls (even for empty remotes)
        var collectedSnap = new ConanPackageCatalogService.CatalogSnapshot(
                1_700_000_000_000L,
                Map.of(
                        "conancenter", Map.of(
                                "fmt", List.of("12.2.1", "11.0.2"),
                                "gtest", List.of("1.18.0", "1.15.0"),
                                "benchmark", List.of("1.10.0", "1.9.0")),
                        "local-conan", Map.of()));
        Map<String, List<String>> persistentCache = new java.util.HashMap<>();
        int[] remoteHits = { 0 };
        var fromCatalogLookup = ConanUpdateService.buildCachedVersionLookup(
                collectedSnap, persistentCache, false,
                (_, _) -> {
                    remoteHits[0]++;
                    return List.of();
                });
        List<ConanPackageUpdate> cachedUpdates = ConanUpdateService.evaluateRecipeUpdates(
                null, null, proj1, remotes, fromCatalogLookup);
        assertEquals(3, cachedUpdates.size());
        assertEquals(0, remoteHits[0], "Collected catalog snapshot must satisfy update check with 0 remote calls");

        // Without catalog snapshot, first check queries once per (pkg, remote); second check makes 0 remote calls
        int[] coldHits = { 0 };
        var firstRunLookup = ConanUpdateService.buildCachedVersionLookup(
                ConanPackageCatalogService.CatalogSnapshot.empty(), persistentCache, false,
                (pkg, remote) -> {
                    coldHits[0]++;
                    return "conancenter".equals(remote) && "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of();
                });
        assertEquals(1, ConanUpdateService.evaluateRecipeUpdates(null, null, proj1, remotes, firstRunLookup).size());
        assertEquals(6, coldHits[0]);

        var secondRunLookup = ConanUpdateService.buildCachedVersionLookup(
                ConanPackageCatalogService.CatalogSnapshot.empty(), persistentCache, false,
                (_, _) -> {
                    coldHits[0]++;
                    return List.of();
                });
        assertEquals(1, ConanUpdateService.evaluateRecipeUpdates(null, null, proj1, remotes, secondRunLookup).size());
        assertEquals(6, coldHits[0], "Second check must reuse cached results without re-querying remotes");

        // Forced refresh re-queries each unique (pkg, remote) once and refreshes the cache
        int[] forceHits = { 0 };
        var forcedLookup = ConanUpdateService.buildCachedVersionLookup(
                collectedSnap, persistentCache, true,
                (pkg, remote) -> {
                    forceHits[0]++;
                    return "conancenter".equals(remote) && "fmt".equals(pkg) ? List.of("11.0.2", "12.3.0") : List.of();
                });
        List<ConanPackageUpdate> forcedUpdates = ConanUpdateService.evaluateRecipeUpdates(
                null, null, proj1, remotes, forcedLookup);
        assertEquals(1, forcedUpdates.size());
        assertEquals("12.3.0", forcedUpdates.get(0).latestVersion());
        assertEquals(6, forceHits[0]);

        // When fmt/12.2.1 is already installed in Local Cache, fmt/[<13.0>=12.2] reports UP_TO_DATE (no spurious patch update)
        ConanRecipeInfo rangeRecipe = ConanRecipeParser.parseTxt("[requires]\nfmt/[<13.0>=12.2]\n");
        List<ConanPackageUpdate> withInstalled1221 = ConanUpdateService.evaluateRecipeUpdates(
                null, null, rangeRecipe, List.of("conancenter"),
                (_, _) -> List.of("12.2.0", "12.2.1"),
                req -> ConanPackageCatalogService.resolveInstalledVersionForRequirement(req, List.of("11.0.2", "12.2.1")));
        assertTrue(withInstalled1221.isEmpty(), "fmt/[<13.0>=12.2] with 12.2.1 installed locally must be up to date");

        // When a newer in-range patch (12.2.2) appears on remote while 12.2.1 is installed, it DOES report NEW_IN_RANGE
        List<ConanPackageUpdate> withNewer1222 = ConanUpdateService.evaluateRecipeUpdates(
                null, null, rangeRecipe, List.of("conancenter"),
                (_, _) -> List.of("12.2.0", "12.2.1", "12.2.2"),
                req -> ConanPackageCatalogService.resolveInstalledVersionForRequirement(req, List.of("12.2.1")));
        assertEquals(1, withNewer1222.size());
        assertEquals("12.2.2", withNewer1222.get(0).latestInRangeVersion());
        assertEquals(ConanVersionRange.UpdateIndication.NEW_IN_RANGE, withNewer1222.get(0).indication());
    }

    @Test
    void serializesAndAppliesNewProjectDefaultKeyValuePropertiesToTemplates() throws Exception {
        Map<String, String> configured = new java.util.LinkedHashMap<>();
        configured.put("license", "MIT");
        configured.put("author", "Dimitar Peikov <dimitar.peikov@gmail.com>");
        configured.put("version", "0.1.0");
        configured.put("url", "https://github.com/dpeikov/${name}");
        configured.put("topics", "autosar, can, cpp");
        configured.put("homepage", "https://example.org/${projectName}");
        configured.put("custom_meta", "value_1");
        configured.put("description", ""); // blank should NOT overwrite existing placeholder

        String json = ConanNewProjectDefaults.serialize(configured);
        Map<String, String> roundTripped = ConanNewProjectDefaults.deserialize(json);
        assertEquals(configured, roundTripped);

        Map<String, String> effective = ConanNewProjectDefaults.resolveEffectiveProperties(
                roundTripped, Map.of("custom_meta", "override_2"), "ar_classic_canif", "AR-Classic-CanIf", "0.2.0");
        assertEquals("0.2.0", effective.get("version"));
        assertEquals("MIT", effective.get("license"));
        assertEquals("Dimitar Peikov <dimitar.peikov@gmail.com>", effective.get("author"));
        assertEquals("https://github.com/dpeikov/ar_classic_canif", effective.get("url"));
        assertEquals("https://example.org/AR-Classic-CanIf", effective.get("homepage"));
        assertEquals("override_2", effective.get("custom_meta"));
        assertFalse(effective.containsKey("description"));

        String conanNewGenerated = """
                from conan import ConanFile
                from conan.tools.cmake import CMake


                class ar_classic_canifRecipe(ConanFile):
                    name = "ar_classic_canif"
                    version = "0.1.0"
                    package_type = "library"

                    # Optional metadata
                    license = "<Put the package license here>"
                    author = "<Put your name here> <And your email here>"
                    url = "<Package recipe repository url here, for issues about the package>"
                    description = "<Description of ar_classic_canif package here>"
                    topics = ("<Put some tag here>", "<here>", "<and here>")

                    def source(self):
                        url = "https://internal.example/keep-method-local"
                """;

        String applied = ConanNewProjectDefaults.applyToConanfilePy(
                conanNewGenerated, effective, "ar_classic_canif", "AR-Classic-CanIf", java.util.Set.of("name"));
        assertTrue(applied.contains("    version = \"0.2.0\""));
        assertTrue(applied.contains("    license = \"MIT\""));
        assertTrue(applied.contains("    author = \"Dimitar Peikov <dimitar.peikov@gmail.com>\""));
        assertTrue(applied.contains("    url = \"https://github.com/dpeikov/ar_classic_canif\""));
        assertTrue(applied.contains("    topics = (\"autosar\", \"can\", \"cpp\")"));
        assertTrue(applied.contains("    homepage = \"https://example.org/AR-Classic-CanIf\""));
        assertTrue(applied.contains("    custom_meta = \"override_2\""));
        assertTrue(applied.contains("    description = \"<Description of ar_classic_canif package here>\""));
        assertTrue(applied.contains("        url = \"https://internal.example/keep-method-local\""));

        // Explicit ${key} and {{ key }} template placeholders + disk apply
        Path tempProj = Files.createTempDirectory("cmt-conan-new-defaults");
        try {
            Files.writeString(tempProj.resolve("conanfile.py"), """
                    from conan import ConanFile
                    class Demo(ConanFile):
                        name = "demo"
                        # Author: {{ author }} (${license})
                        version = "0.1.0"
                    """);
            int count = ConanNewProjectDefaults.applyToProject(
                    tempProj, effective, "demo", "Demo", java.util.Set.of("name"));
            assertEquals(1, count);
            String diskContent = Files.readString(tempProj.resolve("conanfile.py"));
            assertTrue(diskContent.contains("# Author: Dimitar Peikov <dimitar.peikov@gmail.com> (MIT)"));
            assertTrue(diskContent.contains("    license = \"MIT\""));
            assertTrue(diskContent.contains("    author = \"Dimitar Peikov <dimitar.peikov@gmail.com>\""));
        } finally {
            deleteRecursively(tempProj);
        }
    }

    @Test
    void detectsTransitiveVersionConflictsAndStaleLocalCacheConflicts() throws Exception {
        ConanRecipeInfo canifInfo = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArClassicCanif(ConanFile):
                    name = "ar_classic_canif"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("fmt/[<13.0>=12.2]")
                        self.requires("ar_classic_canif_config/[<1.0>=0.1]")
                """);
        ConanRecipeInfo configOldFmt = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArClassicCanifConfig(ConanFile):
                    name = "ar_classic_canif_config"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("fmt/11.0.2")
                """);

        List<ConanConflictDetector.RecipeNode> nodes = List.of(
                new ConanConflictDetector.RecipeNode(null, null, "ar_classic_canif", "0.1.0", canifInfo, false),
                new ConanConflictDetector.RecipeNode(null, null, "ar_classic_canif_config", "0.1.0", configOldFmt, false));

        // 1. Detects fmt incompatibility both WITH known registry versions and offline (empty versions)
        List<ConanDependencyConflict> withCatalog = ConanConflictDetector.detectConflicts(
                nodes,
                pkg -> "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of(),
                null);
        assertEquals(1, withCatalog.size());
        ConanDependencyConflict c = withCatalog.get(0);
        assertEquals("ar_classic_canif", c.rootProjectName());
        assertEquals("fmt", c.packageName());
        assertEquals(ConanDependencyConflict.Kind.VERSION_CONFLICT, c.kind());
        assertEquals("[<13.0>=12.2]", c.suggestedVersionSpec());
        assertEquals(2, c.constraints().size());

        List<ConanDependencyConflict> offline = ConanConflictDetector.detectConflicts(nodes, _ -> List.of(), null);
        assertEquals(1, offline.size());
        assertEquals(ConanDependencyConflict.Kind.VERSION_CONFLICT, offline.get(0).kind());

        // 2. Compatible workspace recipes produce ZERO conflicts when cache is absent
        ConanRecipeInfo configAlignedFmt = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArClassicCanifConfig(ConanFile):
                    name = "ar_classic_canif_config"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("fmt/[<13.0>=12.2]")
                """);
        List<ConanConflictDetector.RecipeNode> alignedNodes = List.of(
                new ConanConflictDetector.RecipeNode(null, null, "ar_classic_canif", "0.1.0", canifInfo, false),
                new ConanConflictDetector.RecipeNode(null, null, "ar_classic_canif_config", "0.1.0", configAlignedFmt, false));
        assertTrue(ConanConflictDetector.detectConflicts(
                alignedNodes,
                pkg -> "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of(),
                null).isEmpty());

        // 3. Aligned workspace recipes + stale cached ar_classic_canif_config/0.1.0 still pinning fmt/11.0.2 -> CACHE_STALE_CONFLICT
        Path tempConanHome = Files.createTempDirectory("cmt-conan-stale-cache-conflict");
        try {
            Path cachedExport = Files.createDirectories(tempConanHome.resolve("p/ar_cfg123/e"));
            Files.writeString(cachedExport.resolve("conanfile.py"), """
                    from conan import ConanFile
                    class ArClassicCanifConfig(ConanFile):
                        name = "ar_classic_canif_config"
                        version = "0.1.0"
                        def requirements(self):
                            self.requires("fmt/11.0.2")
                    """);
            List<ConanDependencyConflict> staleConflicts = ConanConflictDetector.detectConflicts(
                    alignedNodes,
                    pkg -> "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of(),
                    tempConanHome);
            assertEquals(1, staleConflicts.size());
            assertEquals(ConanDependencyConflict.Kind.CACHE_STALE_CONFLICT, staleConflicts.get(0).kind());
            assertEquals("fmt", staleConflicts.get(0).packageName());
            assertTrue(staleConflicts.get(0).summary().contains("conan create"));

            // 4. Once newer cached version (0.1.2) matching [<1.0>=0.1] exists with aligned fmt/[<13.0>=12.2],
            // old cached 0.1.0 / 0.1.1 (even alphabetically earlier dirs) MUST NOT cause a false conflict
            Path olderDir = Files.createDirectories(tempConanHome.resolve("p/ar_000_old/e"));
            Files.writeString(olderDir.resolve("conanfile.py"), """
                    from conan import ConanFile
                    class ArClassicCanifConfig(ConanFile):
                        name = "ar_classic_canif_config"
                        version = "0.1.1"
                        def requirements(self):
                            self.requires("fmt/11.0.2")
                    """);
            Path latestDir = Files.createDirectories(tempConanHome.resolve("p/ar_zzz_new/e"));
            Files.writeString(latestDir.resolve("conanfile.py"), """
                    from conan import ConanFile
                    class ArClassicCanifConfig(ConanFile):
                        name = "ar_classic_canif_config"
                        version = "0.1.2"
                        def requirements(self):
                            self.requires("fmt/[<13.0>=12.2]")
                    """);
            assertTrue(ConanConflictDetector.detectConflicts(
                    alignedNodes,
                    pkg -> "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of("0.1.0", "0.1.1"),
                    tempConanHome).isEmpty(),
                    "Highest matching cached SemVer (0.1.2) must be resolved instead of older 0.1.0/0.1.1");
        } finally {
            deleteRecursively(tempConanHome);
        }
    }

    @Test
    void simulatesMultiLayerUpgradeImpactAndOrdersBottomUpTopologicalBuild() {
        // 4-layer composition: ecu_app -> ar_com -> ar_canif -> ar_canif_cfg (all initially using fmt/11.0.2)
        ConanRecipeInfo cfgInfo = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArCanifCfg(ConanFile):
                    name = "ar_canif_cfg"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("fmt/11.0.2")
                """);
        ConanRecipeInfo canifInfo = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArCanif(ConanFile):
                    name = "ar_canif"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("ar_canif_cfg/[<1.0>=0.1]")
                        self.requires("fmt/11.0.2")
                """);
        ConanRecipeInfo comInfo = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class ArCom(ConanFile):
                    name = "ar_com"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("ar_canif/[<1.0>=0.1]")
                        self.requires("fmt/11.0.2")
                """);
        ConanRecipeInfo appInfo = ConanRecipeParser.parsePython("""
                from conan import ConanFile
                class EcuApp(ConanFile):
                    name = "ecu_app"
                    version = "0.1.0"
                    def requirements(self):
                        self.requires("ar_com/[<1.0>=0.1]")
                        self.requires("fmt/11.0.2")
                """);

        List<ConanConflictDetector.RecipeNode> graph = List.of(
                new ConanConflictDetector.RecipeNode(null, null, "ecu_app", "0.1.0", appInfo, false),
                new ConanConflictDetector.RecipeNode(null, null, "ar_com", "0.1.0", comInfo, false),
                new ConanConflictDetector.RecipeNode(null, null, "ar_canif", "0.1.0", canifInfo, false),
                new ConanConflictDetector.RecipeNode(null, null, "ar_canif_cfg", "0.1.0", cfgInfo, false));
        java.util.function.Function<String, List<String>> versions =
                pkg -> "fmt".equals(pkg) ? List.of("11.0.2", "12.2.1") : List.of();

        // Initially compatible across all 4 layers
        assertTrue(ConanConflictDetector.detectConflicts(graph, versions, null).isEmpty());

        // Simulating a ROOT upgrade (ecu_app -> fmt/[<13.0>=12.2]) flags all 3 downstream libraries before any edit
        var rootImpact = ConanConflictDetector.simulateUpgrades(
                graph,
                List.of(new ConanConflictDetector.ProposedUpgrade("ecu_app", "fmt", "[<13.0>=12.2]")),
                versions,
                null);
        assertTrue(rootImpact.hasConflicts());
        assertEquals(1, rootImpact.resultingConflicts().size());
        assertEquals(3, rootImpact.additionalImpactedConstraints().size());
        assertTrue(rootImpact.resultingConflicts().get(0).formatConstraintsSummary().contains("ecu_app -> ar_com/0.1.0"));

        // Simulating a LEAF upgrade (ar_canif_cfg -> fmt/[<13.0>=12.2]) flags impact on ar_canif, ar_com, AND ecu_app
        var leafImpact = ConanConflictDetector.simulateUpgrades(
                graph,
                List.of(new ConanConflictDetector.ProposedUpgrade("ar_canif_cfg", "fmt", "[<13.0>=12.2]")),
                versions,
                null);
        assertTrue(leafImpact.hasConflicts());
        assertEquals(3, leafImpact.resultingConflicts().size());
        assertEquals(3, leafImpact.additionalImpactedConstraints().size());

        // Upgrading all 4 layers together produces ZERO conflicts
        var alignedImpact = ConanConflictDetector.simulateUpgrades(
                graph,
                List.of(
                        new ConanConflictDetector.ProposedUpgrade("ecu_app", "fmt", "[<13.0>=12.2]"),
                        new ConanConflictDetector.ProposedUpgrade("ar_com", "fmt", "[<13.0>=12.2]"),
                        new ConanConflictDetector.ProposedUpgrade("ar_canif", "fmt", "[<13.0>=12.2]"),
                        new ConanConflictDetector.ProposedUpgrade("ar_canif_cfg", "fmt", "[<13.0>=12.2]")),
                versions,
                null);
        assertFalse(alignedImpact.hasConflicts());

        // Bottom-up topological create order builds leaves before consumers: ar_canif_cfg -> ar_canif -> ar_com -> ecu_app
        List<String> createOrder = ConanConflictDetector.computeTopologicalCreateOrder(
                graph,
                new java.util.LinkedHashSet<>(List.of("ecu_app", "ar_com", "ar_canif", "ar_canif_cfg")));
        assertEquals(List.of("ar_canif_cfg", "ar_canif", "ar_com", "ecu_app"), createOrder);
    }

    private static void deleteRecursively(Path root) throws Exception {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
