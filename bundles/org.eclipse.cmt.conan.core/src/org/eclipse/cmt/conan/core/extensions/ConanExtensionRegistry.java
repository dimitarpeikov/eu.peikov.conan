package org.eclipse.cmt.conan.core.extensions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.env.IPythonEnvironmentProvider;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.IExtensionRegistry;
import org.eclipse.core.runtime.Platform;

/**
 * Central helper reading registered Eclipse extensions for Conan core extension points.
 */
public final class ConanExtensionRegistry {

    public static final String EP_ENVIRONMENT_PROVIDERS = ConanCorePlugin.PLUGIN_ID + ".environmentProviders";
    public static final String EP_BUILD_INTEGRATIONS = ConanCorePlugin.PLUGIN_ID + ".buildIntegrations";
    public static final String EP_RECIPE_TEMPLATES = ConanCorePlugin.PLUGIN_ID + ".recipeTemplates";

    private ConanExtensionRegistry() {
    }

    public static List<IPythonEnvironmentProvider> getEnvironmentProviders() {
        List<IPythonEnvironmentProvider> providers = new ArrayList<>();
        IExtensionRegistry registry = Platform.getExtensionRegistry();
        if (registry == null) {
            return providers;
        }
        for (IConfigurationElement elem : registry.getConfigurationElementsFor(EP_ENVIRONMENT_PROVIDERS)) {
            try {
                Object obj = elem.createExecutableExtension("class");
                if (obj instanceof IPythonEnvironmentProvider provider) {
                    providers.add(provider);
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Could not instantiate environment provider: " + elem.getAttribute("id"), e);
            }
        }
        return providers;
    }

    public static List<IConanBuildIntegration> getBuildIntegrations() {
        record Entry(int priority, IConanBuildIntegration integration) {}
        List<Entry> entries = new ArrayList<>();
        IExtensionRegistry registry = Platform.getExtensionRegistry();
        if (registry == null) {
            return List.of();
        }
        for (IConfigurationElement elem : registry.getConfigurationElementsFor(EP_BUILD_INTEGRATIONS)) {
            try {
                int priority = 50;
                String pAttr = elem.getAttribute("priority");
                if (pAttr != null && !pAttr.isBlank()) {
                    priority = Integer.parseInt(pAttr.trim());
                }
                Object obj = elem.createExecutableExtension("class");
                if (obj instanceof IConanBuildIntegration integration) {
                    entries.add(new Entry(priority, integration));
                }
            } catch (Exception e) {
                ConanCorePlugin.logWarning("Could not instantiate build integration: " + elem.getAttribute("id"), e);
            }
        }
        entries.sort(Comparator.comparingInt(Entry::priority));
        return entries.stream().map(Entry::integration).toList();
    }

    public static List<ConanSnippet> getAllSnippets() {
        List<ConanSnippet> snippets = new ArrayList<>(getBuiltInSnippets());
        IExtensionRegistry registry = Platform.getExtensionRegistry();
        if (registry != null) {
            for (IConfigurationElement elem : registry.getConfigurationElementsFor(EP_RECIPE_TEMPLATES)) {
                try {
                    Object obj = elem.createExecutableExtension("class");
                    if (obj instanceof IConanTemplateProvider provider) {
                        List<ConanSnippet> contributed = provider.getSnippets();
                        if (contributed != null) {
                            snippets.addAll(contributed);
                        }
                    }
                } catch (Exception e) {
                    ConanCorePlugin.logWarning("Could not instantiate template provider: " + elem.getAttribute("id"), e);
                }
            }
        }
        return snippets;
    }

    public static List<ConanSnippet> getBuiltInSnippets() {
        return List.of(
                new ConanSnippet(
                        "conanfile.py.application",
                        "Recipes (conanfile.py)",
                        "CMake C++ Application Recipe",
                        "Recommended Conan 2.x application recipe using CMakeDeps, CMakeToolchain, cmake_layout, and package()",
                        "conanfile.py",
                        """
                        from conan import ConanFile
                        from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                        class MyAppConan(ConanFile):
                            name = "myapp"
                            version = "0.1.0"
                            package_type = "application"
                            settings = "os", "compiler", "build_type", "arch"
                            exports_sources = "CMakeLists.txt", "src/*"

                            def layout(self):
                                cmake_layout(self)

                            def requirements(self):
                                self.requires("fmt/11.0.2")

                            def generate(self):
                                deps = CMakeDeps(self)
                                deps.generate()
                                tc = CMakeToolchain(self)
                                tc.generate()

                            def build(self):
                                cmake = CMake(self)
                                cmake.configure()
                                cmake.build()

                            def package(self):
                                cmake = CMake(self)
                                cmake.install()
                        """),
                new ConanSnippet(
                        "conanfile.py.library",
                        "Recipes (conanfile.py)",
                        "CMake C++ Library Recipe",
                        "Complete Conan 2.x library recipe with CMakeToolchain, CMakeDeps, package, and package_info",
                        "conanfile.py",
                        """
                        from conan import ConanFile
                        from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                        class MyLibraryConan(ConanFile):
                            name = "mylib"
                            version = "0.1.0"
                            package_type = "library"

                            settings = "os", "compiler", "build_type", "arch"
                            options = {"shared": [True, False], "fPIC": [True, False]}
                            default_options = {"shared": False, "fPIC": True}

                            exports_sources = "CMakeLists.txt", "src/*", "include/*"

                            def config_options(self):
                                if self.settings.os == "Windows":
                                    self.options.rm_safe("fPIC")

                            def configure(self):
                                if self.options.shared:
                                    self.options.rm_safe("fPIC")

                            def layout(self):
                                cmake_layout(self)

                            def requirements(self):
                                self.requires("fmt/11.0.2")

                            def generate(self):
                                deps = CMakeDeps(self)
                                deps.generate()
                                tc = CMakeToolchain(self)
                                tc.generate()

                            def build(self):
                                cmake = CMake(self)
                                cmake.configure()
                                cmake.build()

                            def package(self):
                                cmake = CMake(self)
                                cmake.install()

                            def package_info(self):
                                self.cpp_info.libs = ["mylib"]
                        """),
                new ConanSnippet(
                        "conanfile.txt.cmake",
                        "Recipes (conanfile.txt — Consumer Only)",
                        "Minimal Consumer conanfile.txt",
                        "Simple Conan 2.x consumer-only conanfile.txt (prefer conanfile.py for packages)",
                        "conanfile.txt",
                        """
                        [requires]
                        fmt/11.0.2
                        spdlog/1.14.1

                        [tool_requires]
                        cmake/[>=3.25]

                        [generators]
                        CMakeDeps
                        CMakeToolchain

                        [layout]
                        cmake_layout
                        """),
                new ConanSnippet(
                        "conanfile.py.test_requires",
                        "Testing & Benchmarks",
                        "Add GTest/GMock & Google Benchmark Requirements",
                        "Adds gtest/1.15.0 (GTest+GMock) and benchmark/1.9.0 in build_requirements()",
                        "conanfile.py",
                        """
                        def build_requirements(self):
                            self.test_requires("gtest/1.15.0")
                            self.test_requires("benchmark/1.9.0")
                        """),
                new ConanSnippet(
                        "test_package.conanfile.py",
                        "Testing & Benchmarks",
                        "Conan 2.x test_package/conanfile.py (GTest + Benchmark)",
                        "Complete Conan 2.x test_package recipe running GTest/GMock and Google Benchmark via Ninja",
                        "conanfile.py",
                        """
                        import os
                        from conan import ConanFile
                        from conan.tools.build import can_run
                        from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                        class PackageTestConan(ConanFile):
                            settings = "os", "compiler", "build_type", "arch"
                            test_type = "explicit"

                            def requirements(self):
                                self.requires(self.tested_reference_str)
                                self.requires("gtest/1.15.0")
                                self.requires("benchmark/1.9.0")

                            def layout(self):
                                cmake_layout(self)

                            def generate(self):
                                CMakeDeps(self).generate()
                                CMakeToolchain(self, generator="Ninja").generate()

                            def build(self):
                                cmake = CMake(self)
                                cmake.configure()
                                cmake.build()

                            def test(self):
                                if can_run(self):
                                    self.run(os.path.join(self.cpp.build.bindir, "test_pkg"), env="conanrun")
                                    self.run(os.path.join(self.cpp.build.bindir, "bench_pkg"), env="conanrun")
                        """),
                new ConanSnippet(
                        "cpp.gtest.gmock",
                        "Testing & Benchmarks",
                        "GTest + GMock Unit Test Template",
                        "C++ unit test using GoogleTest TEST() and GoogleMock MOCK_METHOD + EXPECT_CALL",
                        "cpp",
                        """
                        #include <gmock/gmock.h>
                        #include <gtest/gtest.h>

                        class IClient {
                        public:
                            virtual ~IClient() = default;
                            virtual int fetch(int id) const = 0;
                        };

                        class MockClient : public IClient {
                        public:
                            MOCK_METHOD(int, fetch, (int id), (const, override));
                        };

                        TEST(MySuite, MockExpectation) {
                            MockClient client;
                            EXPECT_CALL(client, fetch(7)).WillOnce(::testing::Return(42));
                            EXPECT_EQ(client.fetch(7), 42);
                        }
                        """),
                new ConanSnippet(
                        "cpp.google.benchmark",
                        "Testing & Benchmarks",
                        "Google Benchmark Template",
                        "Micro-benchmark using benchmark::State, DoNotOptimize, and Range()",
                        "cpp",
                        """
                        #include <benchmark/benchmark.h>
                        #include <vector>

                        static void BM_SortVector(benchmark::State& state) {
                            const auto n = static_cast<std::size_t>(state.range(0));
                            for (auto _ : state) {
                                std::vector<int> v(n, 42);
                                benchmark::DoNotOptimize(v.data());
                                benchmark::ClobberMemory();
                            }
                            state.SetItemsProcessed(state.iterations() * state.range(0));
                        }
                        BENCHMARK(BM_SortVector)->Range(64, 8192);
                        """),
                new ConanSnippet(
                        "conanfile.py.validate",
                        "Validation",
                        "Minimum C++20 Standard Check",
                        "Validates compiler C++ standard using conan.tools.build.check_min_cppstd",
                        "conanfile.py",
                        """
                        from conan.tools.build import check_min_cppstd

                        def validate(self):
                            check_min_cppstd(self, 20)
                        """),
                new ConanSnippet(
                        "profile.linux.gcc.release",
                        "Profiles",
                        "Linux GCC C++20 Release Profile",
                        "Conan 2.x host profile for Linux GCC 13 with Ninja CMake generator",
                        "profile",
                        """
                        [settings]
                        os=Linux
                        arch=x86_64
                        build_type=Release
                        compiler=gcc
                        compiler.version=13
                        compiler.cppstd=gnu20
                        compiler.libcxx=libstdc++11

                        [conf]
                        tools.cmake.cmaketoolchain:generator=Ninja
                        tools.build:compiler_executables={"c": "gcc", "cpp": "g++"}
                        """),
                new ConanSnippet(
                        "profile.linux.clang.ninja.debug",
                        "Profiles",
                        "Linux Clang + Ninja C++20 Debug Profile",
                        "Conan 2.x profile using Clang/Clang++ and Ninja generator for fast debug builds (local or SSH)",
                        "profile",
                        """
                        [settings]
                        os=Linux
                        arch=x86_64
                        build_type=Debug
                        compiler=clang
                        compiler.version=18
                        compiler.cppstd=gnu20
                        compiler.libcxx=libstdc++11

                        [conf]
                        tools.cmake.cmaketoolchain:generator=Ninja
                        tools.build:compiler_executables={"c": "clang", "cpp": "clang++"}
                        """),
                new ConanSnippet(
                        "conanfile.py.ninja.generate",
                        "CMake & Ninja",
                        "Generate CMakeToolchain with Ninja",
                        "Explicitly configures CMakeToolchain with the Ninja generator in conanfile.py",
                        "conanfile.py",
                        """
                        def generate(self):
                            deps = CMakeDeps(self)
                            deps.generate()
                            tc = CMakeToolchain(self, generator="Ninja")
                            tc.generate()
                        """),
                new ConanSnippet(
                        "profile.cross.arm64",
                        "Profiles",
                        "ARM64 Cross-Compilation Host Profile",
                        "Cross-compile host profile targeting Linux ARM64 (aarch64)",
                        "profile",
                        """
                        [settings]
                        os=Linux
                        arch=armv8
                        build_type=Release
                        compiler=gcc
                        compiler.version=13
                        compiler.cppstd=gnu20

                        [buildenv]
                        CC=aarch64-linux-gnu-gcc
                        CXX=aarch64-linux-gnu-g++
                        LD=aarch64-linux-gnu-ld
                        """)
        );
    }
}
