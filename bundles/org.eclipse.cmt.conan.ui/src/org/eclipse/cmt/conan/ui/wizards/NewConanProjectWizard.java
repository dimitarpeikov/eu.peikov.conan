package org.eclipse.cmt.conan.ui.wizards;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.eclipse.cmt.conan.builder.ConanNatureHelper;
import org.eclipse.cmt.conan.core.ConanCorePlugin;
import org.eclipse.cmt.conan.core.cli.ConanCommandResult;
import org.eclipse.cmt.conan.core.cli.ConanNewTemplate;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceConstants;
import org.eclipse.cmt.conan.core.preferences.ConanPreferenceStore;
import org.eclipse.cmt.conan.core.preferences.ConanProjectConfig;
import org.eclipse.cmt.conan.core.profile.ConanProfile;
import org.eclipse.cmt.conan.core.testing.TestPackageScaffolder;
import org.eclipse.cmt.conan.core.toolchain.ToolchainConfig;
import org.eclipse.cmt.conan.ui.ConanUiPlugin;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IProjectDescription;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.wizard.Wizard;
import org.eclipse.ui.INewWizard;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.dialogs.WizardNewProjectCreationPage;
import org.eclipse.ui.ide.IDE;

public class NewConanProjectWizard extends Wizard implements INewWizard {

    private WizardNewProjectCreationPage mainPage;
    private NewConanProjectConfigPage configPage;

    public NewConanProjectWizard() {
        setWindowTitle("New Conan C++ Project");
        setNeedsProgressMonitor(true);
    }

    @Override
    public void init(IWorkbench workbench, IStructuredSelection selection) {
    }

    @Override
    public void addPages() {
        mainPage = new WizardNewProjectCreationPage("conanMainPage");
        mainPage.setTitle("Conan C++ Project");
        mainPage.setDescription("Create a new C++ project managed with Conan 2.x.");
        addPage(mainPage);

        configPage = new NewConanProjectConfigPage();
        addPage(configPage);
    }

    @Override
    public boolean performFinish() {
        String projectName = mainPage.getProjectName();
        boolean useDefaults = mainPage.useDefaults();
        var location = useDefaults ? null : mainPage.getLocationPath();
        ConanNewTemplate template = configPage.getSelectedTemplate();
        String customTemplateRef = configPage.getCustomTemplateRef();
        String packageVersion = configPage.getPackageVersion();
        Map<String, String> extraDefines = configPage.getExtraDefines();
        boolean useConanNewCli = configPage.isUseConanNewCli();
        String targetId = configPage.getSelectedTargetId();
        String envId = configPage.getSelectedEnvironmentId();
        ToolchainConfig toolchain = configPage.getToolchainConfig();
        String hostProfile = configPage.getHostProfile();
        String buildProfile = configPage.getBuildProfile();
        String outputFolder = configPage.getOutputFolder();
        List<String> deps = configPage.getDependencies();
        boolean generateProfile = configPage.isGenerateProjectProfile();
        boolean includeGTest = configPage.isIncludeGTest();
        boolean includeBenchmark = configPage.isIncludeBenchmark();
        boolean addCdt = configPage.isAddCdtNature();

        try {
            getContainer().run(true, true, monitor -> {
                try {
                    IFile primaryFile = createConanProject(
                            projectName, location, template, customTemplateRef, packageVersion, extraDefines,
                            useConanNewCli, targetId, envId, toolchain, hostProfile, buildProfile,
                            outputFolder, deps, generateProfile, includeGTest, includeBenchmark, addCdt, monitor);
                    if (primaryFile != null && primaryFile.exists()) {
                        PlatformUI.getWorkbench().getDisplay().asyncExec(() -> {
                            try {
                                IWorkbenchPage page = PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
                                if (page != null) {
                                    IDE.openEditor(page, primaryFile);
                                }
                            } catch (Exception ignored) {
                            }
                        });
                    }
                } catch (CoreException e) {
                    throw new java.lang.reflect.InvocationTargetException(e);
                }
            });
            return true;
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            MessageDialog.openError(getShell(), "Error Creating Conan Project",
                    "Failed to create Conan project: " + cause.getMessage());
            return false;
        }
    }

