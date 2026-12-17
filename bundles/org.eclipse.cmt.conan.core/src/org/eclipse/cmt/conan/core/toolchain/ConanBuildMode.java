package org.eclipse.cmt.conan.core.toolchain;

/**
 * Strategy used by Eclipse workspace/project builds ({@code Ctrl-B} / {@code Project -> Build Project})
 * to build a Conan C++ project.
 */
public enum ConanBuildMode {
    CONAN_BUILD("conan_build", "Conan Build (conan build .)"),
    CMAKE_NINJA("cmake_ninja", "Conan Install + CMake/Ninja");

    private final String id;
    private final String displayName;

    ConanBuildMode(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static ConanBuildMode fromString(String value) {
        if (value == null || value.isBlank()) {
            return CONAN_BUILD;
        }
        String trimmed = value.trim();
        for (ConanBuildMode mode : values()) {
            if (mode.id.equalsIgnoreCase(trimmed)
                    || mode.name().equalsIgnoreCase(trimmed)
                    || mode.displayName.equalsIgnoreCase(trimmed)) {
                return mode;
            }
        }
        return CONAN_BUILD;
    }
}
