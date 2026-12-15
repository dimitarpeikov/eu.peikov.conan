package org.eclipse.cmt.conan.core.remote;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCliService;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.json.ConanJson;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;

/**
 * Manages Conan remote registries at both global and project scope, with Conan 2.x CLI synchronization.
 */
public class ConanRemoteManager {

    private final ConanCliService cliService;

    public ConanRemoteManager(ConanCliService cliService) {
        this.cliService = cliService;
    }

    public List<ConanRemote> getGlobalRemotes() {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        String json = prefs.get(ConanPreferenceConstants.PREF_REMOTES_JSON, "");
        List<ConanRemote> remotes = parseRemotesJson(json);
        if (remotes.isEmpty()) {
            remotes.add(ConanRemote.conanCenterDefault());
        }
        return remotes;
    }

    public void saveGlobalRemotes(List<ConanRemote> remotes) {
        IEclipsePreferences prefs = ConanPreferenceStore.getGlobalPreferences();
        prefs.put(ConanPreferenceConstants.PREF_REMOTES_JSON, serializeRemotes(remotes));
        ConanPreferenceStore.flush(prefs);
    }

    public boolean isProjectRemoteOverrideEnabled(IProject project) {
        if (project == null) {
            return false;
        }
        return ConanPreferenceStore.getProjectPreferences(project)
                .getBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_REMOTES, false);
    }

    public void setProjectRemoteOverrideEnabled(IProject project, boolean enabled) {
        if (project == null) {
            return;
        }
        IEclipsePreferences prefs = ConanPreferenceStore.getProjectPreferences(project);
        prefs.putBoolean(ConanPreferenceConstants.PROJ_USE_PROJECT_REMOTES, enabled);
        ConanPreferenceStore.flush(prefs);
    }

    public List<ConanRemote> getProjectRemotes(IProject project) {
        if (project == null || !isProjectRemoteOverrideEnabled(project)) {
            return getGlobalRemotes();
        }
        String json = ConanPreferenceStore.getProjectPreferences(project)
                .get(ConanPreferenceConstants.PROJ_REMOTES_JSON, "");
        List<ConanRemote> remotes = parseRemotesJson(json);
        return remotes.isEmpty() ? getGlobalRemotes() : remotes;
    }

    public List<ConanRemote> getRawProjectRemotes(IProject project) {
        if (project == null) {
            return getGlobalRemotes();
        }
        String json = ConanPreferenceStore.getProjectPreferences(project)
                .get(ConanPreferenceConstants.PROJ_REMOTES_JSON, "");
        List<ConanRemote> remotes = parseRemotesJson(json);
        return remotes.isEmpty() ? new ArrayList<>(getGlobalRemotes()) : remotes;
    }

    public void saveProjectRemotes(IProject project, List<ConanRemote> remotes) {
        if (project == null) {
            return;
        }
        IEclipsePreferences prefs = ConanPreferenceStore.getProjectPreferences(project);
        prefs.put(ConanPreferenceConstants.PROJ_REMOTES_JSON, serializeRemotes(remotes));
        ConanPreferenceStore.flush(prefs);
    }

    public List<ConanRemote> fetchFromConanCli(IProject project, IProgressMonitor monitor) throws IOException {
        ConanCommandResult result = cliService.listRemotes(project, monitor);
        if (!result.isSuccess()) {
            throw new IOException("Failed to list Conan remotes: " + result.combinedOutput());
        }
        List<ConanRemote> remotes = parseRemotesJson(result.stdout());
        return remotes;
    }

    public void syncRemotesToConanCli(IProject project, List<ConanRemote> desiredRemotes, IProgressMonitor monitor)
            throws IOException {
        List<ConanRemote> existing = List.of();
        try {
            existing = fetchFromConanCli(project, monitor);
        } catch (IOException ignored) {
            // Proceed to apply desired remotes
        }

        for (ConanRemote remote : desiredRemotes) {
            boolean exists = existing.stream().anyMatch(r -> r.getName().equals(remote.getName()));
            List<String> args = exists ? buildRemoteUpdateArgs(remote) : buildRemoteAddArgs(remote);
            cliService.execute(project, null, args, monitor);

            cliService.execute(
                    project,
                    null,
                    List.of("remote", remote.isEnabled() ? "enable" : "disable", remote.getName()),
                    monitor);
        }

        for (ConanRemote old : existing) {
            boolean keep = desiredRemotes.stream().anyMatch(r -> r.getName().equals(old.getName()));
            if (!keep) {
                cliService.execute(project, null, List.of("remote", "remove", old.getName()), monitor);
            }
        }
    }

    public static List<String> buildRemoteAddArgs(ConanRemote remote) {
        List<String> args = new ArrayList<>();
        args.add("remote");
        args.add("add");
        args.add(remote.getName());
        args.add(remote.getUrl());
        if (remote.getRegistryType() == ConanRemote.RegistryType.LOCAL_RECIPES_INDEX) {
            args.add("--type=local-recipes-index");
        } else if (!remote.isVerifySsl()) {
            args.add("--insecure");
        }
        args.add("--force");
        return args;
    }

    public static List<String> buildRemoteUpdateArgs(ConanRemote remote) {
        List<String> args = new ArrayList<>();
        args.add("remote");
        args.add("update");
        args.add(remote.getName());
        args.add("--url=" + remote.getUrl());
        if (remote.getRegistryType() != ConanRemote.RegistryType.LOCAL_RECIPES_INDEX) {
            args.add(remote.isVerifySsl() ? "--secure" : "--insecure");
        }
        return args;
    }

    public static List<ConanRemote> parseRemotesJson(String json) {
        List<ConanRemote> list = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return list;
        }
        try {
            for (Object item : ConanJson.parseArray(json)) {
                Map<String, Object> map = ConanJson.asObject(item);
                if (!map.isEmpty()) {
                    list.add(ConanRemote.fromMap(map));
                }
            }
        } catch (Exception e) {
            ConanCorePlugin.logWarning("Failed to parse remotes JSON", e);
        }
        return list;
    }

    public static String serializeRemotes(List<ConanRemote> remotes) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ConanRemote r : remotes) {
            list.add(r.toMap());
        }
        return ConanJson.stringify(list);
    }
}
