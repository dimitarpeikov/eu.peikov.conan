package org.eclipse.cmt.conan.editors.assist;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanProjectModel;
import org.eclipse.cmt.conan.core.updates.ConanPackageCatalogService;
import org.eclipse.cmt.conan.core.updates.ConanVersionRange;
import org.eclipse.cmt.conan.core.updates.SemVer;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.contentassist.CompletionProposal;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContentAssistProcessor;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.eclipse.jface.text.contentassist.IContextInformationValidator;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

/**
 * Context-aware autocomplete processor for conanfile.txt and conanfile.py.
 * Supports two-stage Conan dependency completion:
 * <ol>
 *   <li>Package name selection inside {@code self.requires("...")} / {@code [requires]}</li>
 *   <li>Version &amp; range selection after {@code <pkg>/}: exact ({@code fmt/11.0.2}),
 *       patch range ({@code fmt/11.0}), bounded range ({@code fmt/[<12.0>=11.0]}),
 *       plus updated-format proposals when newer versions are available</li>
 * </ol>
 */
public class ConanContentAssistProcessor implements IContentAssistProcessor {

    private static final Pattern PY_REQUIRES_QUOTED = Pattern.compile(
            "(?:self\\.(?:requires|tool_requires|test_requires)\\s*\\(|\\b(?:requires|tool_requires|test_requires)\\s*=\\s*[\\(\\[]?)\\s*([\"'])([^\"']*)");

    private static final List<String> POPULAR_PACKAGES = List.of(
            "fmt", "spdlog", "nlohmann_json", "gtest", "benchmark", "catch2",
            "boost", "zlib", "openssl", "protobuf", "grpc", "eigen", "cmake", "ninja");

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

    /**
     * Parsed dependency editing context on the current line.
     *
     * @param refStartOffset  document offset where the {@code pkg/version} token begins (inside quotes for Python)
     * @param refLength       full length of the existing {@code pkg/version} token inside the quotes / on the line
     * @param packageName     typed package name (or prefix before {@code /})
     * @param versionSpec     full existing version/range after {@code /} (empty if before {@code /})
     * @param versionTypedPrefix portion of version/range typed up to the cursor
     * @param inVersionStage  true when the cursor is positioned after {@code <pkg>/}
     */
    public record DependencyContext(
            int refStartOffset,
            int refLength,
            String packageName,
            String versionSpec,
            String versionTypedPrefix,
            boolean inVersionStage) {
    }

    private final boolean pythonMode;

    public ConanContentAssistProcessor(boolean pythonMode) {
        this.pythonMode = pythonMode;
    }

