package org.eclipse.cmt.conan.core.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.json.ConanJson;

/**
 * Persists per-project GTest/GMock/test_package and Google Benchmark results in the Eclipse workspace
 * plugin state directory ({@code test-results.json}) so consecutive runs accumulate across tabs and
 * survive Eclipse restarts.
 */
public class ConanTestResultsStore {

    public static final String RESULTS_FILE_NAME = "test-results.json";

    private final Path stateFile;
    private final Map<String, ProjectTestResults> resultsByProject = new LinkedHashMap<>();
    private String lastActiveProject = "";

    public ConanTestResultsStore(Path stateDir) {
        this.stateFile = stateDir != null ? stateDir.resolve(RESULTS_FILE_NAME) : null;
        loadFromDisk();
    }

    public synchronized ProjectTestResults recordRun(
            ConanTestRunSummary run,
            boolean updatesTests,
            boolean updatesBenchmarks) {
        return recordRun(run, updatesTests, updatesBenchmarks, System.currentTimeMillis());
    }

    public synchronized ProjectTestResults recordRun(
            ConanTestRunSummary run,
            boolean updatesTests,
            boolean updatesBenchmarks,
            long timestampEpochMs) {
        if (run == null || run.projectName() == null || run.projectName().isBlank()) {
            return ProjectTestResults.empty("");
        }
        String projectName = run.projectName();
        ProjectTestResults current = resultsByProject.getOrDefault(projectName, ProjectTestResults.empty(projectName));
        ProjectTestResults merged = current.merge(run, updatesTests, updatesBenchmarks, timestampEpochMs);
        resultsByProject.put(projectName, merged);
        lastActiveProject = projectName;
        saveToDisk();
        return merged;
    }

    public synchronized Optional<ProjectTestResults> getResults(String projectName) {
        if (projectName == null || projectName.isBlank()) {
            return Optional.empty();
        }
        ProjectTestResults r = resultsByProject.get(projectName);
        return (r != null && r.hasAnyResults()) ? Optional.of(r) : Optional.empty();
    }

    public synchronized Map<String, ProjectTestResults> getAllResults() {
        return new LinkedHashMap<>(resultsByProject);
    }

    public synchronized String getLastActiveProject() {
        return lastActiveProject;
    }

    public synchronized void clearProjectResults(String projectName) {
        if (projectName == null || projectName.isBlank()) {
            return;
        }
        if (resultsByProject.remove(projectName) != null) {
            if (projectName.equals(lastActiveProject)) {
                lastActiveProject = resultsByProject.keySet().stream().findFirst().orElse("");
            }
            saveToDisk();
        }
    }

    public synchronized void clearAllResults() {
        if (!resultsByProject.isEmpty() || !lastActiveProject.isEmpty()) {
            resultsByProject.clear();
            lastActiveProject = "";
            saveToDisk();
        }
    }

    private void loadFromDisk() {
        if (stateFile == null || !Files.isRegularFile(stateFile)) {
            return;
        }
        try {
            String json = Files.readString(stateFile, StandardCharsets.UTF_8);
            deserializeInto(json, resultsByProject);
            Map<String, Object> root = ConanJson.parseObject(json);
            this.lastActiveProject = ConanJson.asString(root.get("lastActiveProject"), "");
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed loading persisted Conan test results from " + stateFile, e);
        }
    }

    private void saveToDisk() {
        if (stateFile == null) {
            return;
        }
        try {
            Path parent = stateFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String json = serialize(resultsByProject, lastActiveProject);
            Path tmp = stateFile.resolveSibling(RESULTS_FILE_NAME + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Path tmp = stateFile.resolveSibling(RESULTS_FILE_NAME + ".tmp");
                if (Files.exists(tmp)) {
                    Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException ignored) {
                ConanCorePlugin.logWarning("Failed saving persisted Conan test results to " + stateFile, e);
            }
        }
    }

    public static String serialize(Map<String, ProjectTestResults> results, String lastActiveProject) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("version", 1);
        root.put("lastActiveProject", lastActiveProject != null ? lastActiveProject : "");

        Map<String, Object> projectsObj = new LinkedHashMap<>();
        if (results != null) {
            for (Map.Entry<String, ProjectTestResults> entry : results.entrySet()) {
                ProjectTestResults r = entry.getValue();
                if (r == null || !r.hasAnyResults()) {
                    continue;
                }
                Map<String, Object> projObj = new LinkedHashMap<>();
                projObj.put("projectName", r.projectName());
                if (r.lastTestRun() != null) {
                    projObj.put("lastTestRun", serializeTestRun(r.lastTestRun()));
                    projObj.put("lastTestRunEpochMs", r.lastTestRunEpochMs());
                }
                if (r.lastBenchmarkRun() != null) {
                    projObj.put("lastBenchmarkRun", serializeBenchmarkRun(r.lastBenchmarkRun()));
                    projObj.put("lastBenchmarkRunEpochMs", r.lastBenchmarkRunEpochMs());
                }
                projectsObj.put(entry.getKey(), projObj);
            }
        }
        root.put("projects", projectsObj);
        return ConanJson.stringify(root);
    }

    public static Map<String, ProjectTestResults> deserialize(String json) {
        Map<String, ProjectTestResults> map = new LinkedHashMap<>();
        deserializeInto(json, map);
        return map;
    }

