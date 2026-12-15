package org.eclipse.cmt.conan.core.env;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.eclipse.cmt.conan.core.json.ConanJson;

public final class PythonEnvironment {

    private final String id;
    private String name;
    private String pythonExecutable;
    private boolean virtualEnv;
    private String venvRoot;
    private String pythonVersion;
    private String conanExecutable;
    private String conanVersion;

    public PythonEnvironment(
            String id,
            String name,
            String pythonExecutable,
            boolean virtualEnv,
            String venvRoot,
            String pythonVersion,
            String conanExecutable,
            String conanVersion) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = name != null ? name : id;
        this.pythonExecutable = pythonExecutable != null ? pythonExecutable : "";
        this.virtualEnv = virtualEnv;
        this.venvRoot = venvRoot != null ? venvRoot : "";
        this.pythonVersion = pythonVersion != null ? pythonVersion : "";
        this.conanExecutable = conanExecutable != null ? conanExecutable : "";
        this.conanVersion = conanVersion != null ? conanVersion : "";
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPythonExecutable() {
        return pythonExecutable;
    }

    public void setPythonExecutable(String pythonExecutable) {
        this.pythonExecutable = pythonExecutable;
    }

    public boolean isVirtualEnv() {
        return virtualEnv;
    }

    public void setVirtualEnv(boolean virtualEnv) {
        this.virtualEnv = virtualEnv;
    }

    public String getVenvRoot() {
        return venvRoot;
    }

    public void setVenvRoot(String venvRoot) {
        this.venvRoot = venvRoot;
    }

    public String getPythonVersion() {
        return pythonVersion;
    }

    public void setPythonVersion(String pythonVersion) {
        this.pythonVersion = pythonVersion;
    }

    public String getConanExecutable() {
        return conanExecutable;
    }

    public void setConanExecutable(String conanExecutable) {
        this.conanExecutable = conanExecutable;
    }

    public String getConanVersion() {
        return conanVersion;
    }

    public void setConanVersion(String conanVersion) {
        this.conanVersion = conanVersion;
    }

    public boolean hasValidPython() {
        return !pythonExecutable.isBlank() && Files.isExecutable(Path.of(pythonExecutable));
    }

    public boolean hasValidConan() {
        return !conanExecutable.isBlank() && Files.isExecutable(Path.of(conanExecutable));
    }

    public boolean isConan2() {
        return conanVersion != null && conanVersion.startsWith("2.");
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("name", name);
        map.put("pythonExecutable", pythonExecutable);
        map.put("virtualEnv", virtualEnv);
        map.put("venvRoot", venvRoot);
        map.put("pythonVersion", pythonVersion);
        map.put("conanExecutable", conanExecutable);
        map.put("conanVersion", conanVersion);
        return map;
    }

    public static PythonEnvironment fromMap(Map<String, Object> map) {
        return new PythonEnvironment(
                ConanJson.asString(map.get("id"), ""),
                ConanJson.asString(map.get("name"), ""),
                ConanJson.asString(map.get("pythonExecutable"), ""),
                ConanJson.asBoolean(map.get("virtualEnv"), false),
                ConanJson.asString(map.get("venvRoot"), ""),
                ConanJson.asString(map.get("pythonVersion"), ""),
                ConanJson.asString(map.get("conanExecutable"), ""),
                ConanJson.asString(map.get("conanVersion"), ""));
    }

    @Override
    public String toString() {
        String conanInfo = conanVersion.isBlank() ? "no conan" : "Conan " + conanVersion;
        return name + " (" + (virtualEnv ? "venv" : "system") + ", " + conanInfo + ")";
    }
}
