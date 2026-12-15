package org.eclipse.cmt.conan.core.remote;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.eclipse.cmt.conan.core.json.ConanJson;

public final class ConanRemote {

    public enum RegistryType {
        CONAN_CENTER("ConanCenter", false),
        LOCAL_CONAN_SERVER("Local Conan Registry", true),
        LOCAL_RECIPES_INDEX("Local Recipes Index (Folder)", false),
        NEXUS("Sonatype Nexus 3", true),
        CUSTOM("Artifactory / Custom", true);

        private final String displayName;
        private final boolean defaultAllowPush;

        RegistryType(String displayName, boolean defaultAllowPush) {
            this.displayName = displayName;
            this.defaultAllowPush = defaultAllowPush;
        }

        public String getDisplayName() {
            return displayName;
        }

        public boolean isDefaultAllowPush() {
            return defaultAllowPush;
        }

        public static RegistryType fromString(String value) {
            if (value != null && !value.isBlank()) {
                for (RegistryType t : values()) {
                    if (t.name().equalsIgnoreCase(value.trim()) || t.displayName.equalsIgnoreCase(value.trim())) {
                        return t;
                    }
                }
            }
            return CUSTOM;
        }

        public static RegistryType inferFromUrl(String name, String url) {
            String lowerName = name == null ? "" : name.toLowerCase();
            String lowerUrl = url == null ? "" : url.toLowerCase();
            if (lowerName.contains("conancenter") || lowerUrl.contains("center2.conan.io") || lowerUrl.contains("center.conan.io")) {
                return CONAN_CENTER;
            }
            if (lowerUrl.contains("/repository/") || lowerName.contains("nexus")) {
                return NEXUS;
            }
            if (lowerUrl.startsWith("http://localhost") || lowerUrl.startsWith("http://127.0.0.1")
                    || lowerName.contains("local")) {
                return lowerUrl.startsWith("http") ? LOCAL_CONAN_SERVER : LOCAL_RECIPES_INDEX;
            }
            if (!lowerUrl.startsWith("http://") && !lowerUrl.startsWith("https://") && !lowerUrl.isBlank()) {
                return LOCAL_RECIPES_INDEX;
            }
            return CUSTOM;
        }
    }

    private String name;
    private String url;
    private boolean verifySsl;
    private boolean enabled;
    private RegistryType registryType;
    private boolean allowPush;
    private String username;

    public ConanRemote(String name, String url, boolean verifySsl, boolean enabled) {
        this(name, url, verifySsl, enabled, RegistryType.inferFromUrl(name, url),
                RegistryType.inferFromUrl(name, url).isDefaultAllowPush(), "");
    }

    public ConanRemote(
            String name,
            String url,
            boolean verifySsl,
            boolean enabled,
            RegistryType registryType,
            boolean allowPush,
            String username) {
        this.name = Objects.requireNonNull(name, "name");
        this.url = Objects.requireNonNull(url, "url");
        this.verifySsl = verifySsl;
        this.enabled = enabled;
        this.registryType = registryType != null ? registryType : RegistryType.inferFromUrl(name, url);
        this.allowPush = allowPush;
        this.username = username != null ? username : "";
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public boolean isVerifySsl() {
        return verifySsl;
    }

    public void setVerifySsl(boolean verifySsl) {
        this.verifySsl = verifySsl;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public RegistryType getRegistryType() {
        return registryType;
    }

    public void setRegistryType(RegistryType registryType) {
        this.registryType = registryType != null ? registryType : RegistryType.CUSTOM;
    }

    public boolean isAllowPush() {
        return allowPush;
    }

    public void setAllowPush(boolean allowPush) {
        this.allowPush = allowPush;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username != null ? username : "";
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("url", url);
        map.put("verify_ssl", verifySsl);
        map.put("enabled", enabled);
        map.put("registry_type", registryType.name());
        map.put("allow_push", allowPush);
        map.put("username", username);
        return map;
    }

    public static ConanRemote fromMap(Map<String, Object> map) {
        String name = ConanJson.asString(map.get("name"), "");
        String url = ConanJson.asString(map.get("url"), "");
        boolean verifySsl = ConanJson.asBoolean(map.get("verify_ssl"), true);
        boolean enabled = ConanJson.asBoolean(map.get("enabled"), true);
        RegistryType inferred = RegistryType.inferFromUrl(name, url);
        String typeStr = ConanJson.asString(map.get("registry_type"), "");
        RegistryType type = typeStr.isBlank() ? inferred : RegistryType.fromString(typeStr);
        boolean allowPush = map.containsKey("allow_push")
                ? ConanJson.asBoolean(map.get("allow_push"), type.isDefaultAllowPush())
                : type.isDefaultAllowPush();
        String username = ConanJson.asString(map.get("username"), "");
        return new ConanRemote(name, url, verifySsl, enabled, type, allowPush, username);
    }

    public static ConanRemote conanCenterDefault() {
        return new ConanRemote("conancenter", "https://center2.conan.io", true, true,
                RegistryType.CONAN_CENTER, false, "");
    }

    public static ConanRemote localConanServerPreset(String host, int port, String username) {
        String h = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();
        int p = port > 0 ? port : 9300;
        String u = (username == null || username.isBlank()) ? "demo" : username.trim();
        return new ConanRemote("local-conan", "http://" + h + ":" + p, false, true,
                RegistryType.LOCAL_CONAN_SERVER, true, u);
    }

    public static ConanRemote nexusPreset(String name, String baseUrl, String repositoryName, String username) {
        String base = (baseUrl == null || baseUrl.isBlank()) ? "https://nexus.example.com" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String repo = (repositoryName == null || repositoryName.isBlank()) ? "conan-hosted" : repositoryName.trim();
        String fullUrl = base + "/repository/" + repo + "/";
        return new ConanRemote(
                (name == null || name.isBlank()) ? "nexus" : name.trim(),
                fullUrl,
                true,
                true,
                RegistryType.NEXUS,
                true,
                username == null ? "" : username.trim());
    }
}