    private IFile createConanProject(
            String projectName,
            org.eclipse.core.runtime.IPath location,
            ConanNewTemplate template,
            String customTemplateRef,
            String packageVersion,
            Map<String, String> extraDefines,
            boolean useConanNewCli,
            String targetId,
            String envId,
            ToolchainConfig toolchain,
            String hostProfile,
            String buildProfile,
            String outputFolder,
            List<String> deps,
            boolean generateProfile,
            boolean includeGTest,
            boolean includeBenchmark,
            boolean addCdt,
            IProgressMonitor monitor) throws CoreException {
        IWorkspace workspace = ResourcesPlugin.getWorkspace();
        IProject project = workspace.getRoot().getProject(projectName);
        IProjectDescription desc = workspace.newProjectDescription(projectName);
        if (location != null) {
            desc.setLocation(location);
        }
        project.create(desc, monitor);
        project.open(monitor);

        if (addCdt) {
            addCdtNaturesIfRegistered(project, monitor);
        }
        ConanNatureHelper.enableConan(project, false, monitor);

        String effectiveHostProfile = hostProfile;
        String effectiveBuildProfile = buildProfile;
        if (generateProfile) {
            try {
                String pName = toolchain.compiler().getConanName() + "-" + toolchain.buildType().toLowerCase() + "-ninja";
                ConanProfile created = ConanCorePlugin.getDefault().getProfileManager().saveProjectProfile(
                        project, pName, toolchain.generateConan2Profile("Linux", "x86_64"));
                effectiveHostProfile = created.getCliReference();
                effectiveBuildProfile = created.getCliReference();
            } catch (Exception ignored) {
            }
        }

        ConanPreferenceStore.saveProjectConfig(project, new ConanProjectConfig(
                true,
                envId,
                effectiveHostProfile,
                effectiveBuildProfile,
                ConanPreferenceConstants.DEFAULT_BUILD_POLICY,
                outputFolder,
                "",
                true,
                false,
                targetId,
                "",
                toolchain));

        String safeName = ConanNewTemplate.sanitizePackageName(projectName);
        boolean generatedViaCli = false;

        if (template.isConanNewBacked() && useConanNewCli && project.getLocation() != null) {
            Path projectDir = project.getLocation().toFile().toPath();
            try {
                ConanCommandResult res = ConanCorePlugin.getDefault().getCliService().scaffoldWithConanNew(
                        project, projectDir, template, customTemplateRef, safeName, packageVersion, deps, extraDefines, monitor);
                if (res.isSuccess()) {
                    generatedViaCli = true;
                    project.refreshLocal(IResource.DEPTH_INFINITE, monitor);
                } else {
                    if (!supportsOfflineFallback(template)) {
                        throw new CoreException(new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID,
                                "`conan new " + template.getTemplateId() + "` failed: " + res.combinedOutput()));
                    }
                    ConanCorePlugin.getDefault().fireOutput(
                            "[Wizard] `conan new " + template.getTemplateId()
                                    + "` failed; falling back to built-in template scaffolding.", true);
                }
            } catch (CoreException e) {
                throw e;
            } catch (Exception e) {
                if (!supportsOfflineFallback(template)) {
                    throw new CoreException(new Status(IStatus.ERROR, ConanUiPlugin.PLUGIN_ID,
                            "Template '" + template.getTemplateId()
                                    + "' requires a configured Conan 2.x CLI environment (" + e.getMessage() + ").", e));
                }
                ConanCorePlugin.getDefault().fireOutput(
                        "[Wizard] Conan CLI unavailable (" + e.getMessage()
                                + "); using built-in template scaffolding.", false);
            }
        }

        if (!generatedViaCli) {
            scaffoldBuiltInFallback(project, projectName, safeName, packageVersion, template, deps, extraDefines, monitor);
        }

        if (template.supportsTestPackage() && template.isCmakeBased() && (includeGTest || includeBenchmark)) {
            TestPackageScaffolder.scaffoldTestPackage(project, safeName, includeGTest, includeBenchmark, monitor);
        }

