package org.eclipse.cmt.conan.core.updates;

import java.util.Objects;

/**
 * Semantic Version parser &amp; comparator for Conan package versions.
 */
public final class SemVer implements Comparable<SemVer> {

    public enum ChangeType {
        NONE,
        PATCH,
        MINOR,
        MAJOR
    }

    private final int major;
    private final int minor;
    private final int patch;
    private final String preRelease;
    private final String raw;

    public SemVer(int major, int minor, int patch, String preRelease, String raw) {
        this.major = major;
        this.minor = minor;
        this.patch = patch;
        this.preRelease = preRelease != null ? preRelease : "";
        this.raw = raw != null ? raw : (major + "." + minor + "." + patch);
    }

    public static SemVer parse(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        String cleaned = version.trim();
        if (cleaned.startsWith("[") || cleaned.startsWith("cci.")) {
            return null;
        }
        String pre = "";
        int dash = cleaned.indexOf('-');
        String core = dash >= 0 ? cleaned.substring(0, dash) : cleaned;
        if (dash >= 0) {
            pre = cleaned.substring(dash + 1);
        }
        int plus = core.indexOf('+');
        if (plus >= 0) {
            core = core.substring(0, plus);
        }
        String[] parts = core.split("\\.");
        if (parts.length == 0 || parts.length > 4) {
            return null;
        }
        try {
            int maj = Integer.parseInt(parts[0]);
            int min = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int pat = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return new SemVer(maj, min, pat, pre, cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public int getMajor() {
        return major;
    }

    public int getMinor() {
        return minor;
    }

    public int getPatch() {
        return patch;
    }

    public String getPreRelease() {
        return preRelease;
    }

    public String getRaw() {
        return raw;
    }

    public boolean isPreRelease() {
        return !preRelease.isEmpty();
    }

    public ChangeType classifyUpgradeTo(SemVer newer) {
        if (newer == null || newer.compareTo(this) <= 0) {
            return ChangeType.NONE;
        }
        if (newer.major > this.major) {
            return ChangeType.MAJOR;
        }
        if (newer.minor > this.minor) {
            return ChangeType.MINOR;
        }
        return ChangeType.PATCH;
    }

    @Override
    public int compareTo(SemVer other) {
        int c = Integer.compare(this.major, other.major);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(this.minor, other.minor);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(this.patch, other.patch);
        if (c != 0) {
            return c;
        }
        if (this.preRelease.isEmpty() && !other.preRelease.isEmpty()) {
            return 1;
        }
        if (!this.preRelease.isEmpty() && other.preRelease.isEmpty()) {
            return -1;
        }
        return this.preRelease.compareTo(other.preRelease);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SemVer that)) {
            return false;
        }
        return major == that.major
                && minor == that.minor
                && patch == that.patch
                && Objects.equals(preRelease, that.preRelease);
    }

    @Override
    public int hashCode() {
        return Objects.hash(major, minor, patch, preRelease);
    }

    @Override
    public String toString() {
        return raw;
    }
}
