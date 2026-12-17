package org.eclipse.cmt.conan.core.updates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser, evaluator, formatter, and update-proposal generator for Conan 2.x version specifications:
 * <ul>
 *   <li>Exact versions: {@code 11.0.2}</li>
 *   <li>Patch version ranges: {@code 11.0}, {@code 11.0.*}, {@code [~11.0]}, {@code [~11.0.2]}</li>
 *   <li>Bounded / compound Conan 2.x ranges: {@code [<12.0>=11.0]}, {@code [>=11.0 <12.0]},
 *       {@code [^11.0]}, {@code [>=11.0 <12.0 || >=13.0]}</li>
 * </ul>
 */
public final class ConanVersionRange {

    public enum FormatKind {
        EXACT,
        PATCH_RANGE,
        BOUNDED_RANGE,
        UNKNOWN
    }

    /**
     * Distinguishes update availability relative to a project's declared version specification:
     * <ul>
     *   <li>{@link #NEW_OUTSIDE_RANGE}: Indication A — a newer release exists outside the project's range</li>
     *   <li>{@link #NEW_IN_RANGE}: Indication B — a newer version exists within the project's range</li>
     *   <li>{@link #BOTH_IN_AND_OUTSIDE_RANGE}: Both A and B apply simultaneously</li>
     * </ul>
     */
    public enum UpdateIndication {
        UP_TO_DATE,
        NEW_IN_RANGE,
        NEW_OUTSIDE_RANGE,
        BOTH_IN_AND_OUTSIDE_RANGE
    }

    public record VersionProposal(
            String versionSpec,
            FormatKind formatKind,
            String label,
            String description,
            boolean inRangeUpdate) {
    }

    public record EvaluationResult(
            UpdateIndication indication,
            String currentSpec,
            String latestInRange,
            String latestOverall,
            SemVer.ChangeType overallChangeType,
            List<VersionProposal> proposals) {

        public boolean hasInRangeUpdate() {
            return indication == UpdateIndication.NEW_IN_RANGE
                    || indication == UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE;
        }

        public boolean hasOutsideRangeRelease() {
            return indication == UpdateIndication.NEW_OUTSIDE_RANGE
                    || indication == UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE;
        }

        public boolean hasAnyUpdate() {
            return indication != UpdateIndication.UP_TO_DATE;
        }
    }

    private enum Op {
        EQ, NE, LT, LE, GT, GE, TILDE, CARET, WILDCARD_ALL, WILDCARD_MAJOR, WILDCARD_MINOR
    }

