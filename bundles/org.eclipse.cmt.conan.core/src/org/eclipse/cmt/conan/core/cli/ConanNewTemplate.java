package org.eclipse.cmt.conan.core.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Catalog of official Conan 2.x `conan new` built-in templates, plus custom user template
 * and legacy `conanfile.txt` consumer-only options.
 */
public enum ConanNewTemplate {

    CMAKE_EXE(
            "cmake_exe",
            "cmake_exe — CMake Application (conanfile.py, Recommended)",
            "Conan 2.x CMake executable package with conanfile.py, CMakeLists.txt, src/, and test_package/.",
            true, true, true, true),
    CMAKE_LIB(
            "cmake_lib",
            "cmake_lib — CMake Library (conanfile.py)",
            "Conan 2.x CMake library package with shared/fPIC options, headers, package_info(), and test_package/.",
            true, true, true, true),
    HEADER_LIB(
            "header_lib",
            "header_lib — Header-Only C++ Library (conanfile.py)",
            "Conan 2.x header-only library package with include/ headers and CMake test_package/.",
            true, true, true, true),
    BASIC(
            "basic",
            "basic — Minimal Recipe (conanfile.py)",
            "Minimal starter conanfile.py without build-system boilerplate.",
            true, true, false, false),
    MESON_EXE(
            "meson_exe",
            "meson_exe — Meson Application (conanfile.py)",
            "Conan 2.x Meson executable package with meson.build and test_package/.",
            true, true, true, false),
    MESON_LIB(
            "meson_lib",
            "meson_lib — Meson Library (conanfile.py)",
            "Conan 2.x Meson library package with meson.build and test_package/.",
            true, true, true, false),
    BAZEL_7_EXE(
            "bazel_7_exe",
            "bazel_7_exe — Bazel 7 Application (conanfile.py)",
            "Conan 2.x Bazel 7 executable package with MODULE.bazel / BUILD and test_package/.",
            true, true, true, false),
    BAZEL_7_LIB(
            "bazel_7_lib",
            "bazel_7_lib — Bazel 7 Library (conanfile.py)",
            "Conan 2.x Bazel 7 library package with MODULE.bazel / BUILD and test_package/.",
            true, true, true, false),
    BAZEL_EXE(
            "bazel_exe",
            "bazel_exe — Bazel 6 Application (conanfile.py)",
            "Conan 2.x Bazel 6 executable package with WORKSPACE / BUILD and test_package/.",
            true, true, true, false),
    BAZEL_LIB(
            "bazel_lib",
            "bazel_lib — Bazel 6 Library (conanfile.py)",
            "Conan 2.x Bazel 6 library package with WORKSPACE / BUILD and test_package/.",
            true, true, true, false),
    AUTOTOOLS_EXE(
            "autotools_exe",
            "autotools_exe — Autotools Application (conanfile.py)",
            "Conan 2.x Autotools (configure.ac / Makefile.am) executable package with test_package/.",
            true, true, true, false),
    AUTOTOOLS_LIB(
            "autotools_lib",
            "autotools_lib — Autotools Library (conanfile.py)",
            "Conan 2.x Autotools (configure.ac / Makefile.am) library package with test_package/.",
            true, true, true, false),
    MSBUILD_EXE(
            "msbuild_exe",
            "msbuild_exe — Visual Studio / MSBuild Application (conanfile.py)",
            "Conan 2.x MSBuild / Visual Studio executable project and test_package/.",
            true, true, true, false),
    MSBUILD_LIB(
            "msbuild_lib",
            "msbuild_lib — Visual Studio / MSBuild Library (conanfile.py)",
            "Conan 2.x MSBuild / Visual Studio library project and test_package/.",
            true, true, true, false),
    PREMAKE_EXE(
            "premake_exe",
            "premake_exe — Premake Application (conanfile.py)",
            "Conan 2.x Premake executable project and test_package/.",
            true, true, true, false),
    PREMAKE_LIB(
            "premake_lib",
            "premake_lib — Premake Library (conanfile.py)",
            "Conan 2.x Premake library project and test_package/.",
            true, true, true, false),
    QBS_LIB(
            "qbs_lib",
            "qbs_lib — Qbs Library (conanfile.py)",
            "Conan 2.x Qbs library package and test_package/.",
            true, true, true, false),
    ALIAS(
            "alias",
            "alias — Alias Package (conanfile.py)",
            "Conan 2.x alias recipe pointing to another package version (define target=<version>, e.g. target=1.0.0).",
            true, true, false, false),
    LOCAL_RECIPES_INDEX(
            "local_recipes_index",
            "local_recipes_index — Local Recipes Index Repository",
            "Scaffolds a Conan 2.x local-recipes-index folder repository for local/offline recipes.",
            true, true, false, false),
    WORKSPACE(
            "workspace",
            "workspace — Conan 2.x Multi-Package Workspace",
            "Scaffolds a Conan 2.x multi-package editable workspace (conanws.py / editable packages).",
            true, false, false, false),
    CUSTOM(
            "custom",
            "Custom Conan Template (name in CONAN_HOME or folder path)...",
            "Runs `conan new <custom-template>` using a template in <CONAN_HOME>/templates/command/new/ or an absolute path.",
            true, true, true, false),
    CONANFILE_TXT(
            "conanfile_txt",
            "conanfile.txt — Consumer Only (No Package Publishing)",
            "Simple consumer-only conanfile.txt (cannot be built with `conan create` or pushed to Nexus/Local Registry).",
            false, false, false, true);

