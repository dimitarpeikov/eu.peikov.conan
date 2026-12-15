package org.eclipse.cmt.conan.core.toolchain;

public enum CMakeGeneratorKind {
    NINJA("Ninja"),
    NINJA_MULTI_CONFIG("Ninja Multi-Config"),
    UNIX_MAKEFILES("Unix Makefiles");

    private final String cmakeName;

    CMakeGeneratorKind(String cmakeName) {
        this.cmakeName = cmakeName;
    }

    public String getCmakeName() {
        return cmakeName;
    }

    public static CMakeGeneratorKind fromString(String value) {
        if (value == null || value.isBlank()) {
            return NINJA;
        }
        for (CMakeGeneratorKind k : values()) {
            if (k.cmakeName.equalsIgnoreCase(value.trim()) || k.name().equalsIgnoreCase(value.trim())) {
                return k;
            }
        }
        return NINJA;
    }
}