    private record ComparatorTerm(Op op, SemVer version, int partCount) {
        boolean matches(SemVer candidate) {
            if (candidate == null) {
                return false;
            }
            return switch (op) {
                case EQ -> candidate.compareTo(version) == 0;
                case NE -> candidate.compareTo(version) != 0;
                case LT -> candidate.compareTo(version) < 0;
                case LE -> candidate.compareTo(version) <= 0;
                case GT -> candidate.compareTo(version) > 0;
                case GE -> candidate.compareTo(version) >= 0;
                case TILDE -> {
                    SemVer upper = partCount <= 1
                            ? new SemVer(version.getMajor() + 1, 0, 0, "", "")
                            : new SemVer(version.getMajor(), version.getMinor() + 1, 0, "", "");
                    yield candidate.compareTo(version) >= 0 && candidate.compareTo(upper) < 0;
                }
                case CARET -> {
                    SemVer upper;
                    if (version.getMajor() > 0) {
                        upper = new SemVer(version.getMajor() + 1, 0, 0, "", "");
                    } else if (version.getMinor() > 0) {
                        upper = new SemVer(0, version.getMinor() + 1, 0, "", "");
                    } else {
                        upper = new SemVer(0, 0, version.getPatch() + 1, "", "");
                    }
                    yield candidate.compareTo(version) >= 0 && candidate.compareTo(upper) < 0;
                }
                case WILDCARD_ALL -> true;
                case WILDCARD_MAJOR -> candidate.getMajor() == version.getMajor();
                case WILDCARD_MINOR -> candidate.getMajor() == version.getMajor()
                        && candidate.getMinor() == version.getMinor();
            };
        }
    }

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "(>=|<=|!=|>|<|=|~|\\^)?\\s*([0-9]+(?:\\.[0-9]+)*(?:\\.[*xX])?(?:-[A-Za-z0-9._-]+)?|[*xX])");

    private final String raw;
    private final FormatKind formatKind;
    private final List<List<ComparatorTerm>> orClauses;
    private final boolean includePreRelease;
    private final SemVer exactVersion;
    private final SemVer lowerBound;
    private final SemVer upperBound;
    private final boolean upperBoundExclusive;
    private final boolean upperFirstStyle;

    private ConanVersionRange(
            String raw,
            FormatKind formatKind,
            List<List<ComparatorTerm>> orClauses,
            boolean includePreRelease,
            SemVer exactVersion,
            SemVer lowerBound,
            SemVer upperBound,
            boolean upperBoundExclusive,
            boolean upperFirstStyle) {
        this.raw = raw;
        this.formatKind = formatKind;
        this.orClauses = orClauses;
        this.includePreRelease = includePreRelease;
        this.exactVersion = exactVersion;
        this.lowerBound = lowerBound;
        this.upperBound = upperBound;
        this.upperBoundExclusive = upperBoundExclusive;
        this.upperFirstStyle = upperFirstStyle;
    }

    public static ConanVersionRange parse(String spec) {
        if (spec == null || spec.isBlank()) {
            return new ConanVersionRange("", FormatKind.UNKNOWN, List.of(), false, null, null, null, true, true);
        }
        String trimmed = spec.trim();

        // Bracketed Conan 2.x range: e.g. [<12.0>=11.0], [>=11.0 <12.0], [~11.0], [^11.0], [*]
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            String inner = trimmed.substring(1, trimmed.length() - 1).trim();
            boolean includePre = false;
            String lowerInner = inner.toLowerCase();
            int preIdx = lowerInner.indexOf("include_prerelease");
            if (preIdx >= 0) {
                includePre = true;
                int commaIdx = inner.lastIndexOf(',', preIdx);
                inner = (commaIdx >= 0 ? inner.substring(0, commaIdx) : inner.substring(0, preIdx)).trim();
            }

            List<List<ComparatorTerm>> orClauses = new ArrayList<>();
            SemVer minBound = null;
            SemVer maxBound = null;
            boolean maxExclusive = true;
            boolean seenUpperBeforeLower = false;
            boolean seenLower = false;
            boolean seenUpper = false;
            boolean onlyTildeOrMinorWildcard = true;

            String[] orParts = inner.split("\\|\\|");
            for (String clauseStr : orParts) {
                List<ComparatorTerm> terms = new ArrayList<>();
                Matcher m = TOKEN_PATTERN.matcher(clauseStr);
                while (m.find()) {
                    String opStr = m.group(1) != null ? m.group(1).trim() : "";
                    String verStr = m.group(2).trim();
                    ComparatorTerm term = buildTerm(opStr, verStr);
                    if (term != null) {
                        terms.add(term);
                        if (term.op() != Op.TILDE && term.op() != Op.WILDCARD_MINOR) {
                            onlyTildeOrMinorWildcard = false;
                        }
                        if (term.op() == Op.GE || term.op() == Op.GT || term.op() == Op.TILDE || term.op() == Op.CARET) {
                            seenLower = true;
                            if (minBound == null || term.version().compareTo(minBound) < 0) {
                                minBound = term.version();
                            }
                        }
                        if (term.op() == Op.LT || term.op() == Op.LE) {
                            if (!seenLower && !seenUpper) {
                                seenUpperBeforeLower = true;
                            }
                            seenUpper = true;
                            if (maxBound == null || term.version().compareTo(maxBound) > 0) {
                                maxBound = term.version();
                                maxExclusive = (term.op() == Op.LT);
                            }
                        }
                        if (term.op() == Op.TILDE && term.version() != null) {
                            SemVer u = term.partCount() <= 1
                                    ? new SemVer(term.version().getMajor() + 1, 0, 0, "", "")
                                    : new SemVer(term.version().getMajor(), term.version().getMinor() + 1, 0, "", "");
                            if (maxBound == null || u.compareTo(maxBound) > 0) {
                                maxBound = u;
                                maxExclusive = true;
                            }
                        }
                    }
                }
                if (!terms.isEmpty()) {
                    orClauses.add(terms);
                }
            }
            if (orClauses.isEmpty()) {
                return new ConanVersionRange(trimmed, FormatKind.UNKNOWN, List.of(), includePre, null, null, null, true, true);
            }
            FormatKind kind = (orClauses.size() == 1 && orClauses.get(0).size() == 1 && onlyTildeOrMinorWildcard)
                    ? FormatKind.PATCH_RANGE
                    : FormatKind.BOUNDED_RANGE;
            return new ConanVersionRange(
                    trimmed, kind, orClauses, includePre, null, minBound, maxBound, maxExclusive, seenUpperBeforeLower);
        }

        // Unbracketed wildcard like 11.0.* or 11.0.x
        if (trimmed.endsWith(".*") || trimmed.endsWith(".x") || trimmed.endsWith(".X")) {
            ComparatorTerm term = buildTerm("", trimmed);
            if (term != null) {
                SemVer upper = term.op() == Op.WILDCARD_MAJOR
                        ? new SemVer(term.version().getMajor() + 1, 0, 0, "", "")
                        : new SemVer(term.version().getMajor(), term.version().getMinor() + 1, 0, "", "");
                return new ConanVersionRange(
                        trimmed,
                        term.op() == Op.WILDCARD_MINOR ? FormatKind.PATCH_RANGE : FormatKind.BOUNDED_RANGE,
                        List.of(List.of(term)),
                        false,
                        null,
                        term.version(),
                        upper,
                        true,
                        true);
            }
        }

        // Unbracketed 2-part patch version range: e.g. "11.0" -> matches >= 11.0.0 && < 11.1.0
        SemVer parsed = SemVer.parse(trimmed);
        if (parsed != null) {
            int parts = countNumericParts(trimmed);
            if (parts == 2) {
                ComparatorTerm patchTerm = new ComparatorTerm(Op.WILDCARD_MINOR, parsed, 2);
                SemVer upper = new SemVer(parsed.getMajor(), parsed.getMinor() + 1, 0, "", "");
                return new ConanVersionRange(
                        trimmed,
                        FormatKind.PATCH_RANGE,
                        List.of(List.of(patchTerm)),
                        parsed.isPreRelease(),
                        null,
                        parsed,
                        upper,
                        true,
                        true);
            }
            ComparatorTerm eqTerm = new ComparatorTerm(Op.EQ, parsed, parts);
            return new ConanVersionRange(
                    trimmed,
                    FormatKind.EXACT,
                    List.of(List.of(eqTerm)),
                    parsed.isPreRelease(),
                    parsed,
                    parsed,
                    parsed,
                    false,
                    true);
        }

        return new ConanVersionRange(trimmed, FormatKind.UNKNOWN, List.of(), false, null, null, null, true, true);
    }

    private static ComparatorTerm buildTerm(String opStr, String verStr) {
        if ("*".equals(verStr) || "x".equalsIgnoreCase(verStr)) {
            return new ComparatorTerm(Op.WILDCARD_ALL, new SemVer(0, 0, 0, "", "*"), 0);
        }
        if (verStr.endsWith(".*") || verStr.endsWith(".x") || verStr.endsWith(".X")) {
            String base = verStr.substring(0, verStr.length() - 2);
            SemVer v = SemVer.parse(base);
            if (v == null) {
                return null;
            }
            int parts = countNumericParts(base);
            return new ComparatorTerm(parts <= 1 ? Op.WILDCARD_MAJOR : Op.WILDCARD_MINOR, v, parts);
        }
        SemVer v = SemVer.parse(verStr);
        if (v == null) {
            return null;
        }
        int parts = countNumericParts(verStr);
        Op op = switch (opStr) {
            case ">=" -> Op.GE;
            case "<=" -> Op.LE;
            case ">" -> Op.GT;
            case "<" -> Op.LT;
            case "!=" -> Op.NE;
            case "~" -> Op.TILDE;
            case "^" -> Op.CARET;
            default -> Op.EQ;
        };
        return new ComparatorTerm(op, v, parts);
    }

    private static int countNumericParts(String ver) {
        String core = ver;
        int dash = core.indexOf('-');
        if (dash >= 0) {
            core = core.substring(0, dash);
        }
        int plus = core.indexOf('+');
        if (plus >= 0) {
            core = core.substring(0, plus);
        }
        return core.split("\\.").length;
    }

    public String getRaw() {
        return raw;
    }

    public FormatKind getFormatKind() {
        return formatKind;
    }

    public boolean isValid() {
        return formatKind != FormatKind.UNKNOWN && !orClauses.isEmpty();
    }

    public boolean isRange() {
        return formatKind == FormatKind.PATCH_RANGE || formatKind == FormatKind.BOUNDED_RANGE;
    }

    public SemVer getExactVersion() {
        return exactVersion;
    }

    public SemVer getLowerBound() {
        return lowerBound;
    }

    public SemVer getUpperBound() {
        return upperBound;
    }

    public boolean isUpperBoundExclusive() {
        return upperBoundExclusive;
    }

    public boolean matches(String versionStr) {
        return matches(SemVer.parse(versionStr));
    }

    public boolean matches(SemVer candidate) {
        if (candidate == null || orClauses.isEmpty()) {
            return false;
        }
        if (candidate.isPreRelease() && !includePreRelease) {
            return false;
        }
        for (List<ComparatorTerm> clause : orClauses) {
            boolean allOk = true;
            for (ComparatorTerm term : clause) {
                if (!term.matches(candidate)) {
                    allOk = false;
                    break;
                }
            }
            if (allOk) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluates available versions against this version specification, computing:
     * <ul>
     *   <li>Indication B ({@link UpdateIndication#NEW_IN_RANGE}): a newer version within the declared range</li>
     *   <li>Indication A ({@link UpdateIndication#NEW_OUTSIDE_RANGE}): a newer release outside the declared range</li>
     *   <li>Tailored format update proposals</li>
     * </ul>
     *
     * @param availableVersions candidate versions available in repositories
     * @param installedVersion  optional resolved/installed version for this project (may be null/blank)
     */
    public EvaluationResult evaluate(List<String> availableVersions, String installedVersion) {
        if (!isValid() || availableVersions == null || availableVersions.isEmpty()) {
            return new EvaluationResult(UpdateIndication.UP_TO_DATE, raw, null, null, SemVer.ChangeType.NONE, List.of());
        }

        List<SemVer> stableSorted = sortVersionsDescending(availableVersions, includePreRelease);
        if (stableSorted.isEmpty()) {
            return new EvaluationResult(UpdateIndication.UP_TO_DATE, raw, null, null, SemVer.ChangeType.NONE, List.of());
        }

        SemVer latestOverall = stableSorted.get(0);
        SemVer latestInRange = null;
        for (SemVer v : stableSorted) {
            if (matches(v)) {
                latestInRange = v;
                break;
            }
        }

        SemVer installed = SemVer.parse(installedVersion);
        boolean hasInRangeUpdate = false;
        boolean hasOutsideRangeRelease = false;

        if (formatKind == FormatKind.EXACT && exactVersion != null) {
            if (latestOverall.compareTo(exactVersion) > 0) {
                hasOutsideRangeRelease = true;
            }
        } else {
            // Range or patch-range
            if (latestInRange != null) {
                if (installed != null && matches(installed)) {
                    hasInRangeUpdate = latestInRange.compareTo(installed) > 0;
                } else if (lowerBound != null) {
                    // Compare against declared lower bound (e.g., [<12.0>=11.0] with 11.2.0 available)
                    hasInRangeUpdate = latestInRange.compareTo(lowerBound) > 0;
                }
            }
            SemVer referenceCeiling = latestInRange != null
                    ? latestInRange
                    : (lowerBound != null ? lowerBound : new SemVer(0, 0, 0, "", "0.0.0"));
            if (!matches(latestOverall) && latestOverall.compareTo(referenceCeiling) > 0) {
                hasOutsideRangeRelease = true;
            }
        }

        UpdateIndication indication;
        if (hasInRangeUpdate && hasOutsideRangeRelease) {
            indication = UpdateIndication.BOTH_IN_AND_OUTSIDE_RANGE;
        } else if (hasInRangeUpdate) {
            indication = UpdateIndication.NEW_IN_RANGE;
        } else if (hasOutsideRangeRelease) {
            indication = UpdateIndication.NEW_OUTSIDE_RANGE;
        } else {
            indication = UpdateIndication.UP_TO_DATE;
        }

        SemVer baseline = exactVersion != null
                ? exactVersion
                : (installed != null ? installed : (lowerBound != null ? lowerBound : latestInRange));
        SemVer.ChangeType changeType = baseline != null
                ? baseline.classifyUpgradeTo(latestOverall)
                : SemVer.ChangeType.NONE;

        List<VersionProposal> proposals = proposeUpdatedFormats(availableVersions, latestInRange, latestOverall);

        return new EvaluationResult(
                indication,
                raw,
                latestInRange != null ? latestInRange.getRaw() : null,
                latestOverall.getRaw(),
                changeType,
                proposals);
    }

    /**
     * Generates updated version/range format proposals based on available versions and the current format.
     */
    public List<VersionProposal> proposeUpdatedFormats(List<String> availableVersions) {
        List<SemVer> sorted = sortVersionsDescending(availableVersions, includePreRelease);
        if (sorted.isEmpty()) {
            return List.of();
        }
        SemVer latestOverall = sorted.get(0);
        SemVer latestInRange = null;
        for (SemVer v : sorted) {
            if (matches(v)) {
                latestInRange = v;
                break;
            }
        }
        return proposeUpdatedFormats(availableVersions, latestInRange, latestOverall);
    }

    private List<VersionProposal> proposeUpdatedFormats(
            List<String> availableVersions,
            SemVer latestInRange,
            SemVer latestOverall) {
        Map<String, VersionProposal> proposals = new LinkedHashMap<>();

        if (latestInRange != null && isRange()) {
            // 1. Tighten bounded range lower bound when a newer minor/patch exists inside the range
            if (formatKind == FormatKind.BOUNDED_RANGE && upperBound != null) {
                String tightened = formatBoundedRange(
                        new SemVer(latestInRange.getMajor(), latestInRange.getMinor(), 0, "", ""),
                        upperBound,
                        upperFirstStyle);
                if (!tightened.equals(raw) && !tightened.contains(">=" + upperBound.getMajor() + "." + upperBound.getMinor())) {
                    proposals.putIfAbsent(tightened, new VersionProposal(
                            tightened,
                            FormatKind.BOUNDED_RANGE,
                            tightened + "  (Update lower bound to " + latestInRange.getMajor() + "." + latestInRange.getMinor() + ", in range)",
                            "Updates the range lower bound while keeping the existing upper bound (<"
                                    + upperBound.getMajor() + "." + upperBound.getMinor() + "). Latest matching: " + latestInRange.getRaw(),
                            true));
                }
            }
            // 2. Patch range for latest in-range version
            String patchShort = formatPatchShort(latestInRange);
            if (!patchShort.equals(raw)) {
                proposals.putIfAbsent(patchShort, new VersionProposal(
                        patchShort,
                        FormatKind.PATCH_RANGE,
                        patchShort + "  (Patch range for latest in range: " + latestInRange.getRaw() + ")",
                        "Patch version range covering " + patchShort + ".x (latest in range: " + latestInRange.getRaw() + ").",
                        true));
            }
            // 3. Exact pin to latest in-range version
            String exactIn = latestInRange.getRaw();
            if (!exactIn.equals(raw)) {
                proposals.putIfAbsent(exactIn, new VersionProposal(
                        exactIn,
                        FormatKind.EXACT,
                        exactIn + "  (Pin exact latest in range)",
                        "Pins to exact version " + exactIn + " within the current project range.",
                        true));
            }
        }

        if (latestOverall != null && (latestInRange == null || latestOverall.compareTo(latestInRange) > 0)) {
            // Outside-range release proposals
            String nextMajorRange = formatMajorBoundedRange(latestOverall, upperFirstStyle);
            if (!nextMajorRange.equals(raw)) {
                proposals.putIfAbsent(nextMajorRange, new VersionProposal(
                        nextMajorRange,
                        FormatKind.BOUNDED_RANGE,
                        nextMajorRange + "  (Range for new release " + latestOverall.getRaw() + ")",
                        "Bounded version range for the " + latestOverall.getMajor() + ".x release series (latest: " + latestOverall.getRaw() + ").",
                        false));
            }
            if (lowerBound != null && latestOverall.getMajor() > lowerBound.getMajor()) {
                SemVer expandedUpper = new SemVer(latestOverall.getMajor() + 1, 0, 0, "", "");
                String expanded = formatBoundedRange(lowerBound, expandedUpper, upperFirstStyle);
                if (!expanded.equals(raw)) {
                    proposals.putIfAbsent(expanded, new VersionProposal(
                            expanded,
                            FormatKind.BOUNDED_RANGE,
                            expanded + "  (Expand range to include " + latestOverall.getRaw() + ")",
                            "Expands the upper bound to include the new " + latestOverall.getRaw() + " release.",
                            false));
                }
            }
            String patchLatest = formatPatchShort(latestOverall);
            if (!patchLatest.equals(raw)) {
                proposals.putIfAbsent(patchLatest, new VersionProposal(
                        patchLatest,
                        FormatKind.PATCH_RANGE,
                        patchLatest + "  (Patch range for new release " + latestOverall.getRaw() + ")",
                        "Patch version range for " + patchLatest + ".x (latest: " + latestOverall.getRaw() + ").",
                        false));
            }
            String exactLatest = latestOverall.getRaw();
            if (!exactLatest.equals(raw)) {
                proposals.putIfAbsent(exactLatest, new VersionProposal(
                        exactLatest,
                        FormatKind.EXACT,
                        exactLatest + "  (Exact latest release)",
                        "Upgrades to exact version " + exactLatest + " (outside current range).",
                        false));
            }
        }

        return new ArrayList<>(proposals.values());
    }

    /**
     * Generates selectable version choices (exact, patch range, and bounded range) for a package
     * given its available repository versions.
     */
    public static List<VersionProposal> buildSelectionProposals(String packageName, List<String> availableVersions) {
        List<SemVer> sorted = sortVersionsDescending(availableVersions, false);
        if (sorted.isEmpty()) {
            return List.of();
        }
        List<VersionProposal> result = new ArrayList<>();
        Set<String> seenSpecs = new LinkedHashSet<>();

        SemVer latest = sorted.get(0);
        // Top recommended bounded range for latest major series
        String latestRange = formatMajorBoundedRange(latest, true);
        if (seenSpecs.add(latestRange)) {
            result.add(new VersionProposal(
                    latestRange,
                    FormatKind.BOUNDED_RANGE,
                    packageName + "/" + latestRange + "  [Range]",
                    "Bounded range for " + latest.getMajor() + ".x (latest: " + latest.getRaw() + ")",
                    false));
        }

        // Top patch ranges (deduplicated by major.minor, up to 6)
        int patchCount = 0;
        for (SemVer v : sorted) {
            String patchShort = formatPatchShort(v);
            if (seenSpecs.add(patchShort)) {
                result.add(new VersionProposal(
                        patchShort,
                        FormatKind.PATCH_RANGE,
                        packageName + "/" + patchShort + "  [Patch range]",
                        "Patch version range for " + patchShort + ".x (latest patch: " + v.getRaw() + ")",
                        false));
                if (++patchCount >= 6) {
                    break;
                }
            }
        }

        // Additional major ranges if multiple majors exist
        int majorCount = 1;
        for (SemVer v : sorted) {
            String majorRange = formatMajorBoundedRange(v, true);
            if (seenSpecs.add(majorRange)) {
                result.add(new VersionProposal(
                        majorRange,
                        FormatKind.BOUNDED_RANGE,
                        packageName + "/" + majorRange + "  [Range]",
                        "Bounded range for " + v.getMajor() + ".x (latest: " + v.getRaw() + ")",
                        false));
                if (++majorCount >= 4) {
                    break;
                }
            }
        }

        // Exact versions (up to 15 newest)
        int exactCount = 0;
        for (SemVer v : sorted) {
            String exact = v.getRaw();
            if (seenSpecs.add(exact)) {
                result.add(new VersionProposal(
                        exact,
                        FormatKind.EXACT,
                        packageName + "/" + exact + "  [Exact]",
                        "Exact version " + exact,
                        false));
                if (++exactCount >= 15) {
                    break;
                }
            }
        }
        return result;
    }

    public static String formatExact(SemVer version) {
        Objects.requireNonNull(version, "version");
        return version.getRaw();
    }

    public static String formatPatchShort(SemVer version) {
        Objects.requireNonNull(version, "version");
        return version.getMajor() + "." + version.getMinor();
    }

    public static String formatPatchTildeRange(SemVer version) {
        Objects.requireNonNull(version, "version");
        return "[~" + version.getMajor() + "." + version.getMinor() + "]";
    }

    public static String formatMajorBoundedRange(SemVer version, boolean upperFirst) {
        Objects.requireNonNull(version, "version");
        SemVer lower = new SemVer(version.getMajor(), version.getMinor(), 0, "", "");
        SemVer upper = new SemVer(version.getMajor() + 1, 0, 0, "", "");
        return formatBoundedRange(lower, upper, upperFirst);
    }

    public static String formatBoundedRange(SemVer minInclusive, SemVer maxExclusive, boolean upperFirst) {
        String minPart = ">=" + minInclusive.getMajor() + "." + minInclusive.getMinor();
        String maxPart = "<" + maxExclusive.getMajor() + "." + maxExclusive.getMinor();
        return upperFirst ? "[" + maxPart + minPart + "]" : "[" + minPart + " " + maxPart + "]";
    }

    public static String formatCustomBoundedRange(
            String lowerOp,
            String lowerVer,
            String upperOp,
            String upperVer,
            boolean upperFirst) {
        String lo = (lowerVer != null && !lowerVer.isBlank()) ? (lowerOp + lowerVer.trim()) : "";
        String hi = (upperVer != null && !upperVer.isBlank()) ? (upperOp + upperVer.trim()) : "";
        if (lo.isEmpty() && hi.isEmpty()) {
            return "[*]";
        }
        if (lo.isEmpty()) {
            return "[" + hi + "]";
        }
        if (hi.isEmpty()) {
            return "[" + lo + "]";
        }
        return upperFirst ? "[" + hi + lo + "]" : "[" + lo + " " + hi + "]";
    }

    public static List<SemVer> sortVersionsDescending(List<String> versions, boolean includePreRelease) {
        List<SemVer> parsed = new ArrayList<>();
        if (versions == null) {
            return parsed;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String v : versions) {
            if (v == null || v.isBlank() || !seen.add(v.trim())) {
                continue;
            }
            SemVer sv = SemVer.parse(v);
            if (sv != null && (includePreRelease || !sv.isPreRelease())) {
                parsed.add(sv);
            }
        }
        parsed.sort(Comparator.reverseOrder());
        return parsed;
    }

    public static List<String> sortVersionStringsDescending(List<String> versions) {
        List<String> copy = new ArrayList<>(new LinkedHashSet<>(versions != null ? versions : List.of()));
        copy.sort(Comparator.comparing(
                (String v) -> SemVer.parse(v) != null ? SemVer.parse(v) : new SemVer(0, 0, 0, v, v),
                Collections.reverseOrder()));
        return copy;
    }
}