    private final String templateId;
    private final String displayLabel;
    private final String description;
    private final boolean conanNewBacked;
    private final boolean acceptsNameVersion;
    private final boolean supportsTestPackage;
    private final boolean cmakeBased;

    ConanNewTemplate(
            String templateId,
            String displayLabel,
            String description,
            boolean conanNewBacked,
            boolean acceptsNameVersion,
            boolean supportsTestPackage,
            boolean cmakeBased) {
        this.templateId = templateId;
        this.displayLabel = displayLabel;
        this.description = description;
        this.conanNewBacked = conanNewBacked;
        this.acceptsNameVersion = acceptsNameVersion;
        this.supportsTestPackage = supportsTestPackage;
        this.cmakeBased = cmakeBased;
    }

    public String getTemplateId() {
        return templateId;
    }

    public String getDisplayLabel() {
        return displayLabel;
    }

    public String getDescription() {
        return description;
    }

    public boolean isConanNewBacked() {
        return conanNewBacked;
    }

    public boolean acceptsNameVersion() {
        return acceptsNameVersion;
    }

    public boolean supportsTestPackage() {
        return supportsTestPackage;
    }

    public boolean isCmakeBased() {
        return cmakeBased;
    }

    public boolean isLibrary() {
        return this == CMAKE_LIB
                || this == HEADER_LIB
                || this == MESON_LIB
                || this == BAZEL_7_LIB
                || this == BAZEL_LIB
                || this == AUTOTOOLS_LIB
                || this == MSBUILD_LIB
                || this == PREMAKE_LIB
                || this == QBS_LIB;
    }

    public static String sanitizePackageName(String rawName) {
        if (rawName == null) {
            return "conan_pkg";
        }
        String safe = rawName.trim().toLowerCase()
                .replaceAll("[^a-z0-9_-]+", "_")
                .replaceAll("^[_-]+|[_-]+$", "");
        return safe.isBlank() ? "conan_pkg" : safe;
    }

    /**
     * Builds the `conan new ...` CLI argument list for the selected template.
     */
    public static List<String> buildConanNewArgs(
            ConanNewTemplate template,
            String customTemplateRef,
            String packageName,
            String version,
            List<String> requires,
            Map<String, String> extraDefines,
            boolean force) {
        if (template == null || !template.isConanNewBacked()) {
            throw new IllegalArgumentException("Template is not backed by `conan new`: " + template);
        }
        String resolvedTemplate = template == CUSTOM
                ? (customTemplateRef == null ? "" : customTemplateRef.trim())
                : template.getTemplateId();
        if (resolvedTemplate.isBlank()) {
            throw new IllegalArgumentException("Custom template name or folder path is required.");
        }

        List<String> args = new ArrayList<>();
        args.add("new");
        args.add(resolvedTemplate);

        Map<String, String> mergedDefines = new LinkedHashMap<>();
        if (extraDefines != null) {
            mergedDefines.putAll(extraDefines);
        }

        if (template.acceptsNameVersion()) {
            String pkg = sanitizePackageName(packageName);
            String ver = (version == null || version.isBlank()) ? "0.1.0" : version.trim();
            args.add("-d");
            args.add("name=" + pkg);
            args.add("-d");
            args.add("version=" + ver);
            mergedDefines.remove("name");
            mergedDefines.remove("version");
        }

        if (template == ALIAS && !mergedDefines.containsKey("target")) {
            mergedDefines.put("target", "1.0.0");
        }

        if (requires != null && template != WORKSPACE && template != ALIAS && template != LOCAL_RECIPES_INDEX) {
            for (String req : requires) {
                if (req != null && !req.isBlank()) {
                    args.add("-d");
                    args.add("requires=" + req.trim());
                }
            }
        }

        for (Map.Entry<String, String> entry : mergedDefines.entrySet()) {
            String k = entry.getKey() == null ? "" : entry.getKey().trim();
            String v = entry.getValue() == null ? "" : entry.getValue().trim();
            if (!k.isEmpty()) {
                args.add("-d");
                args.add(k + "=" + v);
            }
        }

        if (force) {
            args.add("--force");
        }
        args.add("-cc");
        args.add("core:non_interactive=True");
        return args;
    }