    private static void deserializeInto(String json, Map<String, ProjectTestResults> target) {
        if (json == null || json.isBlank()) {
            return;
        }
        Map<String, Object> root = ConanJson.parseObject(json);
        Map<String, Object> projectsObj = ConanJson.asObject(root.get("projects"));
        for (Map.Entry<String, Object> entry : projectsObj.entrySet()) {
            Map<String, Object> projObj = ConanJson.asObject(entry.getValue());
            String projectName = ConanJson.asString(projObj.get("projectName"), entry.getKey());
            ConanTestRunSummary testRun = deserializeTestRun(projectName, projObj.get("lastTestRun"));
            long testTs = asLong(projObj.get("lastTestRunEpochMs"), 0L);
            ConanTestRunSummary benchRun = deserializeBenchmarkRun(projectName, projObj.get("lastBenchmarkRun"));
            long benchTs = asLong(projObj.get("lastBenchmarkRunEpochMs"), 0L);
            ProjectTestResults r = new ProjectTestResults(projectName, testRun, testTs, benchRun, benchTs);
            if (r.hasAnyResults()) {
                target.put(projectName, r);
            }
        }
    }

    private static Map<String, Object> serializeTestRun(ConanTestRunSummary run) {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("runKind", nonNull(run.runKind()));
        obj.put("exitCode", run.exitCode());
        List<Map<String, Object>> cases = new ArrayList<>();
        if (run.testCases() != null) {
            for (ConanTestCaseResult tc : run.testCases()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("suiteName", nonNull(tc.suiteName()));
                c.put("testName", nonNull(tc.testName()));
                c.put("status", tc.status() != null ? tc.status().name() : ConanTestCaseResult.Status.PASSED.name());
                c.put("durationMs", tc.durationMs());
                c.put("failureMessage", nonNull(tc.failureMessage()));
                c.put("filePath", nonNull(tc.filePath()));
                c.put("lineNumber", tc.lineNumber());
                cases.add(c);
            }
        }
        obj.put("testCases", cases);
        return obj;
    }

    private static Map<String, Object> serializeBenchmarkRun(ConanTestRunSummary run) {
        Map<String, Object> obj = new LinkedHashMap<>();
        obj.put("runKind", nonNull(run.runKind()));
        obj.put("exitCode", run.exitCode());
        List<Map<String, Object>> benches = new ArrayList<>();
        if (run.benchmarks() != null) {
            for (ConanBenchmarkResult b : run.benchmarks()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", nonNull(b.name()));
                m.put("iterations", b.iterations());
                m.put("realTime", finite(b.realTime()));
                m.put("cpuTime", finite(b.cpuTime()));
                m.put("timeUnit", nonNull(b.timeUnit()));
                m.put("itemsPerSecond", finite(b.itemsPerSecond()));
                m.put("bytesPerSecond", finite(b.bytesPerSecond()));
                benches.add(m);
            }
        }
        obj.put("benchmarks", benches);
        return obj;
    }

    private static ConanTestRunSummary deserializeTestRun(String projectName, Object raw) {
        Map<String, Object> obj = ConanJson.asObject(raw);
        if (obj.isEmpty()) {
            return null;
        }
        String runKind = ConanJson.asString(obj.get("runKind"), "GTest / GMock");
        int exitCode = (int) asLong(obj.get("exitCode"), 0L);
        List<ConanTestCaseResult> cases = new ArrayList<>();
        for (Object item : ConanJson.asArray(obj.get("testCases"))) {
            Map<String, Object> c = ConanJson.asObject(item);
            if (c.isEmpty()) {
                continue;
            }
            ConanTestCaseResult.Status status;
            try {
                status = ConanTestCaseResult.Status.valueOf(ConanJson.asString(c.get("status"), "PASSED"));
            } catch (IllegalArgumentException e) {
                status = ConanTestCaseResult.Status.PASSED;
            }
            cases.add(new ConanTestCaseResult(
                    ConanJson.asString(c.get("suiteName"), ""),
                    ConanJson.asString(c.get("testName"), ""),
                    status,
                    asLong(c.get("durationMs"), 0L),
                    ConanJson.asString(c.get("failureMessage"), ""),
                    ConanJson.asString(c.get("filePath"), ""),
                    (int) asLong(c.get("lineNumber"), 0L)));
        }
        return new ConanTestRunSummary(projectName, runKind, exitCode, List.copyOf(cases), List.of(), "");
    }

    private static ConanTestRunSummary deserializeBenchmarkRun(String projectName, Object raw) {
        Map<String, Object> obj = ConanJson.asObject(raw);
        if (obj.isEmpty()) {
            return null;
        }
        String runKind = ConanJson.asString(obj.get("runKind"), "Google Benchmark");
        int exitCode = (int) asLong(obj.get("exitCode"), 0L);
        List<ConanBenchmarkResult> benches = new ArrayList<>();
        for (Object item : ConanJson.asArray(obj.get("benchmarks"))) {
            Map<String, Object> m = ConanJson.asObject(item);
            if (m.isEmpty()) {
                continue;
            }
            benches.add(new ConanBenchmarkResult(
                    ConanJson.asString(m.get("name"), ""),
                    asLong(m.get("iterations"), 0L),
                    asDouble(m.get("realTime"), 0.0),
                    asDouble(m.get("cpuTime"), 0.0),
                    ConanJson.asString(m.get("timeUnit"), "ns"),
                    asDouble(m.get("itemsPerSecond"), 0.0),
                    asDouble(m.get("bytesPerSecond"), 0.0)));
        }
        return new ConanTestRunSummary(projectName, runKind, exitCode, List.of(), List.copyOf(benches), "");
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }

    private static double finite(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }

    private static long asLong(Object val, long def) {
        if (val instanceof Number n) {
            return n.longValue();
        }
        if (val instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    private static double asDouble(Object val, double def) {
        if (val instanceof Number n) {
            return n.doubleValue();
        }
        if (val instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }
}
