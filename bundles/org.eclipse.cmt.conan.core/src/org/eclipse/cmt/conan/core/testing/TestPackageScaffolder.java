package org.eclipse.cmt.conan.core.testing;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

/**
 * Generates Conan 2.x test_package/ layouts with GoogleTest, GMock, and Google Benchmark
 * configured for CMake + Ninja.
 */
public final class TestPackageScaffolder {

    public static final String DEFAULT_GTEST_REF = "gtest/1.15.0";
    public static final String DEFAULT_BENCHMARK_REF = "benchmark/1.9.0";

    private TestPackageScaffolder() {
    }

    public static void scaffoldTestPackage(
            IProject project,
            String packageName,
            boolean includeGTestGMock,
            boolean includeGoogleBenchmark,
            IProgressMonitor monitor) throws CoreException {
        if (project == null || !project.isOpen()) {
            return;
        }
        String pkg = (packageName == null || packageName.isBlank())
                ? project.getName().toLowerCase().replaceAll("[^a-z0-9_-]", "_")
                : packageName.trim();

        IFolder testPkg = ensureFolder(project.getFolder("test_package"), monitor);
        IFolder src = ensureFolder(testPkg.getFolder("src"), monitor);

        writeFile(testPkg.getFile("conanfile.py"),
                generateTestPackageConanfile(pkg, includeGTestGMock, includeGoogleBenchmark), monitor);
        writeFile(testPkg.getFile("CMakeLists.txt"),
                generateTestPackageCMakeLists(pkg, includeGTestGMock, includeGoogleBenchmark), monitor);

        if (includeGTestGMock) {
            writeFile(src.getFile("test_main.cpp"), generateGTestGMockSource(pkg), monitor);
        }
        if (includeGoogleBenchmark) {
            writeFile(src.getFile("bench_main.cpp"), generateBenchmarkSource(pkg), monitor);
        }
    }

    public static String generateTestPackageConanfile(
            String packageName,
            boolean includeGTestGMock,
            boolean includeGoogleBenchmark) {
        StringBuilder reqs = new StringBuilder();
        reqs.append("        self.requires(self.tested_reference_str)\n");
        if (includeGTestGMock) {
            reqs.append("        self.requires(\"").append(DEFAULT_GTEST_REF).append("\")\n");
        }
        if (includeGoogleBenchmark) {
            reqs.append("        self.requires(\"").append(DEFAULT_BENCHMARK_REF).append("\")\n");
        }

        StringBuilder runSteps = new StringBuilder();
        if (includeGTestGMock) {
            runSteps.append("            test_bin = os.path.join(self.cpp.build.bindir, \"test_").append(packageName).append("\")\n");
            runSteps.append("            self.run(f\"{test_bin} --gtest_color=no\", env=\"conanrun\")\n");
        }
        if (includeGoogleBenchmark) {
            runSteps.append("            bench_bin = os.path.join(self.cpp.build.bindir, \"bench_").append(packageName).append("\")\n");
            runSteps.append("            self.run(f\"{bench_bin} --benchmark_format=console\", env=\"conanrun\")\n");
        }
        if (runSteps.isEmpty()) {
            runSteps.append("            pass\n");
        }

        return """
                import os
                from conan import ConanFile
                from conan.tools.build import can_run
                from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                class %sTestConan(ConanFile):
                    settings = "os", "compiler", "build_type", "arch"
                    test_type = "explicit"

                    def requirements(self):
                %s
                    def layout(self):
                        cmake_layout(self)

                    def generate(self):
                        deps = CMakeDeps(self)
                        deps.generate()
                        tc = CMakeToolchain(self, generator="Ninja")
                        tc.generate()

                    def build(self):
                        cmake = CMake(self)
                        cmake.configure()
                        cmake.build()

                    def test(self):
                        if can_run(self):
                %s""".formatted(toClassName(packageName), reqs, runSteps);
    }

