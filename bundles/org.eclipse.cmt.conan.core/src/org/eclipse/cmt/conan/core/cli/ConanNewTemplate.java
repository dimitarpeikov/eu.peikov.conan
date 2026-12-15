package org.eclipse.cmt.conan.core.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