        ConanCorePlugin.getDefault().getWorkspaceManager().refreshLight();
        return findPrimaryRecipeFile(project);
    }

    private static boolean supportsOfflineFallback(ConanNewTemplate template) {
        return template == ConanNewTemplate.CMAKE_EXE
                || template == ConanNewTemplate.CMAKE_LIB
                || template == ConanNewTemplate.HEADER_LIB
                || template == ConanNewTemplate.BASIC
                || template == ConanNewTemplate.ALIAS
                || template == ConanNewTemplate.CONANFILE_TXT;
    }

    private void scaffoldBuiltInFallback(
            IProject project,
            String projectName,
            String safeName,
            String version,
            ConanNewTemplate template,
            List<String> deps,
            Map<String, String> extraDefines,
            IProgressMonitor monitor) throws CoreException {
        if (template == ConanNewTemplate.CONANFILE_TXT) {
            writeFile(project, "conanfile.txt", generateConanfileTxt(deps), monitor);
            writeFile(project, "CMakeLists.txt", generateCMakeLists(safeName, false, false, deps), monitor);
            ensureFolder(project, "src", monitor);
            writeFile(project, "src/main.cpp", generateMainCpp(projectName, deps), monitor);
            return;
        }
        if (template == ConanNewTemplate.ALIAS) {
            String target = extraDefines.getOrDefault("target", "1.0.0");
            writeFile(project, "conanfile.py", generateAliasConanfilePy(safeName, version, target), monitor);
            return;
        }
        if (template == ConanNewTemplate.BASIC) {
            writeFile(project, "conanfile.py", generateBasicConanfilePy(safeName, version, deps), monitor);
            return;
        }

        boolean isHeaderOnly = template == ConanNewTemplate.HEADER_LIB;
        boolean isLib = template == ConanNewTemplate.CMAKE_LIB || isHeaderOnly;
        writeFile(project, "conanfile.py", generateConanfilePy(safeName, version, isLib, isHeaderOnly, deps), monitor);

        if (isHeaderOnly) {
            ensureFolder(project, "include", monitor);
            ensureFolder(project, "include/" + safeName, monitor);
            writeFile(project, "include/" + safeName + "/" + safeName + ".hpp", generateHeaderOnlyHeader(safeName), monitor);
            return;
        }

        writeFile(project, "CMakeLists.txt", generateCMakeLists(safeName, isLib, false, deps), monitor);
        ensureFolder(project, "src", monitor);
        if (isLib) {
            ensureFolder(project, "include", monitor);
            ensureFolder(project, "include/" + safeName, monitor);
            writeFile(project, "include/" + safeName + "/" + safeName + ".hpp", generateLibHeader(safeName), monitor);
            writeFile(project, "src/" + safeName + ".cpp", generateLibSource(safeName, deps), monitor);
        } else {
            writeFile(project, "src/main.cpp", generateMainCpp(projectName, deps), monitor);
        }
    }

    private IFile findPrimaryRecipeFile(IProject project) {
        for (String name : List.of("conanfile.py", "conanws.py", "conanfile.txt")) {
            IFile candidate = project.getFile(name);
            if (candidate.exists()) {
                return candidate;
            }
        }
        return null;
    }

    private void ensureFolder(IProject project, String relativePath, IProgressMonitor monitor) throws CoreException {
        IFolder folder = project.getFolder(relativePath);
        if (!folder.exists()) {
            folder.create(true, true, monitor);
        }
    }

    private void addCdtNaturesIfRegistered(IProject project, IProgressMonitor monitor) throws CoreException {
        IWorkspace ws = ResourcesPlugin.getWorkspace();
        IProjectDescription desc = project.getDescription();
        List<String> natures = new ArrayList<>(Arrays.asList(desc.getNatureIds()));
        for (String id : List.of(ConanNatureHelper.CDT_C_NATURE, ConanNatureHelper.CDT_CC_NATURE)) {
            if (ws.getNatureDescriptor(id) != null && !natures.contains(id)) {
                natures.add(id);
            }
        }
        desc.setNatureIds(natures.toArray(String[]::new));
        project.setDescription(desc, monitor);
    }

    private IFile writeFile(IProject project, String relativePath, String content, IProgressMonitor monitor)
            throws CoreException {
        IFile file = project.getFile(relativePath);
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (file.exists()) {
            file.setContents(new ByteArrayInputStream(bytes), true, true, monitor);
        } else {
            file.create(new ByteArrayInputStream(bytes), true, monitor);
        }
        return file;
    }

    private String generateConanfileTxt(List<String> deps) {
        StringBuilder sb = new StringBuilder("[requires]\n");
        if (deps.isEmpty()) {
            sb.append("# fmt/11.0.2\n");
        } else {
            for (String dep : deps) {
                sb.append(dep).append('\n');
            }
        }
        sb.append("""

                [generators]
                CMakeDeps
                CMakeToolchain

                [layout]
                cmake_layout
                """);
        return sb.toString();
    }

    private String generateBasicConanfilePy(String safeName, String version, List<String> deps) {
        StringBuilder reqBlock = new StringBuilder();
        if (deps.isEmpty()) {
            reqBlock.append("        pass\n");
        } else {
            for (String dep : deps) {
                reqBlock.append("        self.requires(\"").append(dep).append("\")\n");
            }
        }
        return """
                from conan import ConanFile


                class %sConan(ConanFile):
                    name = "%s"
                    version = "%s"
                    settings = "os", "compiler", "build_type", "arch"

                    def requirements(self):
                %s
                    def build(self):
                        pass

                    def package(self):
                        pass
                """.formatted(toClassName(safeName), safeName, version, reqBlock);
    }

    private String generateAliasConanfilePy(String safeName, String version, String target) {
        return """
                from conan import ConanFile


                class AliasConanfile(ConanFile):
                    name = "%s"
                    version = "%s"
                    alias = "%s/%s"
                    revision_mode = "hash"
                """.formatted(safeName, version, safeName, target);
    }

    private String generateConanfilePy(String safeName, String version, boolean isLib, boolean isHeaderOnly, List<String> deps) {
        StringBuilder reqBlock = new StringBuilder();
        if (deps.isEmpty()) {
            reqBlock.append("        pass\n");
        } else {
            for (String dep : deps) {
                reqBlock.append("        self.requires(\"").append(dep).append("\")\n");
            }
        }
        if (isHeaderOnly) {
            return """
                    import os
                    from conan import ConanFile
                    from conan.tools.files import copy


                    class %sConan(ConanFile):
                        name = "%s"
                        version = "%s"
                        package_type = "header-library"
                        no_copy_source = True
                        exports_sources = "include/*"

                        def requirements(self):
                    %s
                        def package(self):
                            copy(self, "*.hpp", os.path.join(self.source_folder, "include"),
                                 os.path.join(self.package_folder, "include"))

                        def package_info(self):
                            self.cpp_info.bindirs = []
                            self.cpp_info.libdirs = []
                    """.formatted(toClassName(safeName), safeName, version, reqBlock);
        }
        if (isLib) {
            return """
                    from conan import ConanFile
                    from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                    class %sConan(ConanFile):
                        name = "%s"
                        version = "%s"
                        package_type = "library"

                        settings = "os", "compiler", "build_type", "arch"
                        options = {"shared": [True, False], "fPIC": [True, False]}
                        default_options = {"shared": False, "fPIC": True}

                        exports_sources = "CMakeLists.txt", "src/*", "include/*"

                        def config_options(self):
                            if self.settings.os == "Windows":
                                self.options.rm_safe("fPIC")

                        def configure(self):
                            if self.options.shared:
                                self.options.rm_safe("fPIC")

                        def layout(self):
                            cmake_layout(self)

                        def requirements(self):
                    %s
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

                        def package_info(self):
                            self.cpp_info.libs = ["%s"]
                    """.formatted(toClassName(safeName), safeName, version, reqBlock, safeName);
        }
        return """
                from conan import ConanFile
                from conan.tools.cmake import CMake, CMakeDeps, CMakeToolchain, cmake_layout


                class %sConan(ConanFile):
                    name = "%s"
                    version = "%s"
                    package_type = "application"
                    settings = "os", "compiler", "build_type", "arch"
                    exports_sources = "CMakeLists.txt", "src/*"

                    def layout(self):
                        cmake_layout(self)

                    def requirements(self):
                %s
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
                """.formatted(toClassName(safeName), safeName, version, reqBlock);
    }

    private String generateCMakeLists(String targetName, boolean isLib, boolean isHeaderOnly, List<String> deps) {
        StringBuilder finds = new StringBuilder();
        StringBuilder links = new StringBuilder();
        for (String dep : deps) {
            String pkg = dep.contains("/") ? dep.substring(0, dep.indexOf('/')) : dep;
            if ("fmt".equals(pkg)) {
                finds.append("find_package(fmt REQUIRED)\n");
                links.append(" fmt::fmt");
            }
        }
        if (isLib && !isHeaderOnly) {
            String linkBlock = links.isEmpty() ? "" : "target_link_libraries(" + targetName + " PUBLIC" + links + ")\n";
            return """
                    cmake_minimum_required(VERSION 3.20)
                    project(%s LANGUAGES CXX)

                    set(CMAKE_CXX_STANDARD 20)
                    set(CMAKE_CXX_STANDARD_REQUIRED ON)

                    %sadd_library(%s src/%s.cpp)
                    target_include_directories(%s PUBLIC
                        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/include>
                        $<INSTALL_INTERFACE:include>)
                    %s
                    install(TARGETS %s
                        ARCHIVE DESTINATION lib
                        LIBRARY DESTINATION lib
                        RUNTIME DESTINATION bin)
                    install(DIRECTORY include/ DESTINATION include)
                    """.formatted(targetName, finds, targetName, targetName, targetName, linkBlock, targetName);
        }
        String linkBlock = links.isEmpty() ? "" : "target_link_libraries(" + targetName + " PRIVATE" + links + ")\n";
        return """
                cmake_minimum_required(VERSION 3.20)
                project(%s LANGUAGES CXX)

                set(CMAKE_CXX_STANDARD 20)
                set(CMAKE_CXX_STANDARD_REQUIRED ON)

                %sadd_executable(%s src/main.cpp)
                %s
                install(TARGETS %s RUNTIME DESTINATION bin)
                """.formatted(targetName, finds, targetName, linkBlock, targetName);
    }

    private String generateHeaderOnlyHeader(String safeName) {
        return """
                #pragma once

                #include <string>

                namespace %s {

                inline std::string greeting() {
                    return "Hello from Conan header-only library %s!";
                }

                } // namespace %s
                """.formatted(safeName, safeName, safeName);
    }

    private String generateLibHeader(String safeName) {
        return """
                #pragma once

                #include <string>

                namespace %s {

                std::string greeting();

                } // namespace %s
                """.formatted(safeName, safeName);
    }

    private String generateLibSource(String safeName, List<String> deps) {
        boolean hasFmt = deps.stream().anyMatch(d -> d.startsWith("fmt/"));
        if (hasFmt) {
            return """
                    #include "%s/%s.hpp"
                    #include <fmt/format.h>

                    namespace %s {

                    std::string greeting() {
                        return fmt::format("Hello from Conan C++ library {}!", "%s");
                    }

                    } // namespace %s
                    """.formatted(safeName, safeName, safeName, safeName, safeName);
        }
        return """
                #include "%s/%s.hpp"

                namespace %s {

                std::string greeting() {
                    return "Hello from Conan C++ library %s!";
                }

                } // namespace %s
                """.formatted(safeName, safeName, safeName, safeName, safeName);
    }

    private String generateMainCpp(String projectName, List<String> deps) {
        boolean hasFmt = deps.stream().anyMatch(d -> d.startsWith("fmt/"));
        if (hasFmt) {
            return """
                    #include <fmt/core.h>

                    int main() {
                        fmt::print("Hello from Conan C++ project %s!\\n");
                        return 0;
                    }
                    """.formatted(projectName);
        }
        return """
                #include <iostream>

                int main() {
                    std::cout << "Hello from Conan C++ project %s!" << std::endl;
                    return 0;
                }
                """.formatted(projectName);
    }

    private String toClassName(String name) {
        StringBuilder sb = new StringBuilder();
        boolean cap = true;
        for (char c : name.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(cap ? Character.toUpperCase(c) : c);
                cap = false;
            } else {
                cap = true;
            }
        }
        return sb.isEmpty() ? "Project" : sb.toString();
    }
}