    public static String generateTestPackageCMakeLists(
            String packageName,
            boolean includeGTestGMock,
            boolean includeGoogleBenchmark) {
        StringBuilder sb = new StringBuilder();
        sb.append("""
                cmake_minimum_required(VERSION 3.20)
                project(%s_test_package LANGUAGES CXX)

                set(CMAKE_CXX_STANDARD 20)
                set(CMAKE_CXX_STANDARD_REQUIRED ON)

                find_package(%s CONFIG QUIET)
                enable_testing()
                """.formatted(packageName, packageName));

        if (includeGTestGMock) {
            sb.append("""

                    find_package(GTest REQUIRED)
                    add_executable(test_%s src/test_main.cpp)
                    target_link_libraries(test_%s PRIVATE GTest::gtest GTest::gmock GTest::gtest_main)
                    if(TARGET %s::%s)
                        target_link_libraries(test_%s PRIVATE %s::%s)
                    endif()
                    add_test(NAME %s_unit_tests COMMAND test_%s)
                    """.formatted(packageName, packageName, packageName, packageName,
                    packageName, packageName, packageName, packageName, packageName));
        }

        if (includeGoogleBenchmark) {
            sb.append("""

                    find_package(benchmark REQUIRED)
                    add_executable(bench_%s src/bench_main.cpp)
                    target_link_libraries(bench_%s PRIVATE benchmark::benchmark benchmark::benchmark_main)
                    if(TARGET %s::%s)
                        target_link_libraries(bench_%s PRIVATE %s::%s)
                    endif()
                    """.formatted(packageName, packageName, packageName, packageName,
                    packageName, packageName, packageName));
        }
        return sb.toString();
    }

    public static String generateGTestGMockSource(String packageName) {
        return """
                #include <gmock/gmock.h>
                #include <gtest/gtest.h>
                #include <string>

                namespace {

                class IService {
                public:
                    virtual ~IService() = default;
                    virtual int compute(int input) const = 0;
                };

                class MockService : public IService {
                public:
                    MOCK_METHOD(int, compute, (int input), (const, override));
                };

                TEST(%sSuite, BasicAssertion) {
                    EXPECT_EQ(2 + 2, 4);
                }

                TEST(%sSuite, GMockInteraction) {
                    MockService mock;
                    EXPECT_CALL(mock, compute(21)).WillOnce(::testing::Return(42));
                    EXPECT_EQ(mock.compute(21), 42);
                }

                } // namespace
                """.formatted(toClassName(packageName), toClassName(packageName));
    }

    public static String generateBenchmarkSource(String packageName) {
        return """
                #include <benchmark/benchmark.h>
                #include <vector>

                static void BM_%s_VectorPushBack(benchmark::State& state) {
                    const auto n = static_cast<std::size_t>(state.range(0));
                    for (auto _ : state) {
                        std::vector<int> values;
                        values.reserve(n);
                        for (std::size_t i = 0; i < n; ++i) {
                            values.push_back(static_cast<int>(i));
                        }
                        benchmark::DoNotOptimize(values.data());
                        benchmark::ClobberMemory();
                    }
                    state.SetItemsProcessed(state.iterations() * state.range(0));
                }

                BENCHMARK(BM_%s_VectorPushBack)->Range(64, 4096);
                """.formatted(toClassName(packageName), toClassName(packageName));
    }

    private static IFolder ensureFolder(IFolder folder, IProgressMonitor monitor) throws CoreException {
        if (!folder.exists()) {
            folder.create(true, true, monitor);
        }
        return folder;
    }

    private static void writeFile(IFile file, String content, IProgressMonitor monitor) throws CoreException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (file.exists()) {
            file.setContents(new ByteArrayInputStream(bytes), true, true, monitor);
        } else {
            file.create(new ByteArrayInputStream(bytes), true, monitor);
        }
    }

    private static String toClassName(String name) {
        StringBuilder sb = new StringBuilder();
        boolean cap = true;
        for (char c : name.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(cap ? Character.toUpperCase(c) : c);
                cap = false;
            } else {
                cap = true;
            }
        }
        return sb.isEmpty() ? "Package" : sb.toString();
    }
}
