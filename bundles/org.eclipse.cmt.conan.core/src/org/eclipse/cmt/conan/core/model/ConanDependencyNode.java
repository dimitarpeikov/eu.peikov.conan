package org.eclipse.cmt.conan.core.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ConanDependencyNode {

    private final String id;
    private final String reference;
    private final String name;
    private final String version;
    private final String context;
    private final String binaryStatus;
    private final List<ConanDependencyNode> children = new ArrayList<>();

    public ConanDependencyNode(
            String id,
            String reference,
            String name,
            String version,
            String context,
            String binaryStatus) {
        this.id = id != null ? id : "";
        this.reference = reference != null ? reference : "";
        this.name = name != null ? name : "";
        this.version = version != null ? version : "";
        this.context = context != null ? context : "host";
        this.binaryStatus = binaryStatus != null ? binaryStatus : "";
    }

    public String getId() {
        return id;
    }

    public String getReference() {
        return reference;
    }

    public String getName() {
        return name;
    }

    public String getVersion() {
        return version;
    }

    public String getContext() {
        return context;
    }

    public String getBinaryStatus() {
        return binaryStatus;
    }

    public List<ConanDependencyNode> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public void addChild(ConanDependencyNode child) {
        if (child != null) {
            children.add(child);
        }
    }

    @Override
    public String toString() {
        String label = !reference.isBlank() ? reference : (name + (version.isBlank() ? "" : "/" + version));
        if (!binaryStatus.isBlank()) {
            label += " [" + binaryStatus + "]";
        }
        return label;
    }
}