    /**
     * Parses newline- or comma-separated `key=value` definitions for `conan new -d`.
     */
    public static Map<String, String> parseExtraDefines(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return map;
        }
        for (String line : text.split("[,\\r\\n]+")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                String k = trimmed.substring(0, eq).trim();
                String v = trimmed.substring(eq + 1).trim();
                if (!k.isEmpty()) {
                    map.put(k, v);
                }
            }
        }
        return map;
    }

    public static ConanNewTemplate fromTemplateId(String templateId) {
        if (templateId == null || templateId.isBlank()) {
            return CMAKE_EXE;
        }
        String key = templateId.trim();
        for (ConanNewTemplate tpl : values()) {
            if (tpl.templateId.equalsIgnoreCase(key) || tpl.name().equalsIgnoreCase(key)) {
                return tpl;
            }
        }
        return CMAKE_EXE;
    }

    /**
     * Patches dummy {@code #include "<pkg>.h"} and {@code <pkg>();} calls generated by
     * {@code conan new ... -d requires=<pkg>/<ver>} for well-known ConanCenter libraries
     * whose real headers/APIs differ from Conan's tutorial placeholder naming.
     */
    public static String patchGeneratedSourceForKnownDependencies(
            String content,
            String packageName,
            String version,
            List<String> requires) {
        if (content == null || content.isEmpty() || requires == null || requires.isEmpty()) {
            return content;
        }
        Set<String> depNames = new LinkedHashSet<>();
        for (String req : requires) {
            if (req == null || req.isBlank()) {
                continue;
            }
            String trimmed = req.trim();
            int slash = trimmed.indexOf('/');
            String name = (slash > 0 ? trimmed.substring(0, slash) : trimmed).trim().toLowerCase();
            if (!name.isEmpty()) {
                depNames.add(name);
            }
        }
        String pkgLabel = sanitizePackageName(packageName);
        String verLabel = (version == null || version.isBlank()) ? "0.1.0" : version.trim();

        String updated = content;
        if (depNames.contains("fmt")) {
            updated = updated.replace("#include \"fmt.h\"", "#include <fmt/core.h>");
            updated = replaceStandaloneCall(updated, "fmt",
                    "fmt::print(\"" + pkgLabel + "/" + verLabel + ": Hello from fmt!\\n\");");
        }
        if (depNames.contains("spdlog")) {
            updated = updated.replace("#include \"spdlog.h\"", "#include <spdlog/spdlog.h>");
            updated = replaceStandaloneCall(updated, "spdlog",
                    "spdlog::info(\"" + pkgLabel + "/" + verLabel + ": Hello from spdlog!\");");
        }
        if (depNames.contains("nlohmann_json")) {
            updated = updated.replace("#include \"nlohmann_json.h\"", "#include <nlohmann/json.hpp>");
            updated = replaceStandaloneCall(updated, "nlohmann_json",
                    "(void)nlohmann::json::object();");
        }
        return updated;
    }

    private static String replaceStandaloneCall(String source, String fnName, String replacement) {
        Pattern p = Pattern.compile("(?m)^([ \\t]*)" + Pattern.quote(fnName) + "\\(\\s*\\);[ \\t]*$");
        return p.matcher(source).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + replacement));
    }

    /**
     * Scans generated C/C++ source and header files under {@code src/} and {@code include/}
     * in {@code projectDir} after {@code conan new} and patches placeholder includes/calls
     * for known ConanCenter libraries so the generated project compiles immediately.
     *
     * @return number of files updated
     */
    public static int patchGeneratedSources(
            Path projectDir,
            String packageName,
            String version,
            List<String> requires) {
        if (projectDir == null || !Files.isDirectory(projectDir) || requires == null || requires.isEmpty()) {
            return 0;
        }
        int modified = 0;
        for (String subdir : List.of("src", "include")) {
            Path dir = projectDir.resolve(subdir);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir, 4)) {
                List<Path> files = walk.filter(Files::isRegularFile)
                        .filter(ConanNewTemplate::isCppSourceOrHeader)
                        .toList();
                for (Path file : files) {
                    String original = Files.readString(file, StandardCharsets.UTF_8);
                    String patched = patchGeneratedSourceForKnownDependencies(original, packageName, version, requires);
                    if (!original.equals(patched)) {
                        Files.writeString(file, patched, StandardCharsets.UTF_8);
                        modified++;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return modified;
    }

    private static boolean isCppSourceOrHeader(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        return name.endsWith(".cpp") || name.endsWith(".cc") || name.endsWith(".cxx")
                || name.endsWith(".c") || name.endsWith(".h") || name.endsWith(".hpp") || name.endsWith(".hh");
    }

    /**
     * Discovers user-installed custom `conan new` templates in `<conanHome>/templates/command/new/`.
     */
    public static List<String> discoverUserTemplates(Path conanHome) {
        if (conanHome == null) {
            return List.of();
        }
        Path templatesDir = conanHome.resolve("templates").resolve("command").resolve("new");
        if (!Files.isDirectory(templatesDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(templatesDir)) {
            return stream
                    .filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }
}
