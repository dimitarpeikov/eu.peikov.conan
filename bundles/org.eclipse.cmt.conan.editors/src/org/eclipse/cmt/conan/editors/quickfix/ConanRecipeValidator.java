package org.eclipse.cmt.conan.editors.quickfix;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IMarker;

/**
 * Pure validation engine for conanfile.txt and conanfile.py recipes.
 * Detects Conan 1.x legacy patterns and common misconfigurations and associates quick-fix metadata.
 */
public final class ConanRecipeValidator {

    public static final String FIX_CONAN2_IMPORT = "fix.conan2.import";
    public static final String FIX_TOOL_REQUIRES_SECTION = "fix.conan2.tool_requires";
    public static final String FIX_CMAKE_GENERATORS = "fix.conan2.cmake_generators";
    public static final String FIX_ADD_CMAKE_LAYOUT = "fix.conan2.add_cmake_layout";
    public static final String FIX_APPEND_VERSION = "fix.conan2.append_version";
    public static final String FIX_ALIGN_VERSION_CONFLICT = "fix.conan2.align_version_conflict";

    public record ValidationIssue(
            int lineNumber,
            int severity,
            String message,
            String fixId,
            String replacement) {
    }

    private ConanRecipeValidator() {
    }

    public static List<ValidationIssue> validate(String fileName, String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        return "conanfile.py".equals(fileName) ? validatePy(content) : validateTxt(content);
    }

    public static List<ValidationIssue> validateTxt(String content) {
        List<ValidationIssue> issues = new ArrayList<>();
        String[] lines = content.split("\\R", -1);
        String section = "";
        boolean hasCMakeGen = false;
        boolean hasLayout = false;

        for (int i = 0; i < lines.length; i++) {
            int lineNum = i + 1;
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                section = trimmed.substring(1, trimmed.length() - 1).trim().toLowerCase();
                if ("build_requires".equals(section)) {
                    issues.add(new ValidationIssue(
                            lineNum,
                            IMarker.SEVERITY_WARNING,
                            "Section '[build_requires]' is deprecated in Conan 2.x; use '[tool_requires]'.",
                            FIX_TOOL_REQUIRES_SECTION,
                            "[tool_requires]"));
                } else if ("layout".equals(section)) {
                    hasLayout = true;
                }
                continue;
            }

            if ("generators".equals(section)) {
                if ("cmake".equals(trimmed) || "cmake_find_package".equals(trimmed)
                        || "cmake_find_package_multi".equals(trimmed)) {
                    issues.add(new ValidationIssue(
                            lineNum,
                            IMarker.SEVERITY_ERROR,
                            "Generator '" + trimmed + "' was removed in Conan 2.x; replace with CMakeDeps & CMakeToolchain.",
                            FIX_CMAKE_GENERATORS,
                            "CMakeDeps\nCMakeToolchain"));
                }
                if ("CMakeToolchain".equals(trimmed) || "CMakeDeps".equals(trimmed)) {
                    hasCMakeGen = true;
                }
            } else if ("requires".equals(section) || "tool_requires".equals(section) || "test_requires".equals(section)) {
                String clean = trimmed.contains("#") ? trimmed.substring(0, trimmed.indexOf('#')).trim() : trimmed;
                if (!clean.contains("/")) {
                    issues.add(new ValidationIssue(
                            lineNum,
                            IMarker.SEVERITY_ERROR,
                            "Invalid Conan package reference '" + clean + "': expected 'name/version'.",
                            FIX_APPEND_VERSION,
                            clean + "/1.0.0"));
                }
            }
        }

        if (hasCMakeGen && !hasLayout) {
            issues.add(new ValidationIssue(
                    lines.length,
                    IMarker.SEVERITY_WARNING,
                    "CMake generators detected without '[layout]'. Consider adding 'cmake_layout'.",
                    FIX_ADD_CMAKE_LAYOUT,
                    "\n[layout]\ncmake_layout\n"));
        }
        return issues;
    }

    public static List<ValidationIssue> validatePy(String content) {
        List<ValidationIssue> issues = new ArrayList<>();
        String[] lines = content.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNum = i + 1;
            String trimmed = lines[i].trim();
            if (trimmed.startsWith("from conans import")) {
                issues.add(new ValidationIssue(
                        lineNum,
                        IMarker.SEVERITY_ERROR,
                        "Conan 1.x import 'from conans import ...' is not supported in Conan 2.x; use 'from conan import ConanFile'.",
                        FIX_CONAN2_IMPORT,
                        "from conan import ConanFile"));
            }
            if (trimmed.contains("\"cmake_find_package\"") || trimmed.contains("'cmake_find_package'")) {
                issues.add(new ValidationIssue(
                        lineNum,
                        IMarker.SEVERITY_ERROR,
                        "Conan 1.x generator 'cmake_find_package' was removed in Conan 2.x; use CMakeDeps and CMakeToolchain.",
                        FIX_CMAKE_GENERATORS,
                        "    generators = \"CMakeDeps\", \"CMakeToolchain\""));
            }
        }
        return issues;
    }
}
