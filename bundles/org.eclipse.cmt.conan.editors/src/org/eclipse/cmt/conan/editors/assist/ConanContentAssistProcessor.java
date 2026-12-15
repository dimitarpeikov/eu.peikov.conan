package org.eclipse.cmt.conan.editors.assist;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.contentassist.CompletionProposal;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContentAssistProcessor;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.eclipse.jface.text.contentassist.IContextInformationValidator;

/**
 * Context-aware autocomplete processor for conanfile.txt and conanfile.py.
 * Includes Conan 2.x directives, generators, lifecycle methods, popular ConanCenter packages,
 * and all Conan projects currently in the Eclipse workspace.
 */
public class ConanContentAssistProcessor implements IContentAssistProcessor {

    private static final List<String[]> TXT_PROPOSALS = List.of(
            new String[] { "[requires]\n", "[requires]", "Section declaring runtime/compile dependencies" },
            new String[] { "[tool_requires]\n", "[tool_requires]", "Section declaring build-time tool dependencies (Conan 2.x)" },
            new String[] { "[test_requires]\n", "[test_requires]", "Section declaring test-only dependencies" },
            new String[] { "[generators]\nCMakeDeps\nCMakeToolchain\n", "[generators] (CMake)", "Generate CMakeDeps and CMakeToolchain files" },
            new String[] { "[layout]\ncmake_layout\n", "[layout] (cmake_layout)", "Standard Conan 2.x CMake folder layout" },
            new String[] { "[options]\n", "[options]", "Section configuring dependency options (e.g. *:shared=False)" },
            new String[] { "CMakeDeps", "CMakeDeps", "Conan 2.x CMake find_package generator" },
            new String[] { "CMakeToolchain", "CMakeToolchain", "Conan 2.x CMake toolchain & presets generator" },
            new String[] { "MesonToolchain", "MesonToolchain", "Conan 2.x Meson toolchain generator" },
            new String[] { "PkgConfigDeps", "PkgConfigDeps", "Conan 2.x pkg-config .pc generator" },
            new String[] { "VirtualBuildEnv", "VirtualBuildEnv", "Build environment activation scripts" },
            new String[] { "VirtualRunEnv", "VirtualRunEnv", "Runtime environment activation scripts" },
            new String[] { "cmake_layout", "cmake_layout", "Standard CMake build/source layout" },
            new String[] { "tools.cmake.cmaketoolchain:generator=Ninja", "tools.cmake.cmaketoolchain:generator=Ninja", "Use Ninja generator with CMakeToolchain" },
            new String[] { "tools.build:compiler_executables={\"c\": \"gcc\", \"cpp\": \"g++\"}", "compiler_executables (GCC)", "Select GCC/G++ compiler executables in profile [conf]" },
            new String[] { "tools.build:compiler_executables={\"c\": \"clang\", \"cpp\": \"clang++\"}", "compiler_executables (Clang)", "Select Clang/Clang++ compiler executables in profile [conf]" },
            new String[] { "fmt/11.0.2", "fmt/11.0.2", "Modern C++ formatting library" },
            new String[] { "spdlog/1.14.1", "spdlog/1.14.1", "Fast C++ logging library" },
            new String[] { "nlohmann_json/3.11.3", "nlohmann_json/3.11.3", "JSON for Modern C++" },
            new String[] { "catch2/3.7.1", "catch2/3.7.1", "C++ test framework" },
            new String[] { "gtest/1.15.0", "gtest/1.15.0", "GoogleTest & GoogleMock C++ testing framework" },
            new String[] { "benchmark/1.9.0", "benchmark/1.9.0", "Google Benchmark C++ micro-benchmarking library" },
            new String[] { "boost/1.86.0", "boost/1.86.0", "Boost C++ libraries" }
    );

