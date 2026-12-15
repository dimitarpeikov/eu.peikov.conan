package org.eclipse.cmt.conan.core.target;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.eclipse.cmt.conan.core.json.ConanJson;

/**
 * Represents a build execution target: either the local workstation or a remote Linux/macOS host over SSH.
 */
public final class BuildTarget {

    public static final String LOCAL_ID = "local";

    public enum Kind {
        LOCAL,
        SSH_REMOTE
    }

    public enum SyncStrategy {
        RSYNC("rsync over SSH"),
        SCP("scp"),
        SHARED_MOUNT("Shared filesystem (no sync)");

        private final String label;

        SyncStrategy(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public static SyncStrategy fromString(String s) {
            if (s != null) {
                for (SyncStrategy v : values()) {
                    if (v.name().equalsIgnoreCase(s.trim())) {
                        return v;
                    }
                }
            }
            return RSYNC;
        }
    }

    private final String id;
    private String name;
    private Kind kind;
    private String sshHost;
    private int sshPort;
    private String sshUser;
    private String identityFile;
    private String remoteWorkspaceRoot;
    private String remoteVenvPath;
    private String extraSshOptions;
    private SyncStrategy syncStrategy;

    public BuildTarget(
            String id,
            String name,
            Kind kind,
            String sshHost,
            int sshPort,
            String sshUser,
            String identityFile,
            String remoteWorkspaceRoot,
            String remoteVenvPath,
            String extraSshOptions,
            SyncStrategy syncStrategy) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = name != null ? name : id;
        this.kind = kind != null ? kind : Kind.LOCAL;
        this.sshHost = sshHost != null ? sshHost : "";
        this.sshPort = sshPort > 0 ? sshPort : 22;
        this.sshUser = sshUser != null ? sshUser : "";
        this.identityFile = identityFile != null ? identityFile : "";
        this.remoteWorkspaceRoot = remoteWorkspaceRoot != null ? remoteWorkspaceRoot : "~/conan-builds";
        this.remoteVenvPath = remoteVenvPath != null ? remoteVenvPath : "~/.cmt-conan/venvs/conan2";
        this.extraSshOptions = extraSshOptions != null ? extraSshOptions : "";
        this.syncStrategy = syncStrategy != null ? syncStrategy : SyncStrategy.RSYNC;
    }

    public static BuildTarget localDefault() {
        return new BuildTarget(
                LOCAL_ID,
                "Local Machine",
                Kind.LOCAL,
                "",
                22,
                "",
                "",
                "",
                "",
                "",
                SyncStrategy.SHARED_MOUNT);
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

    public Kind getKind() {
        return kind;
    }

    public boolean isRemoteSsh() {
        return kind == Kind.SSH_REMOTE;
    }

    public String getSshHost() {
        return sshHost;
    }

    public void setSshHost(String sshHost) {
        this.sshHost = sshHost;
    }

    public int getSshPort() {
        return sshPort;
    }

    public void setSshPort(int sshPort) {
        this.sshPort = sshPort > 0 ? sshPort : 22;
    }

    public String getSshUser() {
        return sshUser;
    }

    public void setSshUser(String sshUser) {
        this.sshUser = sshUser;
    }

    public String getIdentityFile() {
        return identityFile;
    }

    public void setIdentityFile(String identityFile) {
        this.identityFile = identityFile;
    }

    public String getRemoteWorkspaceRoot() {
        return remoteWorkspaceRoot;
    }

    public void setRemoteWorkspaceRoot(String remoteWorkspaceRoot) {
        this.remoteWorkspaceRoot = remoteWorkspaceRoot;
    }

    public String getRemoteVenvPath() {
        return remoteVenvPath;
    }

    public void setRemoteVenvPath(String remoteVenvPath) {
        this.remoteVenvPath = remoteVenvPath;
    }

    public String getExtraSshOptions() {
        return extraSshOptions;
    }

    public void setExtraSshOptions(String extraSshOptions) {
        this.extraSshOptions = extraSshOptions;
    }

    public SyncStrategy getSyncStrategy() {
        return syncStrategy;
    }

    public void setSyncStrategy(SyncStrategy syncStrategy) {
        this.syncStrategy = syncStrategy;
    }

    public String getSshDestination() {
        if (sshUser != null && !sshUser.isBlank()) {
            return sshUser.trim() + "@" + sshHost.trim();
        }
        return sshHost.trim();
    }

    public String resolveRemoteProjectDir(String projectName, String projectOverridePath) {
        if (projectOverridePath != null && !projectOverridePath.isBlank()) {
            return projectOverridePath.trim();
        }
        String root = (remoteWorkspaceRoot == null || remoteWorkspaceRoot.isBlank())
                ? "~/conan-builds"
                : remoteWorkspaceRoot.trim();
        if (root.endsWith("/")) {
            return root + projectName;
        }
        return root + "/" + projectName;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", id);
        map.put("name", name);
        map.put("kind", kind.name());
        map.put("sshHost", sshHost);
        map.put("sshPort", sshPort);
        map.put("sshUser", sshUser);
        map.put("identityFile", identityFile);
        map.put("remoteWorkspaceRoot", remoteWorkspaceRoot);
        map.put("remoteVenvPath", remoteVenvPath);
        map.put("extraSshOptions", extraSshOptions);
        map.put("syncStrategy", syncStrategy.name());
        return map;
    }

    public static BuildTarget fromMap(Map<String, Object> map) {
        String id = ConanJson.asString(map.get("id"), LOCAL_ID);
        String name = ConanJson.asString(map.get("name"), id);
        String kindStr = ConanJson.asString(map.get("kind"), Kind.LOCAL.name());
        Kind kind = Kind.SSH_REMOTE.name().equalsIgnoreCase(kindStr) ? Kind.SSH_REMOTE : Kind.LOCAL;
        int port = 22;
        Object portObj = map.get("sshPort");
        if (portObj instanceof Number n) {
            port = n.intValue();
        } else if (portObj instanceof String s && !s.isBlank()) {
            try {
                port = Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return new BuildTarget(
                id,
                name,
                kind,
                ConanJson.asString(map.get("sshHost"), ""),
                port,
                ConanJson.asString(map.get("sshUser"), ""),
                ConanJson.asString(map.get("identityFile"), ""),
                ConanJson.asString(map.get("remoteWorkspaceRoot"), "~/conan-builds"),
                ConanJson.asString(map.get("remoteVenvPath"), "~/.cmt-conan/venvs/conan2"),
                ConanJson.asString(map.get("extraSshOptions"), ""),
                SyncStrategy.fromString(ConanJson.asString(map.get("syncStrategy"), SyncStrategy.RSYNC.name())));
    }

    @Override
    public String toString() {
        if (isRemoteSsh()) {
            return name + " (SSH: " + getSshDestination() + ":" + sshPort + ")";
        }
        return name + " (Local)";
    }
}
