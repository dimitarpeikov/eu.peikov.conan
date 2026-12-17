package org.eclipse.cmt.conan.core.toolchain;

/**
 * Controls automatic patch-number increment in {@code conanfile.py} ({@code version = "X.Y.Z"})
 * during Conan builds and/or {@code conan create} executions.
 */
public enum ConanVersionBumpMode {
    OFF("off", "Disabled"),
    ON_BUILD("on_build", "On each build (conan build / CMake)"),
    ON_CONAN_CREATE("on_conan_create", "On each 'conan create'"),
    ON_BUILD_AND_CREATE("on_build_and_create", "On each build and 'conan create'");

    private final String id;
    private final String displayName;

    ConanVersionBumpMode(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean shouldBumpOnBuild() {
        return this == ON_BUILD || this == ON_BUILD_AND_CREATE;
    }

    public boolean shouldBumpOnConanCreate() {
        return this == ON_CONAN_CREATE || this == ON_BUILD_AND_CREATE;
    }

    public static ConanVersionBumpMode fromString(String value) {
        if (value == null || value.isBlank()) {
            return OFF;
        }
        String trimmed = value.trim();
        for (ConanVersionBumpMode mode : values()) {
            if (mode.id.equalsIgnoreCase(trimmed)
                    || mode.name().equalsIgnoreCase(trimmed)
                    || mode.displayName.equalsIgnoreCase(trimmed)) {
                return mode;
            }
        }
        return OFF;
    }
}