    private static final List<String[]> PY_PROPOSALS = List.of(
            new String[] { "from conan import ConanFile\n", "from conan import ConanFile", "Conan 2.x base recipe import" },
            new String[] { "from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout\n",
                    "from conan.tools.cmake import ...", "Conan 2.x CMake tools imports" },
            new String[] { "from conan.tools.build import check_min_cppstd\n",
                    "from conan.tools.build import check_min_cppstd", "Minimum C++ standard validation helper" },
            new String[] { "def layout(self):\n    cmake_layout(self)\n",
                    "def layout(self):", "Define Conan 2.x CMake project layout" },
            new String[] { "def requirements(self):\n    self.requires(\"fmt/11.0.2\")\n",
                    "def requirements(self):", "Declare Conan package requirements" },
            new String[] { "def build_requirements(self):\n    self.tool_requires(\"cmake/[>=3.25]\")\n    self.test_requires(\"gtest/1.15.0\")\n    self.test_requires(\"benchmark/1.9.0\")\n",
                    "def build_requirements(self): (GTest + Benchmark)", "Declare CMake, GTest/GMock, and Google Benchmark requirements" },
            new String[] { "test_type = \"explicit\"\n", "test_type = \"explicit\"", "Conan 2.x test_package recipe marker" },
            new String[] { "self.requires(self.tested_reference_str)\n", "self.requires(self.tested_reference_str)", "Require the package under test in test_package/conanfile.py" },
            new String[] { "def test(self):\n    if can_run(self):\n        cmd = os.path.join(self.cpp.build.bindir, \"test_pkg\")\n        self.run(cmd, env=\"conanrun\")\n",
                    "def test(self): (test_package)", "Conan 2.x test_package test() runner using can_run(self)" },
            new String[] { "def generate(self):\n    deps = CMakeDeps(self)\n    deps.generate()\n    tc = CMakeToolchain(self, generator=\"Ninja\")\n    tc.generate()\n",
                    "def generate(self): (CMake + Ninja)", "Generate CMakeDeps and CMakeToolchain with Ninja" },
            new String[] { "def build(self):\n    cmake = CMake(self)\n    cmake.configure()\n    cmake.build()\n",
                    "def build(self):", "Configure and build with CMake" },
            new String[] { "def package(self):\n    cmake = CMake(self)\n    cmake.install()\n",
                    "def package(self):", "Install artifacts into Conan package folder" },
            new String[] { "def package_info(self):\n    self.cpp_info.libs = [self.name]\n",
                    "def package_info(self):", "Describe library targets for consumers" },
            new String[] { "def validate(self):\n    check_min_cppstd(self, 20)\n",
                    "def validate(self):", "Validate minimum C++ standard" },
            new String[] { "self.requires(\"\")", "self.requires(\"pkg/version\")", "Add a Conan dependency" },
            new String[] { "self.tool_requires(\"\")", "self.tool_requires(\"tool/version\")", "Add a Conan build tool requirement" },
            new String[] { "self.test_requires(\"\")", "self.test_requires(\"pkg/version\")", "Add a Conan test requirement" }
    );

    private final boolean pythonMode;

    public ConanContentAssistProcessor(boolean pythonMode) {
        this.pythonMode = pythonMode;
    }

    @Override
    public ICompletionProposal[] computeCompletionProposals(ITextViewer viewer, int offset) {
        IDocument doc = viewer.getDocument();
        String prefix = extractPrefix(doc, offset);
        int replaceOffset = offset - prefix.length();

        List<ICompletionProposal> proposals = new ArrayList<>();
        List<String[]> baseList = pythonMode ? PY_PROPOSALS : TXT_PROPOSALS;

        for (String[] entry : baseList) {
            String replacement = entry[0];
            String display = entry[1];
            String info = entry[2];
            if (matches(display, prefix) || matches(replacement, prefix)) {
                proposals.add(new CompletionProposal(
                        replacement,
                        replaceOffset,
                        prefix.length(),
                        replacement.length(),
                        null,
                        display,
                        null,
                        info));
            }
        }

        // Contribute workspace Conan projects as direct dependency suggestions
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            for (ConanProjectModel model : core.getWorkspaceManager().getAllModels()) {
                String pkgRef = model.getPackageIdentifier();
                String replacement = pythonMode ? "self.requires(\"" + pkgRef + "\")" : pkgRef;
                String display = pkgRef + " [Workspace Project: " + model.getProject().getName() + "]";
                if (matches(pkgRef, prefix) || matches(replacement, prefix)) {
                    proposals.add(new CompletionProposal(
                            replacement,
                            replaceOffset,
                            prefix.length(),
                            replacement.length(),
                            null,
                            display,
                            null,
                            "Workspace Conan project dependency from " + model.getProject().getName()));
                }
            }
        }

        return proposals.toArray(ICompletionProposal[]::new);
    }

    private boolean matches(String candidate, String prefix) {
        if (prefix.isEmpty()) {
            return true;
        }
        return candidate.toLowerCase().contains(prefix.toLowerCase());
    }

    private String extractPrefix(IDocument doc, int offset) {
        int start = offset;
        try {
            while (start > 0) {
                char c = doc.getChar(start - 1);
                if (Character.isWhitespace(c) || c == '(' || c == '"' || c == '\'') {
                    break;
                }
                start--;
            }
            return doc.get(start, offset - start);
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public IContextInformation[] computeContextInformation(ITextViewer viewer, int offset) {
        return null;
    }

    @Override
    public char[] getCompletionProposalAutoActivationCharacters() {
        return new char[] { '[', '.', '/', '"' };
    }

    @Override
    public char[] getContextInformationAutoActivationCharacters() {
        return null;
    }

    @Override
    public String getErrorMessage() {
        return null;
    }

    @Override
    public IContextInformationValidator getContextInformationValidator() {
        return null;
    }
}