    @Override
    public ICompletionProposal[] computeCompletionProposals(ITextViewer viewer, int offset) {
        IDocument doc = viewer.getDocument();

        // Check if cursor is inside a dependency reference (e.g. self.requires("fmt/[<12.0>=11.0]"))
        DependencyContext depCtx = extractDependencyContext(doc, offset, pythonMode);
        if (depCtx != null) {
            List<ICompletionProposal> depProposals = computeDependencyProposals(depCtx);
            if (!depProposals.isEmpty()) {
                return depProposals.toArray(ICompletionProposal[]::new);
            }
        }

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

    private List<ICompletionProposal> computeDependencyProposals(DependencyContext ctx) {
        List<ICompletionProposal> proposals = new ArrayList<>();
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        ConanPackageCatalogService catalog = core != null ? core.getPackageCatalogService() : null;

        if (!ctx.inVersionStage()) {
            // Stage 1: Package selection
            String pkgPrefix = ctx.packageName().toLowerCase();
            Set<String> packages = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            packages.addAll(POPULAR_PACKAGES);
            if (catalog != null) {
                packages.addAll(catalog.getSnapshot().getAllPackageNames());
            }
            if (core != null && core.getWorkspaceManager() != null) {
                for (ConanProjectModel m : core.getWorkspaceManager().getAllModels()) {
                    if (m.getRecipeInfo() != null && !m.getRecipeInfo().packageName().isBlank()) {
                        packages.add(m.getRecipeInfo().packageName());
                    }
                }
            }

            // Interactive dialog proposal at top
            proposals.add(new DialogSelectionProposal(
                    ctx.refStartOffset(),
                    ctx.refLength(),
                    ctx.packageName(),
                    ctx.versionSpec(),
                    "Select Conan Package & Version Range..."));

            for (String pkg : packages) {
                if (!pkgPrefix.isEmpty() && !pkg.toLowerCase().contains(pkgPrefix)) {
                    continue;
                }
                List<String> versions = catalog != null
                        ? catalog.getSnapshot().getMergedVersionsForPackage(pkg)
                        : List.of();
                String versionHint = versions.isEmpty()
                        ? "Enter '/' after package name to pick version or range"
                        : "Available versions (" + versions.size() + "): latest " + versions.get(0);
                String replacement = pkg + "/";
                proposals.add(new CompletionProposal(
                        replacement,
                        ctx.refStartOffset(),
                        ctx.refLength(),
                        replacement.length(),
                        null,
                        pkg + "/  (select version or range next)",
                        null,
                        versionHint));
            }
            return proposals;
        }

        // Stage 2: Version / Range selection after "<pkg>/"
        String pkg = ctx.packageName();
        List<String> versions = catalog != null
                ? catalog.getOrFetchPackageVersions(pkg, true, new NullProgressMonitor())
                : List.of();

        // Always offer the interactive dialog (supports live remote fetch + custom range builder)
        proposals.add(new DialogSelectionProposal(
                ctx.refStartOffset(),
                ctx.refLength(),
                pkg,
                ctx.versionSpec(),
                "Select Version / Range for '" + pkg + "' (Exact, Patch, Range)..."));

        Set<String> seenRefs = new LinkedHashSet<>();

        // 1. If an existing version/range has updates, show tailored updated-format proposals first
        ConanVersionRange currentRange = ConanVersionRange.parse(ctx.versionSpec());
        if (currentRange.isValid() && !versions.isEmpty()) {
            ConanVersionRange.EvaluationResult eval = currentRange.evaluate(versions, null);
            for (ConanVersionRange.VersionProposal p : eval.proposals()) {
                String fullRef = pkg + "/" + p.versionSpec();
                if (seenRefs.add(fullRef) && matchesVersionFilter(p.versionSpec(), ctx.versionTypedPrefix())) {
                    String tag = p.inRangeUpdate() ? "[Update in range] " : "[New release] ";
                    proposals.add(new CompletionProposal(
                            fullRef,
                            ctx.refStartOffset(),
                            ctx.refLength(),
                            fullRef.length(),
                            null,
                            tag + pkg + "/" + p.label(),
                            null,
                            p.description()));
                }
            }
        }

        // 2. General selection proposals (bounded range, patch range, exact versions)
        for (ConanVersionRange.VersionProposal p : ConanVersionRange.buildSelectionProposals(pkg, versions)) {
            String fullRef = pkg + "/" + p.versionSpec();
            if (seenRefs.add(fullRef) && matchesVersionFilter(p.versionSpec(), ctx.versionTypedPrefix())) {
                proposals.add(new CompletionProposal(
                        fullRef,
                        ctx.refStartOffset(),
                        ctx.refLength(),
                        fullRef.length(),
                        null,
                        p.label(),
                        null,
                        p.description()));
            }
        }

        // 3. If no versions are available (e.g. offline), derive format templates from this package's own version
        if (versions.isEmpty()) {
            for (String[] tpl : buildFallbackFormatTemplates(pkg, ctx.versionSpec())) {
                proposals.add(new CompletionProposal(
                        tpl[0],
                        ctx.refStartOffset(),
                        ctx.refLength(),
                        tpl[0].length(),
                        null,
                        tpl[1],
                        null,
                        tpl[2]));
            }
        }

        return proposals;
    }

    /**
     * Builds format-template completions derived from the target package's own current version
     * (never another package's versions), used only when offline or when remotes return no versions.
     */
    public static List<String[]> buildFallbackFormatTemplates(String pkg, String currentSpec) {
        ConanVersionRange parsed = ConanVersionRange.parse(currentSpec);
        SemVer base = parsed.getExactVersion() != null
                ? parsed.getExactVersion()
                : (parsed.getLowerBound() != null ? parsed.getLowerBound() : new SemVer(1, 0, 0, "", "1.0.0"));

        String bounded = ConanVersionRange.formatMajorBoundedRange(base, true);
        String patchShort = ConanVersionRange.formatPatchShort(base);
        String patchTilde = ConanVersionRange.formatPatchTildeRange(base);
        String exact = base.getRaw();

        return List.of(
                new String[] { pkg + "/" + bounded, pkg + "/" + bounded + "  [Range template]", "Bounded version range for " + pkg },
                new String[] { pkg + "/" + patchShort, pkg + "/" + patchShort + "  [Patch range template]", "Patch version range (" + patchShort + ".x) for " + pkg },
                new String[] { pkg + "/" + patchTilde, pkg + "/" + patchTilde + "  [Conan tilde patch range]", "Conan 2.x tilde patch range for " + pkg },
                new String[] { pkg + "/" + exact, pkg + "/" + exact + "  [Exact version]", "Exact semantic version for " + pkg }
        );
    }

    private static boolean matchesVersionFilter(String candidateSpec, String typedPrefix) {
        if (typedPrefix == null || typedPrefix.isEmpty()) {
            return true;
        }
        // When user has already typed a complete existing spec (e.g., "[<12.0>=11.0]"), show all proposals
        if (ConanVersionRange.parse(typedPrefix).isValid()) {
            return true;
        }
        return candidateSpec.toLowerCase().contains(typedPrefix.toLowerCase());
    }

    /**
     * Parses the dependency reference context at {@code offset} on the current line.
     */
    public static DependencyContext extractDependencyContext(IDocument doc, int offset, boolean pythonMode) {
        if (doc == null || offset < 0 || offset > doc.getLength()) {
            return null;
        }
        try {
            int lineIdx = doc.getLineOfOffset(offset);
            IRegion lineInfo = doc.getLineInformation(lineIdx);
            int lineStart = lineInfo.getOffset();
            String line = doc.get(lineStart, lineInfo.getLength());
            int col = offset - lineStart;

            if (pythonMode) {
                return extractPythonDependencyContext(line, lineStart, col);
            }
            return extractTxtDependencyContext(doc, lineIdx, line, lineStart, col);
        } catch (Exception e) {
            return null;
        }
    }

    public static DependencyContext extractPythonDependencyContext(String line, int lineStartOffset, int col) {
        if (line == null || col < 0 || col > line.length()) {
            return null;
        }
        Matcher m = PY_REQUIRES_QUOTED.matcher(line);
        while (m.find()) {
            int contentStart = m.start(2);
            int contentEnd = m.end(2);
            if (col >= contentStart && col <= contentEnd) {
                String fullContent = m.group(2);
                String beforeCursor = line.substring(contentStart, col);
                return buildContextFromToken(lineStartOffset + contentStart, fullContent, beforeCursor);
            }
        }
        return null;
    }

    private static DependencyContext extractTxtDependencyContext(
            IDocument doc,
            int lineIdx,
            String line,
            int lineStartOffset,
            int col) throws Exception {
        // Verify we are inside a [requires], [tool_requires], or [test_requires] section
        String section = "";
        for (int i = lineIdx - 1; i >= 0; i--) {
            IRegion r = doc.getLineInformation(i);
            String t = doc.get(r.getOffset(), r.getLength()).trim();
            if (t.startsWith("[") && t.endsWith("]")) {
                section = t.substring(1, t.length() - 1).trim().toLowerCase();
                break;
            }
        }
        if (!"requires".equals(section) && !"tool_requires".equals(section) && !"test_requires".equals(section)) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.startsWith("#") || trimmed.startsWith("[")) {
            return null;
        }
        int leadingSpaces = 0;
        while (leadingSpaces < line.length() && Character.isWhitespace(line.charAt(leadingSpaces))) {
            leadingSpaces++;
        }
        int commentIdx = line.indexOf('#');
        int tokenEnd = commentIdx >= 0 ? commentIdx : line.length();
        while (tokenEnd > leadingSpaces && Character.isWhitespace(line.charAt(tokenEnd - 1))) {
            tokenEnd--;
        }
        if (col < leadingSpaces) {
            return null;
        }
        String fullContent = line.substring(leadingSpaces, Math.max(leadingSpaces, tokenEnd));
        int cursorEnd = Math.min(col, line.length());
        String beforeCursor = line.substring(leadingSpaces, Math.max(leadingSpaces, cursorEnd));
        return buildContextFromToken(lineStartOffset + leadingSpaces, fullContent, beforeCursor);
    }

