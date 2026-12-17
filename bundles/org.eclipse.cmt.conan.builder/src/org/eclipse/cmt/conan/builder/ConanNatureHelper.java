package org.eclipse.cmt.conan.builder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.model.ConanWorkspaceManager;
import org.eclipse.core.resources.ICommand;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

public final class ConanNatureHelper {

    public static final String CDT_C_NATURE = "org.eclipse.cdt.core.cnature";
    public static final String CDT_CC_NATURE = "org.eclipse.cdt.core.ccnature";

    private ConanNatureHelper() {
    }

    public static boolean hasConanNature(IProject project) {
        if (project == null || !project.isOpen()) {
            return false;
        }
        try {
            return project.hasNature(ConanBuilderPlugin.NATURE_ID);
        } catch (CoreException e) {
            return false;
        }
    }

    public static void enableConan(IProject project, boolean createDefaultRecipeIfMissing, IProgressMonitor monitor)
            throws CoreException {
        if (project == null || !project.isOpen()) {
            return;
        }
        IProjectDescription desc = project.getDescription();
        List<String> natures = new ArrayList<>(Arrays.asList(desc.getNatureIds()));
        if (!natures.contains(ConanBuilderPlugin.NATURE_ID)) {
            natures.add(ConanBuilderPlugin.NATURE_ID);
            desc.setNatureIds(natures.toArray(String[]::new));
            project.setDescription(desc, monitor);
        }
        ensureBuilderConfigured(project, monitor);
        if (createDefaultRecipeIfMissing && ConanWorkspaceManager.findRecipeFile(project) == null) {
            IFile recipe = project.getFile("conanfile.py");
            String template = generateDefaultConanfilePy(project.getName());
            recipe.create(new ByteArrayInputStream(template.getBytes(StandardCharsets.UTF_8)), true, monitor);
        }
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().refreshLight();
        }
    }

    /**
     * Ensures {@code org.eclipse.cmt.conan.builder.conanBuilder} is present in the project's
     * {@code .project} buildSpec so Workspace Build ({@code Ctrl-B}) and Project Build invoke it.
     */
    public static void ensureBuilderConfigured(IProject project, IProgressMonitor monitor) throws CoreException {
        if (project == null || !project.isOpen()) {
            return;
        }
        IProjectDescription desc = project.getDescription();
        ICommand[] commands = desc.getBuildSpec();
        for (ICommand cmd : commands) {
            if (ConanBuilderPlugin.BUILDER_ID.equals(cmd.getBuilderName())) {
                return;
            }
        }
        ICommand conanCmd = desc.newCommand();
        conanCmd.setBuilderName(ConanBuilderPlugin.BUILDER_ID);
        List<ICommand> updated = new ArrayList<>();
        updated.add(conanCmd);
        updated.addAll(Arrays.asList(commands));
        desc.setBuildSpec(updated.toArray(ICommand[]::new));
        project.setDescription(desc, monitor);
    }

    public static void disableConan(IProject project, IProgressMonitor monitor) throws CoreException {
        if (project == null || !project.isOpen()) {
            return;
        }
        IProjectDescription desc = project.getDescription();
        List<String> natures = new ArrayList<>(Arrays.asList(desc.getNatureIds()));
        if (natures.remove(ConanBuilderPlugin.NATURE_ID)) {
            desc.setNatureIds(natures.toArray(String[]::new));
            project.setDescription(desc, monitor);
        }
        project.deleteMarkers(ConanBuilderPlugin.PROBLEM_MARKER_ID, true, IProject.DEPTH_INFINITE);
        ConanCorePlugin core = ConanCorePlugin.getDefault();
        if (core != null && core.getWorkspaceManager() != null) {
            core.getWorkspaceManager().refreshLight();
        }
    }

    public static String generateDefaultConanfilePy(String projectName) {
        String raw = projectName == null ? "" : projectName.toLowerCase().replaceAll("[^a-z0-9_-]", "_");
        String safeName = raw.isBlank() ? "conan_pkg" : raw;
        StringBuilder className = new StringBuilder();
        boolean cap = true;
        for (char c : safeName.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                className.append(cap ? Character.toUpperCase(c) : c);
                cap = false;
            } else {
                cap = true;
            }
        }
        String cls = className.isEmpty() ? "Project" : className.toString();
        return """
                from conan import ConanFile
                from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                class %sConan(ConanFile):
                    name = "%s"
                    version = "0.1.0"
                    package_type = "application"
                    settings = "os", "compiler", "build_type", "arch"
                    exports_sources = "CMakeLists.txt", "src/*"

                    def layout(self):
                        cmake_layout(self)

                    def requirements(self):
                        # self.requires("fmt/11.0.2")
                        pass

                    def generate(self):
                        deps = CMakeDeps(self)
                        deps.generate()
                        tc = CMakeToolchain(self)
                        tc.generate()

                    def build(self):
                        cmake = CMake(self)
                        cmake.configure()
                        cmake.build()

                    def package(self):
                        cmake = CMake(self)
                        cmake.install()
                """.formatted(cls, safeName);
    }
}
