package org.eclipse.cmt.conan.core.toolchain;

public enum CompilerKind {
    GCC("gcc", "gcc", "g++", "libstdc++11"),
    CLANG("clang", "clang", "clang++", "libstdc++11");

    private final String conanName;
    private final String cExecutable;
    private final String cxxExecutable;
    private final String defaultLibcxx;

    CompilerKind(String conanName, String cExecutable, String cxxExecutable, String defaultLibcxx) {
        this.conanName = conanName;
        this.cExecutable = cExecutable;
        this.cxxExecutable = cxxExecutable;
        this.defaultLibcxx = defaultLibcxx;
    }

    public String getConanName() {
        return conanName;
    }

    public String getCExecutable() {
        return cExecutable;
    }

    public String getCxxExecutable() {
        return cxxExecutable;
    }

    public String getDefaultLibcxx() {
        return defaultLibcxx;
    }

    public static CompilerKind fromString(String value) {
        if (value != null && value.trim().equalsIgnoreCase("clang")) {
            return CLANG;
        }
        return GCC;
    }
}
