package org.eclipse.cmt.conan.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Conan 2.x conanfile.txt and conanfile.py recipes to extract metadata,
 * requirements (with 1-based line numbers), generators, and layouts.
 */
public final class ConanRecipeParser {

    private static final Pattern PY_NAME = Pattern.compile("^\\s*name\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PY_VERSION = Pattern.compile("^\\s*version\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PY_CALL_REQUIRES = Pattern.compile("self\\.(requires|tool_requires|test_requires)\\(\\s*[\"']([^\"']+)[\"']");
    private static final Pattern PY_ATTR_REQUIRES = Pattern.compile("^\\s*(requires|tool_requires|test_requires)\\s*=\\s*(.+)$");
    private static final Pattern PY_ATTR_GENERATORS = Pattern.compile("^\\s*generators\\s*=\\s*(.+)$");
    private static final Pattern QUOTED_STRING = Pattern.compile("[\"']([^\"']+)[\"']");

    private ConanRecipeParser() {
    }

    public static ConanRecipeInfo parse(String fileName, String content) {
        if ("conanfile.py".equals(fileName)) {
            return parsePython(content);
        }
        return parseTxt(content);
    }

    public static ConanRecipeInfo parseTxt(String content) {
        List<ConanRequirement> requirements = new ArrayList<>();
        List<String> generators = new ArrayList<>();
        String layout = "";

        if (content == null || content.isBlank()) {
            return new ConanRecipeInfo("conanfile.txt", "", "", requirements, generators, layout);
        }

        String section = "";
        String[] lines = content.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNum = i + 1;
            String line = stripComment(lines[i]).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim().toLowerCase();
                continue;
            }
            switch (section) {
                case "requires" -> addParsedReq(requirements, line, lineNum, ConanRequirement.Kind.REQUIRES);
                case "tool_requires", "build_requires" ->
                        addParsedReq(requirements, line, lineNum, ConanRequirement.Kind.TOOL_REQUIRES);
                case "test_requires" -> addParsedReq(requirements, line, lineNum, ConanRequirement.Kind.TEST_REQUIRES);
                case "generators" -> generators.add(line);
                case "layout" -> layout = line;
                default -> {
                    // Other sections ([options], [imports], etc.)
                }
            }
        }
        return new ConanRecipeInfo("conanfile.txt", "", "", requirements, generators, layout);
    }

    public static ConanRecipeInfo parsePython(String content) {
        String name = "";
        String version = "";
        List<ConanRequirement> requirements = new ArrayList<>();
        List<String> generators = new ArrayList<>();
        String layout = "";

        if (content == null || content.isBlank()) {
            return new ConanRecipeInfo("conanfile.py", name, version, requirements, generators, layout);
        }

        String[] lines = content.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            int lineNum = i + 1;
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }

            Matcher nameMatcher = PY_NAME.matcher(line);
            if (nameMatcher.find() && name.isEmpty()) {
                name = nameMatcher.group(1);
            }

            Matcher verMatcher = PY_VERSION.matcher(line);
            if (verMatcher.find() && version.isEmpty()) {
                version = verMatcher.group(1);
            }

            Matcher callMatcher = PY_CALL_REQUIRES.matcher(line);
            if (callMatcher.find()) {
                ConanRequirement.Kind kind = toKind(callMatcher.group(1));
                addParsedReq(requirements, callMatcher.group(2), lineNum, kind);
                continue;
            }

            Matcher attrReqMatcher = PY_ATTR_REQUIRES.matcher(line);
            if (attrReqMatcher.find()) {
                ConanRequirement.Kind kind = toKind(attrReqMatcher.group(1));
                Matcher strMatcher = QUOTED_STRING.matcher(attrReqMatcher.group(2));
                while (strMatcher.find()) {
                    addParsedReq(requirements, strMatcher.group(1), lineNum, kind);
                }
                continue;
            }

            Matcher genMatcher = PY_ATTR_GENERATORS.matcher(line);
            if (genMatcher.find()) {
                Matcher strMatcher = QUOTED_STRING.matcher(genMatcher.group(1));
                while (strMatcher.find()) {
                    generators.add(strMatcher.group(1));
                }
            }
            if (trimmed.contains("CMakeToolchain(")) {
                addIfMissing(generators, "CMakeToolchain");
            }
            if (trimmed.contains("CMakeDeps(")) {
                addIfMissing(generators, "CMakeDeps");
            }
            if (trimmed.contains("cmake_layout(")) {
                layout = "cmake_layout";
            } else if (trimmed.contains("basic_layout(")) {
                layout = "basic_layout";
            }
        }
        return new ConanRecipeInfo("conanfile.py", name, version, requirements, generators, layout);
    }

    private static ConanRequirement.Kind toKind(String keyword) {
        return switch (keyword) {
            case "tool_requires" -> ConanRequirement.Kind.TOOL_REQUIRES;
            case "test_requires" -> ConanRequirement.Kind.TEST_REQUIRES;
            default -> ConanRequirement.Kind.REQUIRES;
        };
    }

    private static void addParsedReq(
            List<ConanRequirement> list,
            String ref,
            int lineNumber,
            ConanRequirement.Kind kind) {
        ConanRequirement req = ConanRequirement.parseReference(ref, lineNumber, kind);
        if (req != null) {
            list.add(req);
        }
    }

    private static void addIfMissing(List<String> list, String value) {
        if (!list.contains(value)) {
            list.add(value);
        }
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash >= 0 ? line.substring(0, hash) : line;
    }
}
