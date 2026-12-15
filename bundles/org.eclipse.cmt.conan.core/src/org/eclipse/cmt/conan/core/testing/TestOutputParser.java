package org.eclipse.cmt.conan.core.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.cmt.conan.core.json.ConanJson;

/**
 * Parses GoogleTest / GMock and Google Benchmark output (both console text and JSON formats).
 */
public final class TestOutputParser {

    private static final Pattern GTEST_RUN = Pattern.compile("^\\[\\s*RUN\\s*\\]\\s+([^.\\s]+)\\.(\\S+)");
    private static final Pattern GTEST_OK = Pattern.compile("^\\[\\s*OK\\s*\\]\\s+([^.\\s]+)\\.(\\S+)\\s*\\((\\d+)\\s*ms\\)");
    private static final Pattern GTEST_FAILED = Pattern.compile("^\\[\\s*FAILED\\s*\\]\\s+([^.\\s]+)\\.(\\S+)(?:\\s*\\((\\d+)\\s*ms\\))?");
    private static final Pattern GTEST_SKIPPED = Pattern.compile("^\\[\\s*SKIPPED\\s*\\]\\s+([^.\\s]+)\\.(\\S+)(?:\\s*\\((\\d+)\\s*ms\\))?");
    private static final Pattern GTEST_FAILURE_LOC = Pattern.compile("^(.+?):(\\d+):\\s*(Failure|error:.*)$");

    // Matches Google Benchmark console row:
    // BM_VectorPushBack/1024    1234 ns    1230 ns    567890
    private static final Pattern BENCH_ROW = Pattern.compile(
            "^(\\S+)\\s+([\\d.]+)\\s+(ns|us|ms|s)\\s+([\\d.]+)\\s+(ns|us|ms|s)\\s+(\\d+)(.*)$");

    private TestOutputParser() {
    }

    public static List<ConanTestCaseResult> parseGTestConsole(String output) {
        List<ConanTestCaseResult> results = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return results;
        }
        String currentFailureFile = "";
        int currentFailureLine = 0;
        StringBuilder failureBuf = new StringBuilder();
        boolean inTest = false;

