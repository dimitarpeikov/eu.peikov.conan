package org.eclipse.cmt.conan.core.preferences;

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

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;

/**
 * Manages global key-value default properties applied when creating new Conan C++ projects
 * (for example {@code license}, {@code author}, {@code version}, {@code url}, {@code homepage},
 * {@code description}, {@code topics}, or custom template keys).
 */
public final class ConanNewProjectDefaults {

    public static final String DEFAULT_VERSION = "0.1.0";

    private static final Pattern PYTHON_IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final Pattern CLASS_HEADER = Pattern.compile("^([ \\t]*)class\\s+[A-Za-z_][A-Za-z0-9_]*\\s*\\(.*\\)\\s*:\\s*(?:#.*)?$");
    private static final Pattern LINE_WITH_ENDING = Pattern.compile("([^\\r\\n]*)(\\r\\n|\\n|\\r|$)");

    private static final Set<String> METADATA_ANCHOR_KEYS = Set.of(
            "name", "version", "package_type", "license", "author", "url", "homepage", "description", "topics");

    private ConanNewProjectDefaults() {
    }

    /**
     * Returns the built-in starter key-value map shown initially and on Restore Defaults.
     * Blank values are skipped during template substitution until filled in by the user.
     */
    public static Map<String, String> builtInDefaults() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("version", DEFAULT_VERSION);
        map.put("license", "MIT");
        map.put("author", "");
        map.put("url", "");
        map.put("description", "");
        return map;
    }

    /**
     * Common Conan 2.x recipe metadata keys offered as quick-add entries in the preference page.
     */
    public static List<String> standardKeys() {
        return List.of("version", "license", "author", "url", "homepage", "description", "topics");
    }

    /**
     * Loads the saved global new-project default properties (or {@link #builtInDefaults()} if none saved).
     */
    public static Map<String, String> load() {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        String raw = prefs.get(ConanPreferenceConstants.PREF_NEW_PROJECT_DEFAULTS_JSON, "");
        if (raw == null || raw.isBlank()) {
            return builtInDefaults();
        }
        return deserialize(raw);
    }

    /**
     * Persists the global new-project default properties to Eclipse preferences.
     */
    public static void save(Map<String, String> properties) {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_NEW_PROJECT_DEFAULTS_JSON, serialize(properties));
        ConanPreferenceStore.flush(prefs);
    }

    /**
     * Returns the configured default package version (or {@code "0.1.0"} when unset/blank).
     */
    public static String getDefaultVersion() {
        String ver = load().get("version");
        return (ver != null && !ver.isBlank()) ? ver.trim() : DEFAULT_VERSION;
    }

    public static String serialize(Map<String, String> properties) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> entries = new ArrayList<>();
        if (properties != null) {
            for (Map.Entry<String, String> e : properties.entrySet()) {
                String k = e.getKey() == null ? "" : e.getKey().trim();
                if (!k.isEmpty()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("key", k);
                    item.put("value", e.getValue() == null ? "" : e.getValue());
                    entries.add(item);
                }
            }
        }
        root.put("properties", entries);
        return ConanJson.stringify(root);
    }

    public static Map<String, String> deserialize(String json) {
        Map<String, String> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        try {
            Map<String, Object> root = ConanJson.parseObject(json);
            List<Object> arr = ConanJson.asArray(root.get("properties"));
            if (!arr.isEmpty()) {
                for (Object item : arr) {
                    Map<String, Object> obj = ConanJson.asObject(item);
                    String k = ConanJson.asString(obj.get("key"), "").trim();
                    if (!k.isEmpty()) {
                        result.put(k, ConanJson.asString(obj.get("value"), ""));
                    }
                }
                return result;
            }
            // Also accept plain key->value JSON object format
            for (Map.Entry<String, Object> e : root.entrySet()) {
                if (!"properties".equals(e.getKey()) && e.getValue() instanceof String s) {
                    String k = e.getKey().trim();
                    if (!k.isEmpty()) {
                        result.put(k, s);
                    }
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed deserializing Conan new-project default properties", e);
        }
        return result;
    }

    /**
     * Expands {@code ${name}} and {@code ${projectName}} placeholders inside a property value.
     */
    public static String expandPlaceholders(String rawValue, String packageName, String projectName) {
        if (rawValue == null || rawValue.isEmpty()) {
            return "";
        }
        String pkg = packageName != null ? packageName : "";
        String proj = projectName != null ? projectName : pkg;
        return rawValue
                .replace("${name}", pkg)
                .replace("${projectName}", proj);
    }

    /**
     * Merges configured defaults with per-wizard overrides, filtering out blank values and expanding
     * {@code ${name}} / {@code ${projectName}} placeholders.
     */
    public static Map<String, String> resolveEffectiveProperties(
            Map<String, String> globalDefaults,
            Map<String, String> wizardOverrides,
            String packageName,
            String projectName,
            String explicitVersion) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (globalDefaults != null) {
            for (Map.Entry<String, String> e : globalDefaults.entrySet()) {
                String k = e.getKey() != null ? e.getKey().trim() : "";
                String v = e.getValue() != null ? e.getValue().trim() : "";
                if (!k.isEmpty() && !v.isEmpty()) {
                    merged.put(k, expandPlaceholders(v, packageName, projectName));
                }
            }
        }
        if (wizardOverrides != null) {
            for (Map.Entry<String, String> e : wizardOverrides.entrySet()) {
                String k = e.getKey() != null ? e.getKey().trim() : "";
                String v = e.getValue() != null ? e.getValue().trim() : "";
                if (!k.isEmpty() && !v.isEmpty()) {
                    merged.put(k, expandPlaceholders(v, packageName, projectName));
                }
            }
        }
        if (explicitVersion != null && !explicitVersion.isBlank()) {
            merged.put("version", explicitVersion.trim());
        }
        return merged;
    }

    /**
     * Applies key-value properties to {@code conanfile.py} (and template placeholders in {@code conanfile.txt})
     * inside {@code projectDir}.
     *
     * @return number of recipe files modified
     */
    public static int applyToProject(
            Path projectDir,
            Map<String, String> properties,
            String packageName,
            String projectName,
            Set<String> excludedPythonKeys) {
        if (projectDir == null || !Files.isDirectory(projectDir) || properties == null || properties.isEmpty()) {
            return 0;
        }
        int modified = 0;

        Path pyFile = projectDir.resolve("conanfile.py");
        if (Files.isRegularFile(pyFile)) {
            try {
                String original = Files.readString(pyFile, StandardCharsets.UTF_8);
                String updated = applyToConanfilePy(original, properties, packageName, projectName, excludedPythonKeys);
                if (!original.equals(updated)) {
                    Files.writeString(pyFile, updated, StandardCharsets.UTF_8);
                    modified++;
                }
            } catch (IOException e) {
                ConanCorePlugin.logWarning("Failed applying new-project default properties to " + pyFile, e);
            }
        }

        Path txtFile = projectDir.resolve("conanfile.txt");
        if (Files.isRegularFile(txtFile)) {
            try {
                String original = Files.readString(txtFile, StandardCharsets.UTF_8);
                String updated = replaceTemplatePlaceholders(original, properties, packageName, projectName);
                if (!original.equals(updated)) {
                    Files.writeString(txtFile, updated, StandardCharsets.UTF_8);
                    modified++;
                }
            } catch (IOException e) {
                ConanCorePlugin.logWarning("Failed applying new-project default properties to " + txtFile, e);
            }
        }

        return modified;
    }

    /**
     * Replaces template placeholders ({@code ${key}} / {@code {{ key }}}) and updates or inserts
     * class-level attributes inside {@code conanfile.py} (such as {@code license = "MIT"},
     * {@code author = "..."}, {@code version = "0.1.0"}, {@code url = "..."}).
     */
    public static String applyToConanfilePy(
            String content,
            Map<String, String> properties,
            String packageName,
            String projectName,
            Set<String> excludedPythonKeys) {
        if (content == null || content.isBlank() || properties == null || properties.isEmpty()) {
            return content;
        }

        // 1. Replace explicit ${key} and {{ key }} template placeholders first
        String text = replaceTemplatePlaceholders(content, properties, packageName, projectName);

        // Normalize effective non-blank Python class attributes
        Map<String, String> attrs = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : properties.entrySet()) {
            String k = e.getKey() == null ? "" : e.getKey().trim();
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (k.isEmpty() || v.isEmpty()) {
                continue;
            }
            if (excludedPythonKeys != null && excludedPythonKeys.contains(k)) {
                continue;
            }
            if (!PYTHON_IDENTIFIER.matcher(k).matches()) {
                continue;
            }
            attrs.put(k, expandPlaceholders(v, packageName, projectName));
        }
        if (attrs.isEmpty()) {
            return text;
        }

        // Split lines preserving original line endings
        List<String> lines = new ArrayList<>();
        List<String> eols = new ArrayList<>();
        Matcher lm = LINE_WITH_ENDING.matcher(text);
        int pos = 0;
        String defaultEol = text.contains("\r\n") ? "\r\n" : "\n";
        while (pos < text.length() && lm.find(pos)) {
            lines.add(lm.group(1));
            eols.add(lm.group(2));
            pos = lm.end();
        }
        if (lines.isEmpty()) {
            return text;
        }

        // Locate the first class declaration (ConanFile subclass)
        int classLineIdx = -1;
        String classIndent = "";
        for (int i = 0; i < lines.size(); i++) {
            Matcher cm = CLASS_HEADER.matcher(lines.get(i));
            if (cm.matches()) {
                classLineIdx = i;
                classIndent = cm.group(1);
                break;
            }
        }
        if (classLineIdx < 0) {
            return text;
        }

        // Determine class body indentation (defaults to classIndent + 4 spaces)
        String bodyIndent = classIndent + "    ";
        for (int i = classLineIdx + 1; i < lines.size(); i++) {
            String l = lines.get(i);
            String trimmed = l.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String indent = leadingWhitespace(l);
            if (indent.length() > classIndent.length()) {
                bodyIndent = indent;
            }
            break;
        }

        // Pass 1: replace existing class-level attributes at bodyIndent
        Set<String> replacedKeys = new LinkedHashSet<>();
        int insertAfterIdx = classLineIdx;
        for (int i = classLineIdx + 1; i < lines.size(); i++) {
            String l = lines.get(i);
            String trimmed = l.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String indent = leadingWhitespace(l);
            if (indent.length() <= classIndent.length()) {
                // Exited class body
                break;
            }
            if (!indent.equals(bodyIndent)) {
                // Deeper indentation (inside a method or multiline block) -> do not touch
                continue;
            }
            if (trimmed.startsWith("def ")) {
                // Reached class methods; keep insertion point before methods
                continue;
            }
            String attrKey = extractAttributeKey(trimmed);
            if (attrKey != null) {
                if (METADATA_ANCHOR_KEYS.contains(attrKey)) {
                    insertAfterIdx = i;
                }
                if (attrs.containsKey(attrKey) && !replacedKeys.contains(attrKey)) {
                    lines.set(i, bodyIndent + attrKey + " = " + formatPythonValue(attrKey, attrs.get(attrKey)));
                    replacedKeys.add(attrKey);
                    insertAfterIdx = Math.max(insertAfterIdx, i);
                }
            }
        }

        // Pass 2: insert any configured properties that weren't already present in the class body
        List<String> toInsert = new ArrayList<>();
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            if (!replacedKeys.contains(e.getKey())) {
                toInsert.add(bodyIndent + e.getKey() + " = " + formatPythonValue(e.getKey(), e.getValue()));
            }
        }

        StringBuilder out = new StringBuilder(text.length() + toInsert.size() * 48);
        for (int i = 0; i < lines.size(); i++) {
            String eol = eols.get(i);
            if (i == insertAfterIdx && !toInsert.isEmpty()) {
                out.append(lines.get(i)).append(eol.isEmpty() ? defaultEol : eol);
                for (String ins : toInsert) {
                    out.append(ins).append(defaultEol);
                }
            } else {
                out.append(lines.get(i)).append(eol);
            }
        }
        return out.toString();
    }

    public static String replaceTemplatePlaceholders(
            String content,
            Map<String, String> properties,
            String packageName,
            String projectName) {
        if (content == null || content.isEmpty() || properties == null || properties.isEmpty()) {
            return content;
        }
        String result = content;
        for (Map.Entry<String, String> e : properties.entrySet()) {
            String k = e.getKey() == null ? "" : e.getKey().trim();
            String raw = e.getValue() == null ? "" : e.getValue().trim();
            if (k.isEmpty() || raw.isEmpty()) {
                continue;
            }
            String expanded = expandPlaceholders(raw, packageName, projectName);
            result = result.replace("${" + k + "}", expanded);
            Pattern jinjaPat = Pattern.compile("\\{\\{\\s*" + Pattern.quote(k) + "\\s*\\}\\}");
            result = jinjaPat.matcher(result).replaceAll(Matcher.quoteReplacement(expanded));
        }
        return result;
    }

    public static String formatPythonValue(String key, String rawValue) {
        String val = rawValue == null ? "" : rawValue.trim();
        if ("topics".equals(key)) {
            if ((val.startsWith("(") && val.endsWith(")")) || (val.startsWith("[") && val.endsWith("]"))) {
                return val;
            }
            String[] parts = val.split(",");
            List<String> items = new ArrayList<>();
            for (String p : parts) {
                String t = p.trim();
                if (!t.isEmpty()) {
                    items.add(quotePythonString(t));
                }
            }
            if (items.isEmpty()) {
                return "()";
            }
            if (items.size() == 1) {
                return "(" + items.get(0) + ",)";
            }
            return "(" + String.join(", ", items) + ")";
        }
        return quotePythonString(val);
    }

    private static String quotePythonString(String s) {
        String escaped = s.replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + escaped + "\"";
    }

    private static String leadingWhitespace(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return line.substring(0, i);
    }

    private static String extractAttributeKey(String trimmedLine) {
        int eq = trimmedLine.indexOf('=');
        if (eq <= 0) {
            return null;
        }
        // Ignore comparisons like ==, !=, <=, >=
        if (eq + 1 < trimmedLine.length() && trimmedLine.charAt(eq + 1) == '=') {
            return null;
        }
        char before = trimmedLine.charAt(eq - 1);
        if (before == '!' || before == '<' || before == '>') {
            return null;
        }
        String lhs = trimmedLine.substring(0, eq).trim();
        return PYTHON_IDENTIFIER.matcher(lhs).matches() ? lhs : null;
    }
}
