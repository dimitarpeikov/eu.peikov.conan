package org.eclipse.cmt.conan.core.model;

public record ConanRequirement(
        String name,
        String version,
        String user,
        String channel,
        int lineNumber,
        String rawReference,
        Kind kind) {

    public enum Kind {
        REQUIRES,
        TOOL_REQUIRES,
        TEST_REQUIRES
    }

    public String fullReference() {
        String base = name + "/" + version;
        if (user != null && !user.isBlank()) {
            base += "@" + user;
            if (channel != null && !channel.isBlank()) {
                base += "/" + channel;
            }
        }
        return base;
    }

    public ConanRequirement withVersion(String newVersion) {
        String newRef = name + "/" + newVersion;
        if (user != null && !user.isBlank()) {
            newRef += "@" + user + (channel != null && !channel.isBlank() ? "/" + channel : "");
        }
        return new ConanRequirement(name, newVersion, user, channel, lineNumber, newRef, kind);
    }

    public static ConanRequirement parseReference(String ref, int lineNumber, Kind kind) {
        if (ref == null) {
            return null;
        }
        String trimmed = ref.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            return null;
        }
        int slash = trimmed.indexOf('/');
        if (slash <= 0 || slash >= trimmed.length() - 1) {
            return null;
        }
        String name = trimmed.substring(0, slash).trim();
        String rest = trimmed.substring(slash + 1).trim();
        String version;
        String user = "";
        String channel = "";

        int at = rest.indexOf('@');
        if (at >= 0) {
            version = rest.substring(0, at).trim();
            String uc = rest.substring(at + 1).trim();
            int ucSlash = uc.indexOf('/');
            if (ucSlash >= 0) {
                user = uc.substring(0, ucSlash).trim();
                channel = uc.substring(ucSlash + 1).trim();
            } else {
                user = uc;
            }
        } else {
            version = rest;
        }
        if (name.isEmpty() || version.isEmpty()) {
            return null;
        }
        return new ConanRequirement(name, version, user, channel, lineNumber, trimmed, kind);
    }
}