        for (String rawLine : output.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (GTEST_RUN.matcher(line).find()) {
                inTest = true;
                currentFailureFile = "";
                currentFailureLine = 0;
                failureBuf.setLength(0);
                continue;
            }
            Matcher ok = GTEST_OK.matcher(line);
            if (ok.find()) {
                results.add(new ConanTestCaseResult(
                        ok.group(1), ok.group(2), ConanTestCaseResult.Status.PASSED,
                        parseLong(ok.group(3), 0), "", "", 0));
                inTest = false;
                continue;
            }
            Matcher skip = GTEST_SKIPPED.matcher(line);
            if (skip.find()) {
                results.add(new ConanTestCaseResult(
                        skip.group(1), skip.group(2), ConanTestCaseResult.Status.SKIPPED,
                        parseLong(skip.group(3), 0), "", "", 0));
                inTest = false;
                continue;
            }
            Matcher fail = GTEST_FAILED.matcher(line);
            if (fail.find()) {
                // Only add if this is the per-test line (not the summary footer line without duration when already recorded)
                String suite = fail.group(1);
                String name = fail.group(2);
                boolean alreadyRecorded = results.stream()
                        .anyMatch(r -> r.suiteName().equals(suite) && r.testName().equals(name));
                if (!alreadyRecorded) {
                    results.add(new ConanTestCaseResult(
                            suite,
                            name,
                            ConanTestCaseResult.Status.FAILED,
                            parseLong(fail.group(3), 0),
                            failureBuf.toString().trim(),
                            currentFailureFile,
                            currentFailureLine));
                }
                inTest = false;
                continue;
            }
            if (inTest) {
                Matcher loc = GTEST_FAILURE_LOC.matcher(line);
                if (loc.find() && currentFailureFile.isEmpty()) {
                    currentFailureFile = loc.group(1).trim();
                    currentFailureLine = (int) parseLong(loc.group(2), 1);
                }
                if (!line.startsWith("[")) {
                    if (!failureBuf.isEmpty()) {
                        failureBuf.append('\n');
                    }
                    failureBuf.append(line);
                }
            }
        }
        return results;
    }

    public static List<ConanTestCaseResult> parseGTestJson(String json) {
        List<ConanTestCaseResult> results = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return results;
        }
        int start = json.indexOf('{');
        if (start < 0) {
            return results;
        }
        Map<String, Object> root = ConanJson.parseObject(json.substring(start));
        for (Object suiteObj : ConanJson.asArray(root.get("testsuites"))) {
            Map<String, Object> suiteMap = ConanJson.asObject(suiteObj);
            String suiteName = ConanJson.asString(suiteMap.get("name"), "");
            for (Object tcObj : ConanJson.asArray(suiteMap.get("testsuite"))) {
                Map<String, Object> tc = ConanJson.asObject(tcObj);
                String testName = ConanJson.asString(tc.get("name"), "");
                String resultStr = ConanJson.asString(tc.get("result"), "COMPLETED");
                String timeStr = ConanJson.asString(tc.get("time"), "0s");
                long ms = parseGTestTimeToMs(timeStr);
                List<Object> failures = ConanJson.asArray(tc.get("failures"));
                ConanTestCaseResult.Status status;
                String failMsg = "";
                if ("SKIPPED".equalsIgnoreCase(resultStr) || "SUPPRESSED".equalsIgnoreCase(resultStr)) {
                    status = ConanTestCaseResult.Status.SKIPPED;
                } else if (!failures.isEmpty()) {
                    status = ConanTestCaseResult.Status.FAILED;
                    StringBuilder sb = new StringBuilder();
                    for (Object f : failures) {
                        Map<String, Object> fMap = ConanJson.asObject(f);
                        if (!sb.isEmpty()) {
                            sb.append('\n');
                        }
                        sb.append(ConanJson.asString(fMap.get("failure"), ""));
                    }
                    failMsg = sb.toString().trim();
                } else {
                    status = ConanTestCaseResult.Status.PASSED;
                }
                results.add(new ConanTestCaseResult(suiteName, testName, status, ms, failMsg, "", 0));
            }
        }
        return results;
    }

    public static List<ConanBenchmarkResult> parseGoogleBenchmarkJson(String json) {
        List<ConanBenchmarkResult> results = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return results;
        }
        int start = json.indexOf('{');
        if (start < 0) {
            return results;
        }
        try {
            Map<String, Object> root = ConanJson.parseObject(json.substring(start));
            for (Object bObj : ConanJson.asArray(root.get("benchmarks"))) {
                Map<String, Object> b = ConanJson.asObject(bObj);
                String name = ConanJson.asString(b.get("name"), "");
                long iterations = asLong(b.get("iterations"), 0);
                double realTime = asDouble(b.get("real_time"), 0.0);
                double cpuTime = asDouble(b.get("cpu_time"), 0.0);
                String unit = ConanJson.asString(b.get("time_unit"), "ns");
                double itemsPerSec = asDouble(b.get("items_per_second"), 0.0);
                double bytesPerSec = asDouble(b.get("bytes_per_second"), 0.0);
                if (!name.isBlank()) {
                    results.add(new ConanBenchmarkResult(name, iterations, realTime, cpuTime, unit, itemsPerSec, bytesPerSec));
                }
            }
        } catch (Exception ignored) {
            // Fallback to console table parser
        }
        return results;
    }

    public static List<ConanBenchmarkResult> parseGoogleBenchmarkConsole(String output) {
        List<ConanBenchmarkResult> results = new ArrayList<>();
        if (output == null || output.isBlank()) {
            return results;
        }
        for (String rawLine : output.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("-") || line.startsWith("Benchmark")) {
                continue;
            }
            Matcher m = BENCH_ROW.matcher(line);
            if (m.matches()) {
                String name = m.group(1);
                double realTime = parseDouble(m.group(2), 0.0);
                String unit = m.group(3);
                double cpuTime = parseDouble(m.group(4), 0.0);
                long iterations = parseLong(m.group(6), 0);
                results.add(new ConanBenchmarkResult(name, iterations, realTime, cpuTime, unit, 0.0, 0.0));
            }
        }
        return results;
    }

    public static List<ConanBenchmarkResult> parseGoogleBenchmarkAuto(String output) {
        List<ConanBenchmarkResult> jsonRes = parseGoogleBenchmarkJson(output);
        if (!jsonRes.isEmpty()) {
            return jsonRes;
        }
        return parseGoogleBenchmarkConsole(output);
    }

    private static long parseGTestTimeToMs(String timeStr) {
        if (timeStr == null || timeStr.isBlank()) {
            return 0;
        }
        String clean = timeStr.trim().replace("s", "");
        try {
            return Math.round(Double.parseDouble(clean) * 1000.0);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long parseLong(String s, long fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double parseDouble(String s, double fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long asLong(Object o, long fallback) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        return parseLong(o != null ? String.valueOf(o) : null, fallback);
    }

    private static double asDouble(Object o, double fallback) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        return parseDouble(o != null ? String.valueOf(o) : null, fallback);
    }
}
