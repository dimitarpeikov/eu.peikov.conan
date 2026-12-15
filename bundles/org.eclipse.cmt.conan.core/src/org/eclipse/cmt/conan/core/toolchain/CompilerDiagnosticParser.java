package org.eclipse.cmt.conan.core.toolchain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses GCC, Clang, and CMake diagnostic output lines so local and remote SSH builds
 * can publish clickable Eclipse problem markers onto workspace source files.
 */
public final class CompilerDiagnosticParser {

    // Matches: /path/or/src/main.cpp:42:10: error: expected ';' before '}' token
    private static final Pattern GCC_CLANG_DIAG = Pattern.compile(
            "^(.+?):(\\d+)(?::(\\d+))?:\\s*(fatal error|error|warning|note):\\s*(.+)$");

    // Matches: CMake Error at CMakeLists.txt:12 (find_package):
    private static final Pattern CMAKE_DIAG = Pattern.compile(
            "^CMake\\s+(Error|Warning)(?:\\s+\\([^)]*\\))?\\s+at\\s+(.+?):(\\d+).*?:\\s*(.*)$");

    public enum Severity {
        ERROR,
        WARNING,
        INFO
    }

    public record Diagnostic(
            String filePath,
            int lineNumber,
            int column,
            Severity severity,
            String message) {
    }

    private CompilerDiagnosticParser() {
    }

    public static List<Diagnostic> parse(String output, String baseDirToStrip) {
        List<Diagnostic> result = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return result;
        }
        String normalizedBase = normalizeBase(baseDirToStrip);
        String[] lines = output.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) {
                continue;
            }
            Matcher gcc = GCC_CLANG_DIAG.matcher(line);
            if (gcc.matches()) {
                String path = toRelativePath(gcc.group(1).trim(), normalizedBase);
                int lineNo = safeParseInt(gcc.group(2), 1);
                int col = gcc.group(3) != null ? safeParseInt(gcc.group(3), 1) : 1;
                String kind = gcc.group(4);
                Severity sev = switch (kind) {
                    case "warning" -> Severity.WARNING;
                    case "note" -> Severity.INFO;
                    default -> Severity.ERROR;
                };
                if (sev != Severity.INFO) {
                    result.add(new Diagnostic(path, lineNo, col, sev, gcc.group(5).trim()));
                }
                continue;
            }

            Matcher cmake = CMAKE_DIAG.matcher(line);
            if (cmake.matches()) {
                Severity sev = "Warning".equalsIgnoreCase(cmake.group(1)) ? Severity.WARNING : Severity.ERROR;
                String path = toRelativePath(cmake.group(2).trim(), normalizedBase);
                int lineNo = safeParseInt(cmake.group(3), 1);
                String msg = cmake.group(4).trim();
                if (msg.isEmpty() && i + 1 < lines.length) {
                    msg = lines[i + 1].trim();
                }
                result.add(new Diagnostic(path, lineNo, 1, sev, "CMake: " + msg));
            }
        }
        return result;
    }

    private static String normalizeBase(String base) {
        if (base == null || base.isBlank()) {
            return "";
        }
        String norm = base.replace('\\', '/');
        return norm.endsWith("/") ? norm : norm + "/";
    }

    private static String toRelativePath(String path, String normalizedBase) {
        String norm = path.replace('\\', '/');
        if (!normalizedBase.isEmpty() && norm.startsWith(normalizedBase)) {
            return norm.substring(normalizedBase.length());
        }
        if (norm.startsWith("./")) {
            return norm.substring(2);
        }
        return norm;
    }

    private static int safeParseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