    private static DependencyContext buildContextFromToken(int tokenStartOffset, String fullContent, String beforeCursor) {
        int fullSlash = fullContent.indexOf('/');
        int cursorSlash = beforeCursor.indexOf('/');
        if (cursorSlash >= 0) {
            String pkg = beforeCursor.substring(0, cursorSlash).trim();
            String fullVer = fullSlash >= 0 ? fullContent.substring(fullSlash + 1).trim() : "";
            String typedVer = beforeCursor.substring(cursorSlash + 1).trim();
            return new DependencyContext(tokenStartOffset, fullContent.length(), pkg, fullVer, typedVer, true);
        }
        String pkgPrefix = beforeCursor.trim();
        String fullVer = fullSlash >= 0 ? fullContent.substring(fullSlash + 1).trim() : "";
        return new DependencyContext(tokenStartOffset, fullContent.length(), pkgPrefix, fullVer, "", false);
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
        return new char[] { '[', '.', '/', '"', '\'' };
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

    /**
     * Completion proposal that opens {@link ConanDependencyVersionDialog} and writes the chosen
     * {@code package/version} reference directly into the document.
     */
    static final class DialogSelectionProposal implements ICompletionProposal {

        private final int replaceOffset;
        private final int replaceLength;
        private final String initialPkg;
        private final String initialSpec;
        private final String displayLabel;
        private int newCursorOffset;

        DialogSelectionProposal(
                int replaceOffset,
                int replaceLength,
                String initialPkg,
                String initialSpec,
                String displayLabel) {
            this.replaceOffset = replaceOffset;
            this.replaceLength = replaceLength;
            this.initialPkg = initialPkg;
            this.initialSpec = initialSpec;
            this.displayLabel = displayLabel;
            this.newCursorOffset = replaceOffset + replaceLength;
        }

        @Override
        public void apply(IDocument document) {
            Shell shell = Display.getCurrent() != null ? Display.getCurrent().getActiveShell() : null;
            ConanDependencyVersionDialog dlg = new ConanDependencyVersionDialog(shell, initialPkg, initialSpec, List.of());
            if (dlg.open() == Window.OK && !dlg.getSelectedPackageName().isBlank() && !dlg.getSelectedVersionSpec().isBlank()) {
                String replacement = dlg.getSelectedFullReference();
                try {
                    document.replace(replaceOffset, replaceLength, replacement);
                    newCursorOffset = replaceOffset + replacement.length();
                } catch (Exception ignored) {
                }
            }
        }

        @Override
        public Point getSelection(IDocument document) {
            return new Point(newCursorOffset, 0);
        }

        @Override
        public String getAdditionalProposalInfo() {
            return "Opens the interactive Conan package & version selector (exact, patch range, bounded range, and update proposals).";
        }

        @Override
        public String getDisplayString() {
            return displayLabel;
        }

        @Override
        public Image getImage() {
            return null;
        }

        @Override
        public IContextInformation getContextInformation() {
            return null;
        }
    }
}
